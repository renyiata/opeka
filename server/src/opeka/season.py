"""The plan as the app shows it (SYS-2, UI-2 to UI-7): every workout with its instructions, effort and drills.

It is written from the saved plan and the library that made it. This module chooses no training values.
"""

import hashlib
import json
from collections.abc import Iterable, Iterator
from dataclasses import dataclass
from datetime import date, timedelta
from math import ceil
from typing import Any

from fastapi import APIRouter, Request, Response
from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import estimate, plans
from opeka.auth import DeviceDep, ServerDep
from opeka.health import Away, is_long, is_real, slower, stages
from opeka.library import POOL_YARDS, BikeWorkout, Brick, Drill, Library, RunWorkout, SwimWorkout, read_stored
from opeka.planned import rows, slot_id, slot_of
from opeka.planner import ENDURANCE, Filler, ramp_minutes
from opeka.rules import Metric, Rules
from opeka.shape import easier_weeks, goal_of, is_between, is_weekend_shorter, layout_of, reach, rest_days, shape
from opeka.tables import CompletedWorkout, PlannedWorkout, PlanVersion
from opeka.units import M_PER_YARD, in_meters

router = APIRouter(prefix="/api/v1")

STRENGTH = {"lower": "Lower body", "upper_a": "Upper body A", "upper_b": "Upper body B"}
EFFORT = {"vo2max": "very hard", "recovery": "very easy", "endurance": "easy", "tempo": "firm", "threshold": "hard"}
ROLES = {"warmup": " warm-up", "cooldown": " cool-down"}
RAMP_TOP = 200
"""TEST-1: the highest target of the ramp test in % of FTP. The app has the same limit in TargetGuard."""
LAST_MINUTES = 20
"""The threshold heart rate is the average of the last 20 minutes (P5)."""
DRAWN = {"drill": 2.0, "drills": 3.0, "stride": 5.0, "float": 1.0}
"""Roughly the expected RPE, only for the graph (UI-4). The library has no RPE for these steps."""
TEST_EFFORT = {"warmup": 3.0, "test": 9.0, "easy": 2.0, "cooldown": 3.0}
"""The same for the parts of a run or swim test (UI-4). A test still has no expected RPE to compare with."""


class BrickInfo(BaseModel):
    id: str
    name: str
    purpose: str
    how: str
    minutes: int


class Pace(BaseModel):
    """A pace zone in % of the threshold pace, as time per mile, so more is slower (P1)."""

    effort: str
    fast: float
    slow: float | None = None
    """Null if there is no limit."""


class HeartRate(BaseModel):
    """A heart rate zone in % of the threshold heart rate on the bike (P29)."""

    effort: str
    low: float
    high: float


class Workout(BaseModel):
    """One workout. The run of a brick is a workout of its own, so that each part is logged and rated separately."""

    id: str
    """The same in every version of the plan: the day, the sport and which one of that day (SYS-5)."""
    local_date: str
    week: int
    part: str
    sport: str
    """The same names as in a logged workout."""
    name: str
    purpose: str | None = None
    how: str | None = None
    minutes: int
    rpe: float | None = None
    """The RPE it is designed for (RPE-1 to RPE-3). Null for a test, and for strength, whose sets give it."""
    test: bool = False
    test_values: dict[str, float] = {}
    """What the app needs to calculate the result of a test (TEST-1 to TEST-3)."""
    hard: bool = False
    long_run: bool = False
    """`hard` and `long_run` are for the warnings when a workout is moved (CAL-7)."""
    place: str | None = None
    lines: list[str] = []
    """The instructions. Empty for an indoor ride, which the app shows in watts."""
    blocks: list[tuple[int, float]] = []
    """Seconds and RPE, for the graph. Empty for a ride, which is drawn from its steps."""
    ride: dict[str, Any] | None = None
    """The steps in % of FTP, in the format of docs/architecture.md section 3."""
    easy_pace: bool = False
    """Whether part of the run is at the easy pace."""
    paces: list[Pace] = []
    """The pace zones of a run, for when a test has given a threshold pace."""
    heart_rates: list[HeartRate] = []
    """Of an outdoor ride (BIKE-3)."""
    drills: list[str] = []
    strength: list[str] = []
    half_sets: bool = False
    fewer_sets: int | None = None
    """This many sets less of each exercise (STR-9)."""
    slower_percent: float | None = None
    """How much slower every pace is after a break (P42)."""
    note: str | None = None
    """Why it differs from the usual plan."""
    brick: BrickInfo | None = None


class WeekLimits(BaseModel):
    """For the warnings when a workout is moved. The planner keeps to the same limits."""

    monday: str
    hard: int | None = None
    """The most hard workouts (P11, P24). Null in weeks 1 to 8, whose only hard workouts are tests (P26)."""
    rest: list[str] = []
    """The rest days (CAL-21)."""
    no_test: str | None = None
    """Why a test doesn't belong here (TEST-5): `recovery` or `race`."""
    share: float | None = None
    """In % of the usual time, for a workout that repeats (CAL-31): 0 in the week of the A race and the recovery after
    it. Null in a usual week."""


class BreakStage(BaseModel):
    first: str
    last: str
    percent: float
    easy: bool


class BreakInfo(BaseModel):
    """The way back after a break, for the card on Home (P42)."""

    id: str
    """The sport and the first missed day."""
    sport: str
    days: int
    back: str
    """The day of the next training, or today."""
    stages: list[BreakStage]
    slower_percent: float = 0
    lighter_percent: float | None = None
    """How much lighter the weights are (STR-9)."""
    expected_s: int | None = None
    """The estimate for the A race with this sport as much slower. Null if something is missing for it."""
    slower_s: int | None = None


class InjuryRules(BaseModel):
    """The limits for the questions the app asks about an injury, also offline (P41)."""

    other_sport_from: int
    other_sport_locations: list[str]
    healed_at_most: int
    healed_days: int
    advice_after_days: int


class Reach(BaseModel):
    """How far the plan can safely get by race day (CAL-23). It never builds up faster because a race is close."""

    distance: str
    weeks: int
    """From the start of the plan to the race, both weeks included."""
    least_weeks: int
    """The weeks this distance needs at least (P49)."""
    ride_min: int
    run_min: int
    full_ride_min: int
    """What the plan for this distance reaches with enough time."""
    full_run_min: int

    @classmethod
    def of(cls, rules: Rules, version: PlanVersion, planned: list[PlannedWorkout]) -> "Reach | None":
        """Null without an A race."""
        goal = goal_of(version.inputs_json)
        if rules.distances is None or goal.kind != "race":
            return None
        race, started = date.fromisoformat(version.a_race_date), date.fromisoformat(version.started)
        full = reach(shape(rules, goal, race).rules)

        def longest(sport: str) -> int:
            season = [one for one in planned if version.started <= one.local_date <= version.a_race_date]
            return max((_part(one, sport) for one in season), default=0)

        return cls(
            distance=goal.distance,
            weeks=(race - timedelta(days=race.weekday()) - started).days // 7 + 1,
            least_weeks=getattr(rules.distances.values, goal.distance).least_weeks,
            ride_min=longest("bike"),
            run_min=longest("run"),
            full_ride_min=full[0],
            full_run_min=full[1],
        )


def _part(row: PlannedWorkout, sport: str) -> int:
    """The minutes of this sport in a workout."""
    if row.sport != "brick":
        return row.minutes if row.sport == sport and not row.test else 0
    runs = sum(step["minutes"] for step in json.loads(row.steps_json) if step["sport"] == "run")
    return round(runs if sport == "run" else row.minutes - runs)


class Settled(BaseModel):
    """What a workout of the first weeks changed, for the note on Home (CAL-26)."""

    id: str
    """The ID of the logged workout. A user stat with this ID undoes the change."""
    sport: str
    until: str
    """The day of the next workout in this sport."""
    text: str


class Season(BaseModel):
    reach: Reach | None = None
    workouts: list[Workout] = []
    started: str | None = None
    """The first day of the season's plan. An injury from before it counts as over."""
    breaks: list[BreakInfo] = []
    """Breaks that are still on the way back."""
    injury: InjuryRules | None = None
    weeks: list[WeekLimits] = []
    """The weeks of the newest plan, from its first to the last one that is planned."""
    settled: list[Settled] = []
    drills: dict[str, dict[str, Any]] = {}
    """The content of the drills used in the workouts, by ID."""
    drill_rules: dict[str, list[str]] = {}
    templates: list[Workout] = []
    """The templates for an extra workout (CUST-2). The ID is that of the library, and there is no day."""


def season(session: Session) -> Season:
    result = Season()
    turns = {"swim": 0, "run": 0}
    libraries: dict[str, Library | None] = {}
    every: list[PlannedWorkout] = []
    for version, planned in rows(session):
        every += planned
        used = version.library_version_id
        if used not in libraries:
            libraries[used] = read_stored(session, used)
        library = libraries[used]
        if library is None:
            continue
        pace = json.loads(version.inputs_json)["pool_pace_s"] / 100
        writer = _Writer(library, pace, turns, is_metric(version))
        last = max((one.local_date for one in planned), default=version.a_race_date)
        result.weeks = [one for one in week_limits(library.rules.rules, version) if one.monday <= last]
        result.reach = Reach.of(library.rules.rules, version, every)
        result.started = json.loads(version.inputs_json).get("opening") or version.started
        result.settled = _settled(library.rules.rules, version, every)
        result.breaks = _breaks(session, library.rules.rules, version)
        if (injury := library.rules.rules.injury) is not None:
            result.injury = InjuryRules.model_validate(injury.values.model_dump(include=set(InjuryRules.model_fields)))
        seen: dict[tuple[str, str], int] = {}
        for row in planned:
            if row.sport == "race":  # The app has the races itself.
                continue
            result.workouts += writer.write(row, slot_of(row, seen))
        for sport, file in (("swim", library.drills.swim), ("run", library.drills.run)):
            result.drill_rules[sport] = [
                one if writer.metric is None else _in_meters(one, writer.metric) for one in file.rules
            ]
            wanted = {one for workout in result.workouts for one in workout.drills}
            result.drills |= {drill.id: _drill(drill, writer.metric) for drill in file.drills if drill.id in wanted}
    return result


def _settled(rules: Rules, version: PlanVersion, planned: list[PlannedWorkout]) -> list[Settled]:
    new = json.loads(version.inputs_json).get("settling")
    if new is None or rules.settling_in is None:
        return []
    rule, found = rules.settling_in.values, []
    for one in new["felt"]:
        sport, day = one["sport"], date.fromisoformat(one["day"])
        following = min(
            (row.local_date for row in planned if row.sport == sport and one["day"] < row.local_date < new["until"]),
            default=None,
        )
        if following is None:
            continue
        name = {"swim": "swim", "bike": "ride", "run": "run"}[sport]
        if one["kind"] == "easier":
            text = (
                f"Your last {rule.easier.in_a_row} {name}s felt easier than expected, "
                f"so your {name}s are back to the usual time."
            )
        else:
            much, less = ("much ", rule.much_harder) if one["kind"] == "much_harder" else ("", rule.harder)
            text = (
                f"Your {name} on {day:%A} felt {much}harder than expected, "
                f"so the next one is {less.shorter_percent:g}% shorter."
            )
        found.append(Settled(id=one["id"], sport=sport, until=following, text=text))
    return found


def is_metric(version: PlanVersion) -> bool:
    """Whether the swims of this plan are in meters."""
    return bool(json.loads(version.inputs_json).get("metric_pool"))


def _breaks(session: Session, rules: Rules, version: PlanVersion) -> list[BreakInfo]:
    if rules.breaks is None:
        return []
    rule, today = rules.breaks.values, plans.home_today()
    result = []
    for one in json.loads(version.inputs_json).get("aways", []):
        away = Away(one["sport"], date.fromisoformat(one["missed"]), date.fromisoformat(one["back"]))
        info = BreakInfo(
            id=f"{away.sport}:{one['missed']}", sport=away.sport, days=away.days, back=one["back"], stages=[]
        )
        if away.sport == "strength":
            end = away.back + timedelta(weeks=rule.strength.weeks)
            if away.days >= rule.strength.from_days and today < end:
                part = rule.strength.long if is_long(away, rule) else rule.strength.medium
                info.lighter_percent = part.lighter_percent
                result.append(info)
            continue
        found = stages(away, rule)
        if not is_real(away, rule) or today >= found[-1].until:
            continue
        info.stages = [
            BreakStage(
                first=stage.start.isoformat(),
                last=(stage.until - timedelta(days=1)).isoformat(),
                percent=stage.percent,
                easy=stage.easy,
            )
            for stage in found
        ]
        info.slower_percent = slower(away, rule)
        if info.slower_percent:
            usual = estimate.estimate(session, rules, today).total
            less = estimate.estimate(session, rules, today, {away.sport: info.slower_percent}).total
            if usual is not None and less is not None:
                info.expected_s, info.slower_s = less.expected_s, less.expected_s - usual.expected_s
        result.append(info)
    return result


def week_limits(rules: Rules, version: PlanVersion) -> list[WeekLimits]:
    found = _limits(rules, version.inputs_json, version.started, version.first_day, version.a_race_date)
    for later in json.loads(version.later_json or "[]"):
        found += _limits(rules, later["inputs"], later["started"], later["started"], later["end"])
    return found


def _limits(rules: Rules, inputs_json: str, started: str, first_day: str, end: str) -> list[WeekLimits]:
    """The limits for the weeks of one season."""
    goal, inputs = goal_of(inputs_json), json.loads(inputs_json)
    made = shape(rules, goal, date.fromisoformat(end))
    rules, week_1 = made.rules, made.week_1

    def week_of(day: date) -> int:
        return (day - week_1).days // 7 + 1

    level = None if rules.levels is None else getattr(rules.levels.values, goal.level, None)
    easy_until = 9
    if level is not None:
        easy_until = max(9, week_of(date.fromisoformat(started)) + level.easy_weeks_at_start)

    after = inputs.get("after")
    is_new = inputs.get("opening") is not None
    start = week_of(date.fromisoformat(started))
    first = week_of(date.fromisoformat(first_day))
    if after is None and not is_new and not is_between(rules, goal, start):
        first = max(1, first)
    easier = easier_weeks(rules, goal, start, after and after["distance"], not (after and after["skipped"]))
    calendar, hard = rules.calendar.values, rules.hard_sessions.values.max_per_week
    entered = [(week_of(date.fromisoformat(race["day"])), race["priority"]) for race in inputs["races"]]
    # Recovery weeks that were approved in a weekly review.
    recovery = (
        easier.scheduled
        | easier.after_race.keys()
        | {
            week_of(date.fromisoformat(one["monday"]))
            for one in inputs.get("adjustments", [])
            if one["change"] == "recovery"
        }
    )
    # The races of this season (CAL-16).
    races = [(week, priority) for week, priority in entered if 1 <= week <= made.last_week]

    def most(week: int) -> int | None:
        if any(race == week and priority != "a" for race, priority in races):
            return rules.b_and_c_race_weeks.values.hard_sessions
        if week in rules.taper.values.percent:
            return hard.taper
        if week in easier.after_race:
            return 0
        if week in recovery:
            return hard.recovery
        if is_between(rules, goal, week):
            return 2  # One hard ride and one hard run (P56).
        if week < easy_until:
            return None
        return hard.weeks_9_to_12 if week < 13 else hard.weeks_13_to_16 if week < 17 else hard.build_and_peak

    def share(week: int) -> float | None:
        if week in easier.after_race or goal.kind == "race" and week == made.last_week:
            return 0
        if week in rules.taper.values.percent:
            return float(rules.taper.values.percent[week])
        if week in recovery or any(race == week and priority != "a" for race, priority in races):
            phases = calendar.phases
            name = next(name for name in type(phases).model_fields if week <= getattr(phases, name)[1])
            less = rules.recovery_week.values
            return 100 - float(less.base if name == "base" else less.peak if name in ("peak", "taper") else less.build)
        return None

    def no_test(week: int) -> str | None:
        if any(0 <= race - week <= getattr(calendar.no_test_weeks_before, priority) for race, priority in races):
            return "race"
        return "recovery" if week in recovery else None

    shorter = is_weekend_shorter((one[0], one[-1]) for one in inputs["available"])
    race_weeks = {race for race, _ in races}

    def rest(week: int) -> list[str]:
        layout = layout_of(rules, shorter and not {week, week - 1} & race_weeks)
        return [(week_1 + timedelta(weeks=week - 1, days=day)).isoformat() for day in rest_days(layout)]

    return [
        WeekLimits(
            monday=(week_1 + timedelta(weeks=week - 1)).isoformat(),
            hard=most(week),
            no_test=no_test(week),
            rest=rest(week),
            share=share(week),
        )
        for week in range(first, made.last_week + 1)
    ]


def _drill(drill: Drill, metric: Metric | None) -> dict[str, Any]:
    found = drill.model_dump(mode="json", exclude={"id", "sources"})
    return found if metric is None else _in_meters(found, metric)


def _in_meters(value: Any, metric: Metric) -> Any:
    """Changes the texts of a swim drill to meters. Those of a run drill have no yards."""
    if isinstance(value, str):
        return in_meters(value, metric.swim_round_m)
    if isinstance(value, list):
        return [_in_meters(one, metric) for one in value]
    if isinstance(value, dict):
        return {name: _in_meters(one, metric) for name, one in value.items()}
    return value


def expected_rpe(rules: Rules, main: Iterable[tuple[float, str]], minutes: float) -> float | None:
    """The expected RPE, from the minutes and zone of each main-set block and the length of the whole session (RPE-1 to
    RPE-3)."""
    rule = rules.rpe_base.values
    blocks = list(main)
    total = sum(length for length, _ in blocks)
    if not total:
        return None
    long = rule.from_45_to_119_min if minutes < 120 else rule.from_120_min
    change = rule.under_45_min if minutes < 45 else long
    zones = rule.duration_zones if minutes >= 45 or rule.under_45_min_zones is None else rule.under_45_min_zones
    first, last = rule.position_weight.start, rule.position_weight.end
    before = weighted = weights = 0.0
    for length, zone in blocks:
        weight = length * (first + (last - first) * (before + length / 2) / total)
        midpoint = getattr(rule.midpoint, zone) + (change if zone in zones else 0)
        weighted += weight * max(midpoint, rule.lowest)
        weights += weight
        before += length
    return float(round(weighted / weights, 3))


def _workout(*parts: dict[str, Any], **more: Any) -> Workout:
    values: dict[str, Any] = {}
    for part in (*parts, more):
        values |= part
    return Workout.model_validate(values)


def time_text(seconds: float) -> str:
    whole = round(seconds)
    if whole % 60:
        # Half minutes come from the weekly adjustment (P33).
        return f"{whole} s" if whole < 120 else f"{whole // 60} min, {whole % 60} s"
    hours, minutes = divmod(whole // 60, 60)
    if not hours:
        return f"{minutes} min"
    return f"{hours} hr, {minutes} min" if minutes else f"{hours} hr"


def expand(steps: list[dict[str, Any]]) -> Iterator[dict[str, Any]]:
    for step in steps:
        if step["type"] == "repeat":
            for _ in range(step["count"]):
                yield from step["steps"]
        else:
            yield step


@dataclass
class _Writer:
    library: Library
    pool_pace_s: float
    """Per yard."""
    turns: dict[str, int]
    """How many drills came before, because they take turns."""
    metric_pool: bool = False

    def __post_init__(self) -> None:
        self.rules = self.library.rules.rules
        self.metric = self.rules.metric.values if self.metric_pool and self.rules.metric is not None else None
        self.items = {item.id: item for item in self.library.items()}
        self.files = {"swim": self.library.drills.swim, "run": self.library.drills.run}
        self.about = {drill.id: drill for file in self.files.values() for drill in file.drills}

    def write(self, row: PlannedWorkout, slot: str) -> list[Workout]:
        steps = json.loads(row.steps_json)
        common = {"local_date": row.local_date, "week": row.week, "part": row.part, "minutes": row.minutes}
        common |= {"hard": row.hard, "long_run": row.workout == "run-long"}
        common |= {"fewer_sets": row.fewer_sets, "slower_percent": row.slower_percent, "note": row.note}
        if row.sport == "strength":
            parts = row.workout.split("+")
            name = " + ".join(STRENGTH[part] for part in parts)
            extra = {"strength": parts, "half_sets": row.half_sets}
            return [_workout(common, extra, id=slot_id(slot), sport="strength", name=name)]
        item = self.items[row.workout]
        if isinstance(item, Brick):
            return self.brick(row, item, steps, slot, common)
        text = {"name": item.name, "purpose": item.purpose, "how": item.how}
        if self.metric is not None and isinstance(item, SwimWorkout):
            whole = self.metric.swim_round_m
            text = {name: in_meters(one, whole, row.test) for name, one in text.items()}
        content = self.test(row) if row.test else self.content(row.sport, steps, row, row.minutes, item.name)
        if isinstance(item, SwimWorkout) and not row.test:
            work = [step["rpe"] for step in expand(steps) if step.get("role") == "work"]
            content["rpe"] = work[0] if item.rpe == "from_steps" else item.rpe
        return [_workout(common, text, content, id=slot_id(slot), sport=self.sport(row, row.sport), test=row.test)]

    def amount(self, drill: str) -> str:
        found = self.about[drill].amount
        return found if self.metric is None else in_meters(found, self.metric.swim_round_m)

    @staticmethod
    def sport(row: PlannedWorkout, sport: str) -> str:
        return {"bike": "outdoor_bike" if row.place == "outdoor" else "indoor_bike"}.get(sport, sport)

    def brick(
        self, row: PlannedWorkout, item: Brick, steps: list[dict[str, Any]], slot: str, common: dict[str, Any]
    ) -> list[Workout]:
        info = BrickInfo(id=slot_id(slot), name=item.name, purpose=item.purpose, how=item.how, minutes=row.minutes)
        run_minutes = sum(step["minutes"] for step in steps if step["sport"] == "run")
        lengths = {"bike": round(row.minutes - run_minutes), "run": round(run_minutes)}
        result = []
        for sport, name in (("bike", "Brick ride"), ("run", "Brick run")):
            mine = [{"role": "steady"} | step for step in steps if step["sport"] == sport]
            # The expected RPE depends on the whole session, and the parts of a brick are one session (RPE-1).
            content = self.content(sport, mine, row, row.minutes, name)
            part_id, kind = slot_id(f"{slot}:{sport}"), self.sport(row, sport)
            result.append(
                _workout(common, content, id=part_id, sport=kind, name=name, brick=info, minutes=lengths[sport])
            )
        return result

    # --- What to do ---

    def content(
        self, sport: str, steps: list[dict[str, Any]], row: PlannedWorkout, session: float, name: str
    ) -> dict[str, Any]:
        if sport == "bike":
            return self.ride(steps, row, session, name)
        drills: list[str] = []
        lines = [self.line(step, row.week, drills) for step in steps]
        flat = list(expand(steps))
        content: dict[str, Any] = {
            "lines": lines,
            "drills": drills,
            "place": row.place,
            "blocks": [block for step in flat for block in self.blocks(step)],
        }
        if sport == "run":
            main = [(step["minutes"], step["zone"]) for step in flat if step["type"] == "steady" and self.is_main(step)]
            content["rpe"] = expected_rpe(self.rules, main, session)
            content["easy_pace"] = any(step.get("zone") == "endurance" for step in flat)
            content["paces"] = [
                self.pace(zone)
                for zone in dict.fromkeys(step["zone"] for step in flat if "zone" in step)
                if zone != "vo2max"  # uphill, where a pace means nothing
            ]
        return content

    def pace(self, zone: str) -> Pace:
        """P1 has the slow end of each zone. The next zone begins there."""
        zones = self.rules.zones_run.values
        names = list(type(zones).model_fields)
        faster = names[names.index(zone) + 1]
        return Pace(effort=EFFORT[zone], fast=getattr(zones, faster), slow=getattr(zones, zone))

    def heart_rates(self, zones: Iterable[str]) -> list[HeartRate]:
        rule = self.rules.zones_bike_hr
        ranges = {} if rule is None else rule.values.model_dump()
        return [
            HeartRate(effort=EFFORT[zone], low=ranges[zone][0], high=ranges[zone][1])
            for zone in dict.fromkeys(zones)
            if zone in ranges
        ]

    @staticmethod
    def is_main(step: dict[str, Any]) -> bool:
        return step["role"] in ("work", "steady")

    def ride(self, steps: list[dict[str, Any]], row: PlannedWorkout, session: float, name: str) -> dict[str, Any]:
        def zone(step: dict[str, Any]) -> str:
            middle = step["pct"] if step["type"] == "steady" else (step["from_pct"] + step["to_pct"]) / 2
            zones = self.rules.zones_bike.values
            return next(
                one for one in type(zones).model_fields if (top := getattr(zones, one)) is None or middle <= top
            )

        def timed(step: dict[str, Any]) -> dict[str, Any]:
            if step["type"] == "repeat":
                return {"type": "repeat", "count": step["count"], "steps": [timed(one) for one in step["steps"]]}
            return {key: value for key, value in step.items() if key not in ("minutes", "sport", "grows")} | {
                "seconds": round(step["minutes"] * 60)
            }

        def text(step: dict[str, Any]) -> str:
            middle = getattr(self.rules.rpe_base.values.midpoint, zone(step))
            length = time_text(step["minutes"] * 60) + ROLES.get(step["role"], "")
            return f"{length} at RPE {middle - 0.5:g}-{middle + 0.5:g}"

        main = [(step["minutes"], zone(step)) for step in expand(steps) if self.is_main(step)]
        # Outdoors there are no watts to follow.
        lines = [self.repeated(step, text) for step in steps] if row.place == "outdoor" else []
        return {
            "rpe": expected_rpe(self.rules, main, session),
            "lines": lines,
            "heart_rates": self.heart_rates(zone(step) for step in expand(steps)) if row.place == "outdoor" else [],
            # Uses the ID of the row, because another version of the plan can have other steps for the same day.
            "ride": {
                "schema": 1,
                "id": row.id,
                "version": 1,
                "name": name,
                "sport": "bike",
                "steps": [timed(step) for step in steps],
            },
        }

    def line(self, step: dict[str, Any], week: int, drills: list[str]) -> str:
        if step["type"] == "drills":
            chosen = self.next_drills("run", week, None)
            drills += chosen
            return (
                f"{time_text(step['minutes'] * 60)} of drills: "
                + ", ".join(self.about[one].name for one in chosen)
                + "."
            )
        if step["type"] == "drill":
            chosen = self.next_drills("swim", week, step["count"])
            drills += chosen
            return "Drills: " + ", then ".join(f"{self.about[one].name} ({self.amount(one)})" for one in chosen) + "."
        return self.repeated(step, self.text)

    @staticmethod
    def repeated(step: dict[str, Any], text: Any) -> str:
        if step["type"] != "repeat":
            return f"{text(step)}."
        first, *others = step["steps"]
        between = [one for one in others if one["type"] == "rest" or one["role"] in ("recover", "steady")]
        work = [first, *(one for one in others if one not in between)]
        line = f"{step['count']} × " + ("(" if len(work) > 1 else "") + ", then ".join(map(text, work))
        line += ")" if len(work) > 1 else ""
        return line + (f", with {' and '.join(map(text, between))} after each." if between else ".")

    def text(self, step: dict[str, Any]) -> str:
        if step["type"] == "rest":
            return f"{time_text(step['seconds'])} rest"
        if step["type"] == "stride":
            return f"{time_text(step['seconds'])} stride"
        if step["type"] == "float":
            return f"{time_text(step['minutes'] * 60)} of floating and calm breathing"
        if "yards" in step:
            length = f"{step['yards']} yd"
        elif "meters" in step:
            length = f"{step['meters']} m"
        else:
            length = time_text(step["minutes"] * 60)
        effort = f" {EFFORT[step['zone']]}" if "zone" in step and step["role"] not in ROLES else ""
        rpe = step["rpe"]
        # The normal range of the zone, as on an outdoor ride.
        usual = "zone" in step and rpe == getattr(self.rules.rpe_base.values.midpoint, step["zone"])
        shown = f"{rpe - 0.5:g}-{rpe + 0.5:g}" if usual else f"{rpe:g}"
        return f"{length}{ROLES.get(step['role'], '')}{effort} at RPE {shown}"

    def next_drills(self, sport: str, week: int, count: int | None) -> list[str]:
        """The drills take turns, from the stage the plan has reached. A run has all of them."""
        file = self.files[sport]
        stages = [stage for stage in file.stages if stage.from_week <= week]
        if not stages:
            return []
        choice = [*stages[-1].drills, *(one for extra in file.extra if extra.from_week <= week for one in extra.drills)]
        if count is None:
            return choice
        start = self.turns[sport]
        self.turns[sport] += count
        return [choice[(start + index) % len(choice)] for index in range(count)]

    def blocks(self, step: dict[str, Any]) -> list[tuple[int, float]]:
        if step["type"] == "rest":
            return [(step["seconds"], 0.0)]
        if step["type"] == "drill":
            rule = self.library.workouts.swim.drills
            yards = POOL_YARDS if self.metric is None else self.metric.drill_m / M_PER_YARD
            each = rule.minutes_per_25_yards_of_drill * 60 + yards * self.pool_pace_s + rule.rest_seconds
            return [(round(4 * step["count"] * each), DRAWN["drill"])]
        if "yards" in step:
            seconds = step["yards"] * self.pool_pace_s
        elif "meters" in step:
            seconds = step["meters"] / M_PER_YARD * self.pool_pace_s
        else:
            seconds = step["seconds"] if "seconds" in step else step["minutes"] * 60
        return [(round(seconds), step.get("rpe") or DRAWN[step["type"]])]

    def test(self, row: PlannedWorkout) -> dict[str, Any]:
        """The content of a test, as written in the rules (TEST-1 to TEST-3)."""
        content: dict[str, Any] = {"place": row.place}
        if row.sport == "bike":
            ramp = self.rules.test_bike.values
            lines = [
                f"{ramp.warmup_minutes:g} min warm-up at {ramp.warmup_percent:g}% of FTP.",
                f"Then start at {ramp.start_percent:g}% of FTP and add {ramp.step_percent:g}% after each "
                f"{time_text(ramp.step_seconds)}, until you can no longer hold the target.",
                f"{ramp.cooldown_minutes:g} min cool-down at {ramp.cooldown_percent:g}% of FTP.",
            ]
            content["ride"] = self.ramp_test(row)
            content["test_values"] = {"ftp_percent": ramp.ftp_percent_of_best_minute}
        elif row.sport == "run":
            run = self.rules.test_run.values
            lines = [
                f"{run.warmup_minutes:g} min warm-up, easy. Press Lap at the end.",
                f"{run.test_minutes:g} min as fast as you can hold evenly. Press Lap after the first "
                f"{run.test_minutes - LAST_MINUTES:g} min, and again at the end.",
                f"{run.cooldown_minutes:g} min cool-down, easy.",
            ]
            content["test_values"] = {"minutes": run.test_minutes, "hr_minutes": LAST_MINUTES}
            content["blocks"] = [
                (round(run.warmup_minutes * 60), TEST_EFFORT["warmup"]),
                (round(run.test_minutes * 60), TEST_EFFORT["test"]),
                (round(run.cooldown_minutes * 60), TEST_EFFORT["cooldown"]),
            ]
        else:
            swim = self.rules.test_swim.values
            first, second = swim.order_yards
            warmup = swim.warmup_yards
            unit, name, pace = "yd", "yards", self.pool_pace_s
            if self.metric is not None:
                unit, name, pace = "m", "meters", self.pool_pace_s / M_PER_YARD
            lines = [
                *([f"{warmup} {unit} warm-up at RPE {TEST_EFFORT['easy']:g}."] if warmup else []),
                f"{first} {unit} as fast as you can hold evenly. Press Lap at the start and at the end.",
                f"{swim.easy_minutes_between:g} min easy.",
                f"{second} {unit} as fast as you can hold evenly. Press Lap at the start and at the end.",
            ]
            content["test_values"] = {f"first_{name}": first, f"second_{name}": second}
            content["blocks"] = [
                *([(round(warmup * pace), TEST_EFFORT["easy"])] if warmup else []),
                (round(first * pace), TEST_EFFORT["test"]),
                (round(swim.easy_minutes_between * 60), TEST_EFFORT["easy"]),
                (round(second * pace), TEST_EFFORT["test"]),
            ]
            if (pool := self.rules.pool_pace) is not None:
                content["test_values"]["pool_pace_over"] = pool.values.seconds_per_100yd_over_threshold
        return content | {"lines": lines}

    def ramp_test(self, row: PlannedWorkout) -> dict[str, Any]:
        """The steps of the ramp test, up to the highest target the app allows. Riders stop long before that."""
        ramp = self.rules.test_bike.values

        def step(role: str, seconds: float, percent: float) -> dict[str, Any]:
            return {"type": "steady", "role": role, "seconds": round(seconds), "pct": percent}

        count = int((RAMP_TOP - ramp.start_percent) // ramp.step_percent) + 1
        steps = [
            step("warmup", ramp.warmup_minutes * 60, ramp.warmup_percent),
            *(step("test", ramp.step_seconds, ramp.start_percent + n * ramp.step_percent) for n in range(count)),
            step("cooldown", ramp.cooldown_minutes * 60, ramp.cooldown_percent),
        ]
        name = self.items[row.workout].name
        return {"schema": 1, "id": row.id, "version": 1, "name": name, "sport": "bike", "steps": steps}


# --- Templates ---

FITNESS_DAYS = 14
"""The days that show how long swims, rides and runs are now (UI-9)."""
LONG = frozenset({"bike-long", "bike-long-tempo", "bike-race-effort", "run-long", "swim-long"})
"""These templates are as long as the longest recent workout, all others as the average."""
HARD = frozenset({"tempo", "threshold", "vo2max"})
"""The hard zones, as in the planner (P11)."""


@dataclass(frozen=True)
class _Fitness:
    average: float = 0.0
    longest: float = 0.0


def add_templates(session: Session, result: Season, today: date) -> None:
    """Adds every library workout, with the values of the newest planned one of its kind, or else values that suit the
    user now."""
    versions = rows(session)
    if not versions:
        return
    newest = versions[-1][0]
    library = read_stored(session, newest.library_version_id)
    if library is None:
        return
    last: dict[str, PlannedWorkout] = {}
    for version, planned in versions:
        # The values only fit the library they were chosen from.
        if version.library_version_id == newest.library_version_id:
            # A swim in the other unit is written again.
            fits = is_metric(version) == is_metric(newest)
            done = [row for row in planned if row.local_date <= today.isoformat()]
            last |= {row.workout: row for row in done if fits or row.sport != "swim"}
    goal = goal_of(newest.inputs_json)
    week_1 = shape(library.rules.rules, goal, date.fromisoformat(newest.a_race_date)).week_1
    week = max(0, (today - week_1).days // 7 + 1)
    pace = json.loads(newest.inputs_json)["pool_pace_s"]
    fitness = _fitness(session, today, versions[-1][1])
    for item in library.items():
        if not isinstance(item, Brick):
            result.templates += _templates(library, item, last.get(item.id), fitness, pace, week, is_metric(newest))
    wanted = {one for template in result.templates for one in template.drills}
    rule = library.rules.rules.metric
    metric = rule.values if rule is not None and is_metric(newest) else None
    for file in (library.drills.swim, library.drills.run):
        result.drills |= {drill.id: _drill(drill, metric) for drill in file.drills if drill.id in wanted}


def _fitness(session: Session, today: date, planned: list[PlannedWorkout]) -> dict[str, _Fitness]:
    """The usual and the longest time of each sport in the last days. A sport without any goes by the current week of
    the plan."""
    done: dict[str, list[float]] = {sport: [] for sport in ENDURANCE}
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.local_date > (today - timedelta(days=FITNESS_DAYS)).isoformat(),
        CompletedWorkout.local_date <= today.isoformat(),
    )
    for log in session.scalars(query):
        seconds = log.duration_s if log.workout_ms is None else log.workout_ms / 1000
        sport = "bike" if log.sport in ("indoor_bike", "outdoor_bike") else log.sport
        if seconds and sport in done:
            done[sport].append(seconds / 60)
    weeks = [row.week for row in planned if row.local_date <= today.isoformat()] or [row.week for row in planned[:1]]
    # The weeks of the season after this one have the same numbers.
    last = (today + timedelta(weeks=2)).isoformat()
    for sport, minutes in done.items():
        if not minutes and weeks:
            minutes += [
                row.minutes
                for row in planned
                if row.week == weeks[-1] and row.sport == sport and not row.test and row.local_date <= last
            ]
    return {
        sport: _Fitness(sum(found) / len(found), max(found)) if found else _Fitness() for sport, found in done.items()
    }


def _templates(
    library: Library,
    item: BikeWorkout | RunWorkout | SwimWorkout,
    last: PlannedWorkout | None,
    fitness: dict[str, _Fitness],
    pool_pace_s: float,
    week: int,
    metric: bool,
) -> Iterator[Workout]:
    """One, or two for a ride that also exists outdoors."""
    sport = item.id.partition("-")[0]
    test = item.test is not None
    if test:
        steps, minutes = "[]", ceil(ramp_minutes(library.rules.rules)) if sport == "bike" else 0
    elif last is not None:
        steps, minutes = last.steps_json, last.minutes
    else:
        now = fitness[sport]
        length = now.longest if item.id in LONG else now.average
        chosen, minutes = _filled(Filler(library, pool_pace_s, metric), item, length)
        steps = json.dumps(chosen)
    places: tuple[str | None, ...] = (None,)
    if isinstance(item, BikeWorkout):
        places = tuple(None if place == "indoor" else place for place in item.places)
    elif isinstance(item, SwimWorkout):
        places = item.places
    hard = item.rpe >= 5 if isinstance(item, SwimWorkout) and isinstance(item.rpe, float) else False
    if isinstance(item, BikeWorkout | RunWorkout):
        hard = item.zone in HARD
    for place in places:
        row = PlannedWorkout(
            id=item.id,
            local_date="",
            week=week,
            part="",
            sport=sport,
            workout=item.id,
            minutes=minutes,
            hard=hard,
            test=test,
            place=place,
            half_sets=False,
            steps_json=steps,
        )
        # Counts the drill turns separately, so the drills of the plan stay as they are.
        (written,) = _Writer(library, pool_pace_s / 100, {"swim": 0, "run": 0}, metric).write(row, "")
        if not written.minutes:
            written.minutes = ceil(sum(seconds for seconds, _ in written.blocks) / 60)
        yield written.model_copy(update={"id": item.id})


def _filled(
    filler: Filler, item: BikeWorkout | RunWorkout | SwimWorkout, minutes: float
) -> tuple[list[dict[str, Any]], int]:
    """Blocks as in the first one of the plan (P21), and the whole as close to the usual length as its range allows."""
    if isinstance(item, SwimWorkout):
        if "open_water" in item.places:
            made = filler.open_water(minutes, 0)
        else:
            found = filler.swim_item(item.id, minutes, 0) or filler.swim_item(item.id, minutes, 0, shortest=True)
            assert found is not None
            made = found
        return made.steps, made.minutes
    filled = filler.fill(item.id, minutes, 0) or filler.fill(item.id, minutes, 0, shortest=True)
    assert filled is not None
    return filled


@router.get("/plan")
def get_plan(server: ServerDep, device_id: DeviceDep, request: Request) -> Response:
    """304 if the app has it already."""
    with Session(server.engine) as session:
        found = season(session)
        add_templates(session, found, plans.home_today())
        body = found.model_dump_json(exclude_defaults=True).encode()
    tag = f'"{hashlib.sha256(body).hexdigest()}"'
    if request.headers.get("if-none-match") == tag:
        return Response(status_code=304, headers={"ETag": tag})
    return Response(body, media_type="application/json", headers={"ETag": tag})
