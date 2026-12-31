"""Builds the season from the user's values and the approved rules (CAL-1). It is a pure function: the same input gives
the same plan.

Every training value comes from the library. Numbers here only count weeks and days.
"""

from collections.abc import Iterable
from copy import deepcopy
from dataclasses import dataclass, field, replace
from datetime import date, timedelta
from math import ceil, floor
from typing import Any, Literal

from opeka.health import Away, Health, Span, Stage, is_long, is_real, slower, spans, stages
from opeka.library import (
    POOL_YARDS,
    BikeSteady,
    BikeWorkout,
    Brick,
    BrickRun,
    Library,
    Repeat,
    RunWorkout,
    SwimWorkout,
)
from opeka.rules import LAST_WEEK, Milestone, Rules, WeekLayout
from opeka.shape import (
    DAYS,
    Distance,
    Goal,
    easier_weeks,
    is_between,
    is_weekend_shorter,
    last_day,
    layout_of,
    rest_days,
    shape,
)
from opeka.units import M_PER_YARD, pool_meters

Part = Literal["morning", "evening"]
SPORTS = ("swim", "bike", "run", "strength")
ENDURANCE = ("swim", "bike", "run")
ORDER = {"race": 0, "run": 1, "brick": 2, "bike": 3, "swim": 4, "strength": 5}
"""The order of the workouts in a day, by injury risk (CAL-11)."""


@dataclass(frozen=True)
class Race:
    name: str
    day: date
    priority: str
    distance: Distance = "half"
    """Only set for an A race, for the seasons after this one (CAL-28)."""


@dataclass(frozen=True)
class Week:
    """What was logged in the week before the plan started (CAL-12)."""

    sessions: dict[str, int]
    minutes: dict[str, float]
    longest: dict[str, float]
    """The longest session of each sport, in minutes."""


@dataclass(frozen=True)
class Adjustment:
    """A change to one week from the weekly review, which the later weeks build on (ADJ-6)."""

    monday: date
    sport: str
    """`swim`, `bike`, `run` or `all`."""
    zone: str
    """`easy` for the time of the sport, a hard zone for its blocks, or `all`. A swim has only `easy`."""
    change: str
    """`more`: 1.5 times the planned step (P33). `same`: last week's level. `less`: 10% less time in it (P37).
    `recovery`: the whole week becomes a recovery week (P7). `restart`: the time that was really trained becomes the
    new level (P42). `value`: time moves between sports (P35)."""
    detail: tuple[tuple[str, float], ...] = ()
    """Minutes a week, by sport: the level to restart from, or the time that moves."""


@dataclass(frozen=True)
class After:
    """The A race this season follows (CAL-17)."""

    distance: Distance
    raced: date
    full_week: date
    """The Monday of the last full week before its taper."""
    week: Week
    """The training of that week. The recovery is a share of it."""
    skipped: bool = False
    """The user didn't start in the race, so there is nothing to recover from."""
    run_tested: bool = False
    """Whether there was a threshold pace by then."""


@dataclass(frozen=True)
class Felt:
    """A workout of the first weeks that changes the next ones (CAL-26)."""

    id: str
    """The ID of the logged workout."""
    day: date
    sport: str
    kind: str
    """`harder` and `much_harder` shorten the next one. `easier` ends the careful start."""


@dataclass(frozen=True)
class Settling:
    """The first weeks of a new user, in the sports whose value is unknown (CAL-26, P59)."""

    since: date
    until: date
    """The first day after them."""
    sports: tuple[str, ...]
    felt: tuple[Felt, ...] = ()
    """The rated workouts, oldest first."""


ALL_DAY = 24 * 60
WEEK = timedelta(weeks=1)


@dataclass(frozen=True)
class Rise:
    """The FTP went up on this day. The hard rides restart near the last watts that were finished (FTP-4)."""

    day: date
    ratio: float
    """The old FTP divided by the new one."""
    finished: tuple[tuple[float, float], ...] = ()
    """The hard blocks of finished rides, newest first: in % of the FTP then, and in % of the new one."""


@dataclass(frozen=True)
class Inputs:
    today: date
    races: tuple[Race, ...]
    available: dict[tuple[bool, Part], float]
    """Available training minutes by (is_weekend, part_of_day)."""
    before: Week
    pool_pace_s: float
    """Seconds per 100 yd."""
    started: date | None = None
    """The Monday on which this season's plan begins. A later plan counts from here again, but replaces only today and
    later."""
    ftp_tested: date | None = None
    strength_minutes: dict[str, float] = field(default_factory=dict)
    """The minutes of `lower`, `upper_a` and `upper_b`, from the user's exercises (STR-17)."""
    strength_sets: dict[str, tuple[int, ...]] = field(default_factory=dict)
    """The sets of each exercise in them, used to make a workout fit (P60)."""
    adjustments: tuple[Adjustment, ...] = ()
    rises: tuple[Rise, ...] = ()
    """Every increase of the FTP, oldest first."""
    health: Health | None = None
    """Injuries and illnesses of this season. Null if there are none."""
    aways: tuple[Away, ...] = ()
    """Breaks of this season, by sport."""
    goal: Goal = Goal()
    """The race distance or other goal, and the level (CAL-19, CAL-20)."""
    after: After | None = None
    metric_pool: bool = False
    """The pool has 25 or 50 m (P58)."""
    opening: date | None = None
    """The day the user started with the app (CAL-25). From that day, there is something to do until the first Monday.
    """
    settling: Settling | None = None
    until: date | None = None
    """How far the plan has to reach at least (CAL-28), as the first day after it. A single season doesn't use it."""
    wanted: str | None = None
    """The goal the user chose besides the A race, for the time after it (CAL-20)."""
    trained: After | None = None
    """The last full week before the taper, once it is over."""


@dataclass
class Planned:
    day: date
    week: int
    part: Part
    sport: str
    workout: str
    minutes: int
    hard: bool = False
    test: bool = False
    place: str | None = None
    half_sets: bool = False
    fewer_sets: int | None = None
    slower_percent: float | None = None
    note: str | None = None
    """Why the workout differs from the usual plan."""
    steps: list[dict[str, Any]] = field(default_factory=list)


@dataclass
class Plan:
    workouts: list[Planned]
    notes: list[str]
    """What could not be done as the rules ask, in plain words."""


@dataclass
class Level:
    """The training of the last normal week. Increases are counted from here (ADJ-8)."""

    counts: dict[str, int]
    minutes: dict[str, float]
    long_ride: float
    long_run: float
    runs: dict[str, float] = field(default_factory=dict)
    easy_ride: float = 0.0
    new_run: float | None = None
    """The length of a second run in the week it is added. The existing one becomes the long run."""


SHARPENED = ("bike_hard", "run_hard")


class CannotPlan(Exception):
    pass


def coming_a_race(races: Iterable[Race], today: date) -> Race:
    coming = [race for race in races if race.priority == "a" and race.day >= today]
    if not coming:
        raise CannotPlan("Enter your A race.")
    # A season ends with its A race. A later one belongs to the next season (CAL-16).
    return min(coming, key=lambda race: race.day)


def plan(library: Library, inputs: Inputs) -> Plan:
    return _Planner(library, inputs).run()


def zone_of(item: BikeWorkout | RunWorkout | SwimWorkout | Brick) -> str:
    """The zone that an adjustment of this workout is counted under: a hard zone, or `easy`."""
    zone = str(getattr(item, "zone", "easy"))
    return "easy" if zone in ("recovery", "endurance") else zone


class SeasonWeeks:
    """Which weeks of the season build up. For the weekly review."""

    def __init__(self, library: Library, inputs: Inputs) -> None:
        self._planner = _Planner(library, inputs)

    def grows(self, monday: date) -> bool:
        """False for recovery, race and taper weeks, and the easier week after a race. True before the season."""
        return self._planner.grows(self._planner.week_of(monday))

    def week(self, monday: date) -> int:
        """The number of the week, counted back from the A race."""
        return self._planner.week_of(monday)

    def recovers(self, monday: date) -> bool:
        """Whether the calendar has a recovery week here, without those from a weekly review."""
        week = self.week(monday)
        return week in self._planner.after_weeks or week in self._planner.scheduled_recovery

    @property
    def rules(self) -> Rules:
        """The rules for the user's level and distance."""
        return self._planner.rules


def ramp_minutes(rules: Rules) -> float:
    """How long the ramp test takes if the FTP is still right (P4)."""
    rule = rules.test_bike.values
    steps = ceil((10_000 / rule.ftp_percent_of_best_minute - rule.start_percent) / rule.step_percent)
    return rule.warmup_minutes + steps * rule.step_seconds / 60 + rule.cooldown_minutes


class Filler:
    """Chooses the values of a library workout within its ranges (LIB-3). The templates use it too (CUST-2)."""

    week_1 = date.min
    """Only the planner knows the day of a workout."""

    def __init__(self, library: Library, pool_pace_s: float, metric_pool: bool = False) -> None:
        self.rules = library.rules.rules
        self.items = {item.id: item for item in library.items()}
        self.swim_file = library.workouts.swim
        self.pool_pace_s = pool_pace_s
        self.metric = self.rules.metric.values if metric_pool and self.rules.metric is not None else None
        self.sustained = 0

    def fill(
        self, name: str, minutes: float, level: float, shortest: bool = False, share: float = 1.0, moved: float = 0.0
    ) -> tuple[list[dict[str, Any]], int] | None:
        """Chooses a value in every range of a ride or run. None if it doesn't fit the time.

        `share` shortens the hard blocks, in half minutes, also below their range (ADJ-4). A level below 0 does too,
        by that many steps. `moved` is added to the target of the hard blocks (FTP-4).
        """
        item = self.items[name]
        assert isinstance(item, BikeWorkout | RunWorkout) and not isinstance(item.steps, str)
        steps = [step.model_dump(exclude={"grows"}) for step in item.steps]
        progress = self.rules.progression.values
        easy = self.rules.easy_rides.values
        grows: tuple[dict[str, Any], tuple[float, float]] | None = None
        fixed = 0.0
        for raw, step in zip(item.steps, steps, strict=True):
            count = step.get("count", 1)
            inner: list[tuple[Any, dict[str, Any]]] = (
                list(zip(raw.steps, step["steps"], strict=True)) if isinstance(raw, Repeat) else [(raw, step)]
            )
            for source, one in inner:
                if "seconds" in one:
                    fixed += count * one["seconds"] / 60
                    continue
                low, high = source.minutes
                more = 0.0
                if getattr(source, "grows", False):
                    grows = (one, (low, high))
                else:
                    wanted = low + level * progress.block_minutes
                    one["minutes"] = min(high, wanted) if high > low else low
                    if level < 0:
                        one["minutes"] = low
                        if getattr(source, "role", "") == "work":
                            one["minutes"] = max(0.5, floor(wanted * 2) / 2)
                    if share < 1 and getattr(source, "role", "") == "work":
                        one["minutes"] = max(0.5, floor(one["minutes"] * share * 2) / 2)
                    more = max(0.0, wanted - high) / progress.block_minutes
                    fixed += count * one["minutes"]
                if "pct" in one:
                    least, most = source.pct
                    if source.role == "work":
                        one["pct"] = min(most, least + more * progress.then_percent_of_ftp + moved)
                    else:
                        fitting = [pct for pct in (easy.easy, easy.race_effort) if least <= pct <= most]
                        one["pct"] = fitting[0] if fitting else least
        if grows is not None:
            one, (low, high) = grows
            rest = floor(minutes - fixed)
            if rest < low:
                if not shortest:
                    return None
                rest = ceil(low)
            one["minutes"] = min(rest, high)
            fixed += one["minutes"]
        elif fixed > minutes and not shortest:
            return None
        return steps, ceil(fixed)

    def swim_item(self, name: str, minutes: float, week: int, shortest: bool = False) -> Planned | None:
        """A swim is planned by distance. The pool pace only turns it into time (P2)."""
        item = self.items[name]
        assert isinstance(item, SwimWorkout) and not isinstance(item.steps, str)
        pace = self.pool_pace_s / 6000  # minutes per yard
        drills = self.swim_file.drills
        hold = self.rules.workouts.values.sustained_effort_max_rpe
        allowed = [step for step in self.swim_file.sustained_effort_steps if step[1] <= hold]
        steps = [step.model_dump(exclude={"grows"}, exclude_none=True) for step in item.steps]
        time = 0.0
        yards = 0.0
        grows: tuple[dict[str, Any], int, tuple[int, int]] | None = None
        for raw, step in zip(item.steps, steps, strict=True):
            count = step.get("count", 1) if step["type"] == "repeat" else 1
            inner: list[tuple[Any, dict[str, Any]]] = (
                list(zip(raw.steps, step["steps"], strict=True)) if isinstance(raw, Repeat) else [(raw, step)]
            )
            for source, one in inner:
                if one["type"] == "drill":
                    # 4 x (25 yd drill, 25 yd swim), as the library file says.
                    sets = 4 * one["count"]
                    time += sets * (drills.minutes_per_25_yards_of_drill + POOL_YARDS * pace + drills.rest_seconds / 60)
                    yards += sets * 2 * POOL_YARDS
                elif one["type"] == "rest":
                    time += count * one["seconds"] / 60
                elif source.yards == "from_sustained_effort_steps":
                    one["yards"], one["rpe"] = allowed[min(self.sustained, len(allowed) - 1)]
                    time += one["yards"] * pace
                    yards += one["yards"]
                elif source.grows:
                    grows = (one, count, source.yards)
                else:
                    one["yards"] = source.yards[0]
                    time += count * one["yards"] * pace
                    yards += count * one["yards"]
        if grows is not None:
            one, count, (low, high) = grows
            most = self.rules.longest_sessions.values.swim_yards - yards  # the longest swim (TIME-7)
            lengths = floor(min((minutes - time) / pace, most) / count / POOL_YARDS)
            if lengths * POOL_YARDS < low:
                if not shortest:
                    return None
                lengths = low // POOL_YARDS
            one["yards"] = min(lengths * POOL_YARDS, high)
            time += count * one["yards"] * pace
        if self.metric is not None:
            steps, time = self.in_meters(steps, time, pace)
        return Planned(
            self.week_1,
            week,
            "morning",
            "swim",
            name,
            ceil(time),
            hard=item.rpe != "from_steps" and float(item.rpe) >= 5,
            steps=steps,
            place="pool",
        )

    def in_meters(self, steps: list[dict[str, Any]], time: float, pace: float) -> tuple[list[dict[str, Any]], float]:
        """The same swim with each distance in whole there-and-back lengths, and how long it takes then (P58). [pace] is
        in minutes per yard."""
        metric = self.metric
        assert metric is not None
        drill_m, whole = metric.drill_m, metric.swim_round_m

        def changed(step: dict[str, Any], count: int) -> dict[str, Any]:
            nonlocal time
            if step["type"] == "drill":
                time += 4 * step["count"] * (drill_m / M_PER_YARD - POOL_YARDS) * pace
            if step["type"] == "repeat":
                return step | {"steps": [changed(one, step["count"]) for one in step["steps"]]}
            if "yards" not in step:
                return step
            meters = pool_meters(step["yards"], whole)
            time += count * (meters / M_PER_YARD - step["yards"]) * pace
            return {name: one for name, one in step.items() if name != "yards"} | {"meters": meters}

        return [changed(step, 1) for step in steps], time

    def open_water(self, minutes: float, week: int) -> Planned:
        item = self.items["swim-open-water"]
        assert isinstance(item, SwimWorkout) and not isinstance(item.steps, str)
        sources: list[Any] = list(item.steps)
        steps = [step.model_dump(exclude={"grows"}, exclude_none=True) for step in sources]
        left = minutes - sum(step.minutes[0] for step in sources if not getattr(step, "grows", False))
        for source, step in zip(sources, steps, strict=True):
            low, high = source.minutes
            step["minutes"] = min(max(floor(left), low), high) if getattr(source, "grows", False) else low
        total = ceil(sum(step["minutes"] for step in steps))
        return Planned(self.week_1, week, "morning", "swim", item.id, total, place="open_water", steps=steps)


def _parts() -> tuple[Part, ...]:
    return "morning", "evening"


def _halved(sets: int) -> int:
    """Half the sets, rounded up (STR-21)."""
    return (sets + 1) // 2


def _sports(workouts: Iterable[Planned]) -> set[str]:
    """The sports of these workouts. A brick is a ride and a run."""
    found = {one.sport for one in workouts}
    return found | {"bike", "run"} if "brick" in found else found


def _shared(one: Planned, other: Planned) -> bool:
    """Whether both have the same sport, which is never planned twice a day."""
    return bool(_sports([one]) & _sports([other]) & set(SPORTS))


class _Planner(Filler):
    def __init__(self, library: Library, inputs: Inputs) -> None:
        super().__init__(library, inputs.pool_pace_s, inputs.metric_pool)
        self.inputs = inputs
        self.first_run_drills = min(stage.from_week for stage in library.drills.run.stages)
        self.started = inputs.started or inputs.today
        goal = inputs.goal
        self.a_race = coming_a_race(inputs.races, inputs.today) if goal.kind == "race" else None
        self.end = last_day(goal, self.started) if self.a_race is None else self.a_race.day
        # The sharpening of the last week also serves the weeks of B and C races.
        usual = self.rules.workouts.values
        self.sharpening = {slot: schedule[max(schedule)] for slot in SHARPENED if (schedule := getattr(usual, slot))}
        known = [one.minutes[3] / one.sessions[3] for one in self.rules.milestones.values.values() if one.sessions[3]]
        self.least_strength = min(known, default=0.0)
        """Roughly the minutes of one part of the body. The first weeks of a level have no strength to go by (P60)."""
        made = shape(self.rules, goal, self.end, inputs.before)
        self.rules, self.week_1 = made.rules, made.week_1
        self.last_week, self.first_taper = made.last_week, made.first_taper
        self.is_usual = goal.key[1:] == Goal().key[1:]
        self.hard_from = -LAST_WEEK
        """No hard work before this week."""
        self.new_every = 1
        self.newest = -100
        """The last week in which a workout was added to the starting ones."""
        if self.rules.levels is not None:
            level = getattr(self.rules.levels.values, goal.level, None)
            if level is not None and level.easy_weeks_at_start and inputs.after is None:
                self.hard_from = self.week_of(self.started) + level.easy_weeks_at_start
            pace = self.rules.levels.values.beginner if goal.kind == "none" else level
            self.new_every = 1 if pace is None else pace.new_session_every_weeks
        self.moved_up = goal.moved_up and self.rules.level_up is not None
        if self.moved_up and self.rules.level_up is not None:
            self.new_every = max(self.new_every, self.rules.level_up.values.new_session_every_weeks)
        self.is_long_enough = goal.kind != "distance" or self.rules.year_ahead is not None and inputs.after is not None
        """Without a race day, the longest sessions come first (CAL-20)."""
        self.weekend_is_shorter = is_weekend_shorter((key[0], most) for key, most in inputs.available.items())
        self.races = {
            self.week_of(race.day): race
            for race in sorted(inputs.races, key=lambda race: race.priority, reverse=True)
            if race.priority != "a" and self.started <= race.day <= self.end
        }
        after = inputs.after
        easier = easier_weeks(
            self.rules,
            goal,
            self.week_of(self.started),
            None if after is None else after.distance,
            after is None or not after.skipped,
        )
        self.after_weeks, self.scheduled_recovery = easier.after_race, easier.scheduled
        self.first_normal = easier.first_normal
        self.recovery = self.scheduled_recovery | self.after_weeks.keys()
        self.adjustments: dict[int, list[Adjustment]] = {}
        for one in inputs.adjustments:
            self.adjustments.setdefault(self.week_of(one.monday), []).append(one)
            if one.change == "recovery":
                self.recovery.add(self.week_of(one.monday))
        self.notes: list[str] = []
        self.out: list[Planned] = []
        self.returns: dict[str, float] = {}
        self.done: dict[str, float] = {}
        """The level each hard workout had last."""
        self.moved: dict[str, float] = {}
        """How many points FTP increases have changed in its target."""
        self.risen: dict[str, int] = {}
        """How many FTP increases and breaks it already follows."""
        self.spans: list[Span] = spans(inputs.health, None if self.rules.injury is None else self.rules.injury.values)
        if inputs.settling is not None:
            new = inputs.settling
            self.spans += [Span("hard", sport, new.since, new.until, "your first weeks") for sport in new.sports]
        self.stages: list[Stage] = []
        self.retests: dict[str, date] = {}
        """The first day for the test after a long break. Hard work waits for it."""
        self.come_back()
        self.uppers = 0
        self.singles = 0
        self.dropped: list[Planned] = []
        """Workouts that had no room on their own day."""
        self.waited = dict.fromkeys(SPORTS, 0)
        """How many weeks there was no time for a sport (P60)."""
        self.filled = 0
        """How many weeks nothing is added, because the first week already has a sport that is new to the user."""
        self.run_tested = inputs.after is not None and inputs.after.run_tested
        self.tests: dict[int, set[str]] = {}
        self.place_tests()

    # --- After an A race ---

    def between(self, week: int) -> bool:
        """Whether the time stays as it is: until there is a new A race, and until its week 1."""
        return is_between(self.rules, self.inputs.goal, week)

    def recover(self, week: int, share: float) -> dict[str, Planned]:
        """An easy week after the race. A workout that would be too short is left out, so the others are long enough."""
        after, rule = self.inputs.after, self.rules.after_race
        assert after is not None and rule is not None
        days = getattr(rule.values, after.distance)
        rested = after.raced + timedelta(days=days.no_training_days)
        may_run = after.raced + timedelta(days=days.no_run_days)
        slots: dict[str, Planned] = {}
        order = {
            "swim": ("swim_1", "swim_2"),
            "bike": ("long_ride_or_brick", "bike_3_easy", "bike_hard"),
            "run": ("long_run", "run_3_easy", "run_hard"),
        }
        shortest = self.swim_item("swim-repeats-100", 0, week, shortest=True)
        assert shortest is not None
        for sport, names in order.items():
            first = max(rested, may_run) if sport == "run" else rested
            free = [name for name in names if self.slot_day(week, name) > first]
            total = floor(after.week.minutes.get(sport, 0.0) * share)
            least = shortest.minutes if sport == "swim" else self.easy_minimum(sport)
            count = min(after.week.sessions.get(sport, 0), len(free))
            if not count or not total:
                continue
            count = max(1, min(count, floor(total / least)))
            long = total / count
            if sport != "swim" and count > 1:
                long = max(long, min(after.week.longest.get(sport, 0.0) * share, total - (count - 1) * least))
            elif sport != "swim":
                long = min(total, max(least, after.week.longest.get(sport, 0.0) * share))
            for at, name in enumerate(free[:count]):
                minutes = long if at == 0 else (total - long) / (count - 1)
                minutes = min(floor(minutes), self.limit(name, week))
                slots[name] = self.easy(sport, minutes, week, is_long=at == 0 and sport != "swim")
        if week != self.week_of(self.started):
            self.strength(week, after.week.sessions.get("strength", 0), False, slots)
        return slots

    # --- Injury, illness and breaks ---

    def come_back(self) -> None:
        """What each break changes on the way back (P42)."""
        if self.rules.breaks is None:
            return
        rule = self.rules.breaks.values
        for away in self.inputs.aways:
            if away.sport == "strength":
                continue
            found = stages(away, rule)
            self.stages += found
            reason = "your break"
            self.spans += [Span("hard", one.sport, one.start, one.until, reason) for one in found if one.easy]
            if not is_real(away, rule):
                continue
            end = found[-1].until
            self.spans.append(Span("growth", away.sport, away.missed, end, reason))
            self.spans.append(Span("test", away.sport, away.missed, end, reason))
            if is_long(away, rule) and away.sport in ("bike", "run"):
                self.retests[away.sport] = end

    def held(self, kind: str, sport: str, first: date, days: int = 1) -> str | None:
        """Why hard work, increases or tests are on hold, or null."""
        end = first + timedelta(days=days)
        found = next((one.reason for one in self.spans if one.covers(kind, sport, first, end)), None)
        if found is None and kind == "hard" and sport in self.retests and first >= self.retests[sport]:
            return "the test after your break"
        return found

    def slot_day(self, week: int, slot: str) -> date:
        layout = self.layout(week)
        for name in DAYS:
            here = getattr(layout, name)
            if slot in (here.morning, here.evening):
                return self.day(week, name)
        return self.day(week, "sunday")

    def layout(self, week: int) -> WeekLayout:
        """With less time on the weekend, the whole week moves so that its rest day falls there (CAL-21). Not around a
        race, whose days are fixed."""
        moves = self.weekend_is_shorter and week not in self.races and week - 1 not in self.races
        return layout_of(self.rules, moves)

    def may_be_hard(self, week: int) -> bool:
        return week >= self.hard_from and self.is_long_enough

    def day_of(self, name: str, week: int) -> date:
        """The day of a hard workout."""
        is_long_ride = name.startswith("bike-long") or name == "bike-race-effort"
        return self.slot_day(week, "long_ride_or_brick" if is_long_ride else f"{name.partition('-')[0]}_hard")

    def why_easy(self, name: str, week: int) -> str | None:
        """The note that explains an easy workout, or null if it can be hard."""
        reason = self.held("hard", name.partition("-")[0], self.day_of(name, week))
        if reason is None:
            return None
        zone = {"vo2max": "VO2 max"}.get(self.zone(name), self.zone(name))
        return f"Easy instead of {zone}, because of {reason}."

    def move_tests(self, week: int) -> None:
        """Moves tests out of weeks in which their sport is on hold, and plans one as soon as a long break is over."""
        days = {"swim": "swim_1", "bike": "bike_hard", "run": "run_hard"}
        for sport in sorted(self.tests.get(week, set())):
            day = self.slot_day(week, days[sport])
            reason = next((why for kind in ("test", "hard") if (why := self.held_test(kind, sport, day))), None)
            if reason is not None:
                del self.tests[week]
                self.notes.append(f"Week {week}: no {sport} test, because of {reason}.")
                self.postpone_test(sport, week)
        for sport, first in list(self.retests.items()):
            day = self.slot_day(week, days[sport])
            if day < first or self.held_test("test", sport, day) or self.held_test("hard", sport, day):
                continue
            if sport not in self.tests.get(week, set()):
                if not self.is_free(week, sport):
                    # Near a race there is never a free week, and hard work can't wait forever.
                    if not any(self.is_free(one, sport) for one in range(week + 1, self.last_week)):
                        del self.retests[sport]
                    continue
                # The next test is at least 8 weeks away (TEST-4).
                self.tests = {
                    one: what for one, what in self.tests.items() if sport not in what or not 0 < one - week < 8
                }
                self.tests[week] = {sport}
            del self.retests[sport]

    def held_test(self, kind: str, sport: str, day: date) -> str | None:
        """The reason to hold something, without the wait for the test itself."""
        end = day + timedelta(days=1)
        return next((one.reason for one in self.spans if one.covers(kind, sport, day, end)), None)

    def returning(self, one: Planned) -> Planned:
        """One workout on the way back: shorter, and slower."""
        if one.test or one.sport in ("brick", "race") or self.rules.breaks is None:
            return one
        rule = self.rules.breaks.values
        if one.sport == "strength":
            back = [
                away
                for away in self.inputs.aways
                if away.sport == "strength"
                and away.days >= rule.strength.from_days
                and away.back <= one.day < away.back + timedelta(weeks=rule.strength.weeks)
            ]
            if any(is_long(away, rule) for away in back):
                one.half_sets = True
            elif back and not one.half_sets:
                one.fewer_sets = rule.strength.medium.fewer_sets
            return one
        found = [stage for stage in self.stages if stage.sport == one.sport and stage.start <= one.day < stage.until]
        stage = min(found, key=lambda stage: stage.percent, default=None)
        if stage is None or stage.percent == 100 and not stage.slower:
            return one
        share = stage.percent / 100
        new = self.shorter(one, share)
        new.day, new.part, new.hard = one.day, one.part, one.hard and new.workout == one.workout
        new.note = one.note or f"{stage.percent:g}% of the usual time after your break."
        if stage.slower and one.sport == "run":
            new.slower_percent = stage.slower
        if stage.slower and one.sport == "bike" and not new.hard:
            for step in new.steps:
                for part in step["steps"] if step["type"] == "repeat" else [step]:
                    for key in ("pct", "from_pct", "to_pct"):
                        if key in part:
                            part[key] = round(part[key] * (1 - stage.slower / 100), 1)
        return new

    def shorter(self, one: Planned, share: float) -> Planned:
        minutes = one.minutes * share
        if one.sport == "swim":
            if one.place == "open_water":
                return self.open_water(minutes, one.week)
            swim = self.swim_item(one.workout, minutes, one.week)
            swim = swim or self.swim_item("swim-repeats-100", minutes, one.week, shortest=True)
            assert swim is not None
            return swim
        level = self.done.get(one.workout, 0.0) if one.hard else 0.0
        moved = self.moved.get(one.workout, 0.0) if one.hard else 0.0
        filled = self.fill(one.workout, minutes, level, share=share if one.hard else 1.0, moved=moved)
        if filled is None:
            return self.easy(one.sport, minutes, one.week)
        steps, total = filled
        return Planned(one.day, one.week, one.part, one.sport, one.workout, total, place=one.place, steps=steps)

    def restart(self, level: Level, detail: dict[str, float]) -> Level:
        """The level to restart from: the real training, but never more than the plan had (P42)."""
        ratio = min(1.0, detail["run"] / level.minutes["run"]) if level.minutes["run"] else 1.0
        minutes = {
            sport: min(level.minutes[sport], max(detail[sport], level.counts[sport] * self.easy_minimum(sport)))
            for sport in ENDURANCE
        }
        return replace(
            level,
            minutes=level.minutes | minutes,
            long_ride=min(level.long_ride, max(detail["long_ride"], self.easy_minimum("bike"))),
            long_run=min(level.long_run, max(detail["long_run"], self.easy_minimum("run"))),
            runs={name: min(one, max(one * ratio, self.easy_minimum("run"))) for name, one in level.runs.items()},
        )

    def moved_time(self, week: int, target: dict[str, float]) -> dict[str, float]:
        """The time that moved between the sports so far, never further from the milestones than allowed (P35)."""
        rule = self.rules.time_shift
        if rule is None:
            return target
        result = dict(target)
        for sport in ENDURANCE:
            moved = sum(
                minutes
                for start, found in self.adjustments.items()
                for one in found
                if start <= week and one.zone == "time"
                for name, minutes in one.detail
                if name == sport
            )
            most = target[sport] * rule.values.max_percent_from_milestones / 100
            result[sport] = target[sport] + max(-most, min(most, moved))
        return result

    # --- The calendar ---

    def week_of(self, day: date) -> int:
        return (day - self.week_1).days // 7 + 1

    def day(self, week: int, name: str) -> date:
        return self.week_1 + timedelta(weeks=week - 1, days=DAYS.index(name))

    def phase(self, week: int) -> str:
        phases = self.rules.calendar.values.phases
        name = next(name for name in type(phases).model_fields if week <= getattr(phases, name)[1])
        return {"base": "base", "peak": "peak", "taper": "peak"}.get(name, "build")

    def is_free(self, week: int, sport: str) -> bool:
        """Whether a test fits in this week (TEST-5). There is never a second test in the same week."""
        gaps = self.rules.calendar.values.no_test_weeks_before
        races = [*self.races.items(), *([] if self.a_race is None else [(self.last_week, self.a_race)])]
        if any(0 <= race_week - week <= getattr(gaps, race.priority) for race_week, race in races):
            return False
        if sport == "swim" and week in self.rules.outdoors.values.open_water_weeks:
            return False
        # The run test is on Tuesday, so the Sunday before has to be easy on the legs.
        tiring = {*self.races, *self.rules.bricks.values, *self.rules.workouts.values.long_ride} - self.recovery
        if sport == "run" and week - 1 in tiring:
            return False
        first = self.week_of(self.started)
        if self.inputs.after is None:
            first = max(1, first)
        return first <= week <= self.last_week and week not in self.recovery and week not in self.tests

    def place_tests(self) -> None:
        """Places the tests (TEST-4). A test too close to a race moves to a nearby week, or is left out."""
        values = self.rules.calendar.values
        last_ftp = self.inputs.ftp_tested
        wait = timedelta(weeks=values.bike_test_min_weeks_since_last)
        due = [(week, sport) for sport in ENDURANCE for week in getattr(values.test_weeks, sport)]
        if self.inputs.after is not None and self.rules.after_race is not None:
            free = next(
                (self.first_normal + move for move in range(4) if self.is_free(self.first_normal + move, "bike")), None
            )
            if free is not None:
                self.tests[free] = {"bike"}
                last_ftp = self.slot_day(free, "bike_hard")
                due = [(week, sport) for week, sport in due if week > free]
        for week, sport in sorted(due):
            if week < max(1, self.week_of(self.started)):
                continue
            if sport == "bike" and last_ftp is not None and self.slot_day(week, "bike_hard") - last_ftp < wait:
                continue
            free = next((week + move for move in (0, 1, -1, 2, -2, 3) if self.is_free(week + move, sport)), None)
            if free is None:
                self.notes.append(f"Week {week}: no {sport} test, because a race or another test is too close.")
                continue
            self.tests[free] = {sport}
            if sport == "bike":
                last_ftp = self.slot_day(free, "bike_hard")

    def postpone_test(self, sport: str, week: int) -> None:
        """Moves the test to the next week that suits it, unless that is after the next test of this sport anyway."""
        end = min((one for one, sports in self.tests.items() if one > week and sport in sports), default=self.last_week)
        later = next((one for one in range(week + 1, end) if self.is_free(one, sport)), None)
        if later is not None:
            self.tests[later] = {sport}

    # --- The weekly adjustment ---

    def change(self, week: int, sport: str, zone: str = "easy") -> str | None:
        """If several apply, the most cautious one."""
        found = {
            one.change
            for one in self.adjustments.get(week, [])
            if one.sport in (sport, "all") and one.zone in (zone, "all")
        }
        if self.held("growth", sport, self.day(week, "monday"), days=7):
            found.add("same")
        return next((one for one in ("less", "same", "more") if one in found), None)

    def stepped(self, week: int, sport: str, before: float, planned: float, allowed: float) -> float:
        """Minutes, instead of what the plan has. A larger step still keeps to ADJ-1 and ADJ-2."""
        change = self.change(week, sport)
        if change == "same":
            return min(planned, before)
        if change == "less":
            return min(planned, floor(before * self.kept))
        rule = self.rules.extra_step
        if change == "more" and rule is not None and planned > before:
            return max(planned, min(allowed, floor(before + (planned - before) * rule.values.times_planned_step)))
        return planned

    @property
    def kept(self) -> float:
        rule = self.rules.weekly_table
        return 1.0 if rule is None else 1 - rule.values.cut_percent / 100

    def zone(self, name: str) -> str:
        return zone_of(self.items[name])

    def adjust_blocks(self, week: int) -> None:
        """Each hard workout continues from the level it had last, so that level is what repeats."""
        rule = self.rules.extra_step
        for name, level in self.returns.items():
            change = self.change(week, name.partition("-")[0], self.zone(name))
            if change in ("same", "less"):
                self.returns[name] = min(level, self.done[name])
            elif change == "more" and rule is not None:
                self.returns[name] = level + rule.values.times_planned_step - 1
        if self.change(week, "swim") in ("same", "less"):
            self.sustained = max(0, self.sustained - 1)

    # --- How much ---

    def is_normal(self, week: int) -> bool:
        return week not in self.recovery and week not in self.races and week < self.first_taper

    def due(self, week: int) -> dict[str, int]:
        """How many sessions the plan has reached (P14)."""
        if self.between(week):
            return {sport: max(self.each, self.inputs.before.sessions.get(sport, 0)) for sport in SPORTS}
        first = self.rules.milestones.values[1].sessions
        counts = dict(zip(SPORTS, first, strict=True))
        for start, session in self.rules.adding_sessions.values.week.items():
            if start <= week:
                sport = session.partition("_")[0]
                counts[sport] = max(counts[sport], int(session[-1]))
        if week > self.rules.tests.values.third_strength_session_until_week:
            counts["strength"] = min(counts["strength"], 2)
        return {sport: max(self.each, count) for sport, count in counts.items()}

    @property
    def each(self) -> int:
        """How many workouts of each sport every week has (P60)."""
        rule = self.rules.one_of_each
        return 0 if rule is None else rule.values.at_least

    def milestone(self, week: int) -> tuple[dict[str, float], float, float]:
        """Even steps between the milestones, over the normal weeks only (P13)."""
        if self.between(week):
            before_it = self.inputs.before
            stays = {
                sport: max(
                    before_it.minutes.get(sport, 0.0),
                    max(self.each, before_it.sessions.get(sport, 0)) * self.easy_minimum(sport),
                )
                for sport in SPORTS
            }
            return stays, before_it.longest.get("bike", 0.0), before_it.longest.get("run", 0.0)
        goals = self.rules.milestones.values
        before = max(one for one in goals if one <= max(week, 1))
        after = min((one for one in goals if one >= week), default=before)
        steps = [one for one in range(before, after + 1) if self.is_normal(one) or one in (before, after, week)]
        share = steps.index(week) / (len(steps) - 1) if len(steps) > 1 else 0.0

        def between(low: float, high: float) -> float:
            return floor(low + (high - low) * share)

        a: Milestone = goals[before]
        b: Milestone = goals[after]
        minutes = {sport: between(a.minutes[i], b.minutes[i]) for i, sport in enumerate(SPORTS)}
        return minutes, between(a.long_ride, b.long_ride), between(a.long_run, b.long_run)

    def start(self, week: int) -> Level:
        last = self.inputs.before
        target, long_ride, long_run = self.milestone(week)
        due = self.due(week)
        counts = {sport: min(last.sessions.get(sport, 0), due[sport]) for sport in SPORTS}
        # A very short session counts as the shortest one that is ever planned (P13).
        minutes = {
            sport: min(max(last.minutes.get(sport, 0.0), counts[sport] * self.easy_minimum(sport)), target[sport])
            for sport in SPORTS
        }
        for sport in SPORTS:
            if not counts[sport] and self.each:
                counts[sport] = self.each
                if sport in ENDURANCE:
                    minutes[sport] = min(max(target[sport], self.easy_minimum(sport)), self.new_session(sport, 0.0))
                    self.filled += 1
        runs = max(last.sessions.get("run", 0), self.each)
        longest = max(last.longest.get("run", 0.0), self.easy_minimum("run"))
        other = (last.minutes.get("run", 0.0) - longest) / (runs - 1) if runs > 1 else longest
        # The longest run stays the long run when another one is added. It must not start again from the new, short one.
        return Level(
            counts,
            minutes,
            min(long_ride, max(last.longest.get("bike", 0.0), self.easy_minimum("bike"))),
            min(long_run, longest),
            {"run_hard": max(other, self.easy_minimum("run"))} if runs else {},
        )

    def grow(self, week: int, last: Level) -> Level:
        """The level of a week: from the last normal week toward the milestones, never faster than allowed (ADJ-1,
        ADJ-2, CAL-12, CAL-15)."""
        limits = self.rules.limits.values
        longest = self.rules.longest_sessions.values
        target, long_ride, long_run = self.milestone(week)
        target = self.moved_time(week, target)
        due = self.due(week)
        counts = {sport: min(last.counts[sport], due[sport]) for sport in SPORTS}
        # A new session would be the largest step of all.
        held = {sport for sport in ENDURANCE if self.change(week, sport) in ("same", "less")}
        base = dict(zip(SPORTS, self.rules.milestones.values[1].sessions, strict=True))
        # The workouts that the level starts with don't wait (P50).
        waits = week - self.newest < self.new_every
        missing = [
            sport
            for sport in SPORTS
            if counts[sport] < due[sport]
            and sport not in held
            and not (waits and (self.moved_up or counts[sport] >= base[sport]))
        ]
        if self.filled:
            self.filled -= 1
            missing = []
        added = None
        if missing:
            # The workout that should have been there first. One that is never added has all its sessions from the
            # start.
            order = [name.partition("_")[0] for name in self.rules.adding_sessions.values.week.values()]
            due_at = {sport: order.index(sport) if sport in order else -1 for sport in missing}
            added = min(missing, key=lambda sport: (counts[sport] >= base[sport], due_at[sport]))
        minutes: dict[str, float] = {"strength": 0.0}
        new_run = self.new_session("run", last.minutes["run"]) if added == "run" and counts["run"] == 1 else None
        for sport in ENDURANCE:
            before = last.minutes[sport]
            allowed = before + max(
                limits.sport_increase.or_minutes_if_larger, before * limits.sport_increase.percent / 100
            )
            if counts[sport] == 0:
                allowed = 0.0
            if sport == added:
                average = before / counts[sport] if counts[sport] else 0.0
                allowed += self.new_session(sport, average)
            minutes[sport] = self.stepped(week, sport, before, min(target[sport], floor(allowed)), floor(allowed))
        if added is not None:
            if self.moved_up or counts[added] >= base[added]:
                self.newest = week
            counts[added] += 1
        ride_step = max(
            limits.sport_increase.or_minutes_if_larger, last.long_ride * limits.sport_increase.percent / 100
        )
        most_ride = min(floor(last.long_ride + ride_step), longest.bike_minutes)
        most_run = min(floor(self.next_run(last.long_run)), longest.run_minutes)
        return Level(
            counts,
            minutes,
            self.stepped(week, "bike", last.long_ride, min(long_ride, most_ride), most_ride),
            self.stepped(week, "run", last.long_run, min(long_run, most_run), most_run),
            last.runs,
            last.easy_ride,
            new_run,
        )

    def new_session(self, sport: str, average: float) -> float:
        rule = self.rules.limits.values.new_session
        least = max(rule.min_minutes, self.easy_minimum(sport))
        return max(least, average * rule.percent_of_average / 100)

    def next_run(self, before: float, week: int | None = None) -> float:
        """The longest next run (ADJ-2). With a week, also what the review changed there."""
        change = None if week is None else self.change(week, "run")
        if change in ("same", "less"):
            return before * (self.kept if change == "less" else 1)
        rule = self.rules.limits.values.run_session_increase
        # Plans are in whole minutes, so half the usual step must not round down to none.
        return before + max(1.0, min(rule.or_minutes_if_smaller, before * rule.percent / 100))

    def easy_minimum(self, sport: str) -> float:
        least = self.rules.session_lengths.values.easy_min_minutes
        return {"run": least.run, "bike": least.bike}.get(sport, 0.0)

    def factor(self, week: int) -> float:
        """The share of the last normal week. In weeks 36 to 39, the share of week 35."""
        taper = self.rules.taper.values.percent
        if week in taper:
            return taper[week] / 100
        if week in self.recovery or week in self.races:
            return 1 - float(getattr(self.rules.recovery_week.values, self.phase(week))) / 100
        if self.is_restart(week):
            return next(iter(self.rules.race_weeks.values.values())) / 100
        return 1.0

    def grows(self, week: int) -> bool:
        return self.is_normal(week) and not self.is_restart(week)

    def is_restart(self, week: int) -> bool:
        """Week 29 (P9), or the week after a B race in any other week (CAL-8)."""
        before = self.races.get(week - 1)
        if before is not None and before.priority == "b":
            return True
        # Before version 1.18.0 of the rules it was a fixed week, also without a race.
        return self.rules.distances is None and week in self.rules.race_weeks.values

    # --- One week ---

    def run(self) -> Plan:
        first = self.week_of(self.started)
        # A new user doesn't wait for a race that is far away (CAL-25). Before week 1, the time stays as it is.
        waits = self.inputs.opening is None and self.rules.year_ahead is None
        if not self.between(first) and not self.after_weeks and waits:
            if first < 0:
                self.notes.append("The plan starts the week before week 1. Training before it is not planned.")
            first = max(0, first)
        level = self.start(self.first_normal if self.after_weeks else first)
        for week in range(first, self.last_week + 1):
            if week in self.after_weeks and week != self.last_week:
                self.lay_out(week, self.recover(week, self.after_weeks[week]))
                continue
            self.move_tests(week)
            for change in self.adjustments.get(week, []):
                if change.change == "restart":
                    level = self.restart(level, dict(change.detail))
            self.adjust_blocks(week)
            if self.grows(week):
                level = self.grow(week, level)
                if not self.is_long_enough:
                    self.is_long_enough = self.reached(level)
                self.week(week, level, 1.0)
            else:
                self.week(week, level, self.factor(week))
        for race in (*self.races.values(), *([] if self.a_race is None else [self.a_race])):
            self.out.append(Planned(race.day, self.week_of(race.day), "morning", "race", race.name, 0))
        for one in self.out:
            if (
                one.sport == "bike"
                and not one.test
                and (one.week in self.races or (self.a_race is not None and one.week == self.last_week))
            ):
                one.place = self.rules.outdoors.values.race_week_rides
        self.rest_after_race()
        self.open(first)
        self.settle()
        self.out = [one for one in self.out if one.day >= self.inputs.today]
        self.out.sort(key=lambda one: (one.day, one.part != "morning", ORDER[one.sport]))
        return Plan(self.out, self.notes)

    def open(self, first: int) -> None:
        """A workout on the very first day, and the days of the first week that are left until Monday, all of it easy
        (CAL-25)."""
        opening = self.inputs.opening
        if opening is None:
            return
        usual = sorted(
            (one for one in self.out if one.week == first and one.sport != "race"),
            key=lambda one: (one.day, ORDER[one.sport]),
        )
        early = [self.opened(one, one.day - WEEK) for one in usual if opening <= one.day - WEEK < self.started]
        here = usual if opening == self.started else early
        if not any(one.day == opening for one in here):
            sports = [one for one in usual if one.sport != "strength"]
            missed = [one for one in sports if one.day.weekday() < opening.weekday()]
            following = [one for one in sports if one.day.weekday() > opening.weekday()]
            # The first workout of the last day that is already over. Or the next one, which is then done.
            chosen = [one for one in missed if one.day == missed[-1].day] or following
            made = self.first_one(chosen[0], opening) if chosen else None
            if made is not None:
                if not missed:
                    weekday, sport = chosen[0].day.weekday(), chosen[0].sport
                    moved = next(one for one in here if one.day.weekday() == weekday and one.sport == sport)
                    early = [one for one in early if one is not moved]
                    self.out = [one for one in self.out if one is not moved]
                early.append(made)
        self.out += early

    def opened(self, one: Planned, day: date) -> Planned:
        """The same workout on another day, or an easy one instead of a hard one or a test."""
        if one.hard or one.test or one.sport == "brick":
            sport = "bike" if one.sport == "brick" else one.sport
            new = self.easy(sport, one.minutes, one.week)
        else:
            new = replace(one, steps=deepcopy(one.steps))
        new.day, new.part, new.note = day, one.part, None
        new.week = one.week - (0 if day >= self.started else 1)
        return new

    def first_one(self, one: Planned, day: date) -> Planned | None:
        """The evening is still to come, whatever the time of the first start. Null without any time on such a day."""
        parts: tuple[Part, ...] = ("evening", "morning")
        left = {part: self.inputs.available[day.weekday() >= 5, part] for part in parts}
        new = self.opened(one, day)
        part = next((part for part in parts if left[part] >= new.minutes), None)
        if part is None:
            part = max(parts, key=lambda part: left[part])
            week = new.week
            new = self.shorter(new, left[part] / new.minutes)
            new.day, new.week = day, week
            if new.minutes > left[part]:
                self.notes.append(f"{day}: no time for {one.workout}, {new.minutes} minutes.")
                return None
        new.part = part
        return new

    def settle(self) -> None:
        """A careful start that follows how the workouts feel (CAL-26, P59)."""
        new, rule = self.inputs.settling, self.rules.settling_in
        if new is None or rule is None:
            return
        less = {"harder": rule.values.harder, "much_harder": rule.values.much_harder}
        for sport in new.sports:
            mine = [
                at
                for at, one in enumerate(self.out)
                if one.sport == sport and not one.test and new.since <= one.day < new.until
            ]
            mine.sort(key=lambda at: (self.out[at].day, self.out[at].part != "morning"))
            felt = [one for one in new.felt if one.sport == sport]
            cut: dict[int, str] = {}
            for one in felt:
                following = next((at for at in mine if self.out[at].day > one.day), None)
                if following is not None and one.kind in less and cut.get(following) != "much_harder":
                    cut[following] = one.kind
            for at in mine:
                usual = self.out[at]
                known = any(one.kind == "easier" and one.day < usual.day for one in felt)
                share = 1.0 if known else rule.values.start_percent / 100
                note = None if known else "A little shorter in your first weeks."
                if at in cut:
                    percent = less[cut[at]].shorter_percent
                    share *= 1 - percent / 100
                    note = f"{percent:g}% shorter, because the last one felt harder than expected."
                if share == 1:
                    continue
                made = self.shorter(usual, share)
                made.day, made.part, made.week, made.note = usual.day, usual.part, usual.week, usual.note or note
                self.out[at] = made

    def rest_after_race(self) -> None:
        """Easy days in a race week that follows so soon after another race (P56)."""
        after, rule = self.inputs.after, self.rules.after_race
        if after is None or after.skipped or rule is None:
            return
        days = getattr(rule.values, after.distance)
        self.out = [
            one
            for one in self.out
            if one.sport == "race"
            or (one.day - after.raced).days
            > (days.no_run_days if one.sport in ("run", "brick") else days.no_training_days)
        ]

    def reached(self, level: Level) -> bool:
        """Whether the longest ride and run are as long as they get."""
        goals = self.rules.milestones.values
        last = goals[max(goals)]
        return level.long_ride >= floor(last.long_ride) and level.long_run >= floor(last.long_run)

    def week(self, week: int, level: Level, factor: float) -> None:
        if week == self.last_week and self.a_race is not None:
            self.race_week(self.a_race, level)
            return
        slots = self.slots(week, level, factor)
        self.lay_out(week, slots)

    def slots(self, week: int, level: Level, factor: float) -> dict[str, Planned]:
        """Every session of the week by its slot in the layout. The days are chosen later."""
        tests = self.tests.get(week, set())
        slots: dict[str, Planned] = {}
        race = self.races.get(week)
        full = factor == 1.0

        # Runs. ADJ-2 can keep them shorter than the week aims for, and an easier week is a share of what was planned.
        planned = level.minutes["run"]
        if not full and level.runs:
            planned = min(planned, sum(level.runs.values()))
        total = floor(planned * factor)
        long_run: float = floor(level.long_run * factor) if level.counts["run"] > 1 else 0
        others = level.counts["run"] - (1 if long_run else 0)
        long_run = self.make_room("run_hard", week, total, long_run, others)
        if others:
            hard, long_run = self.run_slot(week, tests, total, long_run, others, level, full)
            hard = self.within("run_hard", hard)
            slots["run_hard"] = hard
            if others > 1:
                rest = total - long_run - hard.minutes
                if full:
                    rest = min(
                        rest,
                        floor(self.next_run(level.runs.get("run_3_easy", self.new_session("run", total / 3)), week)),
                    )
                slots["run_3_easy"] = self.easy("run", max(rest, self.easy_minimum("run")), week)
        if long_run and race is None:
            slots["long_run"] = self.easy("run", long_run, week, is_long=True)
        if full:
            level.runs = {name: one.minutes for name, one in slots.items() if one.sport == "run"}

        # Rides
        total = floor(level.minutes["bike"] * factor)
        long_ride: float = floor(level.long_ride * factor) if level.counts["bike"] > 1 else 0
        others = level.counts["bike"] - (1 if long_ride else 0)
        long_ride = self.make_room("bike_hard", week, total, long_ride, others)
        if others:
            hard = self.ride_slot(week, tests, total - long_ride, others)
            hard = self.within("bike_hard", hard)
            slots["bike_hard"] = hard
            if others > 1:
                rest = total - long_ride - hard.minutes
                if hard.test:
                    # The short test leaves time over. It must not make the easy ride jump (ADJ-1).
                    rest = min(rest, level.easy_ride + self.rules.limits.values.sport_increase.or_minutes_if_larger)
                slots["bike_3_easy"] = self.easy("bike", max(rest, self.easy_minimum("bike")), week)
                if full:
                    level.easy_ride = slots["bike_3_easy"].minutes
        if long_ride:
            slots["long_ride_or_brick"] = self.long_ride(
                week, min(long_ride, self.limit("long_ride_or_brick", week)), full, slots
            )

        # Swims
        count = level.counts["swim"]
        for number in range(1, count + 1):
            minutes = floor(level.minutes["swim"] * factor / count)
            name = f"swim_{number}"
            slots[name] = self.swim(
                name, week, min(minutes, self.limit(name, week)), "swim" in tests and number == 1, full
            )
        if full:
            self.sustained += 1

        # The second week after an A race has half the sets (P56).
        half = bool(self.after_weeks) and week == self.week_of(self.started) + 1
        self.strength(week, level.counts["strength"], full and not half, slots)
        return slots

    def make_room(self, slot: str, week: int, total: float, long: float, others: int) -> float:
        """The taper keeps its intensity (P8, P24), so the long session gives way to the short sharpening one."""
        name = self.scheduled(slot, week)
        # Between two seasons, the hard run needs more time than the long run leaves (P56).
        gives = name is not None and (name.endswith("-sharpen") or slot == "run_hard" and self.between(week))
        if not long or name is None or not gives or not self.run_tested and slot == "run_hard" and self.between(week):
            return long
        needed = self.fill(name, 0, 0, shortest=True)
        assert needed is not None
        easy = self.easy_minimum(slot.partition("_")[0]) if others > 1 else 0.0
        left = min(long, total - needed[1] - easy)
        if self.between(week) and left < self.easy_minimum("run"):
            return long
        return max(0.0, left)

    def run_slot(
        self, week: int, tests: set[str], total: float, long_run: float, others: int, level: Level, full: bool
    ) -> tuple[Planned, float]:
        easy = self.easy_minimum("run") if others > 1 else 0.0
        room = total - long_run - easy
        before = level.runs.get("run_hard")
        cap = floor(self.next_run(before, week)) if before and full else room
        if level.new_run is not None and full:
            cap = floor(level.new_run)
        if self.between(week) and self.run_tested:
            cap = room  # As long as before the race, but shorter than the long run was.
        if "run" in tests:
            rule = self.rules.test_run.values
            need = rule.warmup_minutes + rule.test_minutes + rule.cooldown_minutes
            exempt = week in self.rules.tests.values.run_limit_exempt_weeks
            has_run = week - max(0, self.week_of(self.started)) >= 4  # The run test needs 4 weeks of running (TEST-2).
            if self.between(week):
                # Like the hard run, the test takes its time from the long run (P56).
                exempt = need <= total - easy - self.easy_minimum("run")
            if has_run and (exempt or need <= cap):
                self.run_tested = True
                # The next test is at least 8 weeks away, also after a postponed one (TEST-4).
                self.tests = {
                    one: what for one, what in self.tests.items() if "run" not in what or not 0 < one - week < 8
                }
                return self.test("run", need, week), min(long_run, total - need - easy)
            self.notes.append(f"Week {week}: no run test, because {need:g} minutes would be too big a step.")
            if self.between(week) and has_run:
                self.tests[week].discard("run")  # A week with a test has nothing hard, so it must not wait forever.
            else:
                self.postpone_test("run", week)
        name = self.scheduled("run_hard", week)
        if name is not None and not self.run_tested:
            self.notes.append(f"Week {week}: the run stays easy until there is a run test.")
            name = None
        note = None if name is None else self.why_easy(name, week)
        if note is not None:
            name = None
        if name is not None and (hard := self.hard(name, min(room, cap), week)):
            return hard, long_run
        if name is not None:
            self.notes.append(f"Week {week}: the run stays easy, because {name} doesn't fit yet.")
        # Shared evenly, but a newer run may not grow faster than ADJ-2 allows, so this one takes the rest.
        share = (total - long_run) / others
        if others > 1 and full:
            newer = level.runs.get("run_3_easy", self.new_session("run", total / 3))
            share = max(share, total - long_run - floor(self.next_run(newer, week)))
        run = self.easy("run", min(share, cap), week, drills=full)
        run.note = note
        return run, long_run

    def ride_slot(self, week: int, tests: set[str], room: float, others: int) -> Planned:
        if "bike" in tests:
            return self.test("bike", ramp_minutes(self.rules), week)
        name = self.scheduled("bike_hard", week)
        note = None if name is None else self.why_easy(name, week)
        if name is not None and note is None:
            hard = self.hard(
                name,
                min(room - (self.easy_minimum("bike") if others > 1 else 0.0), self.limit("bike_hard", week)),
                week,
            )
            if hard:
                return hard
            self.notes.append(f"Week {week}: the ride stays easy, because {name} doesn't fit yet.")
        minutes = room / others
        if not self.is_usual and self.grows(week):
            minutes = min(max(minutes, self.easy_minimum("bike")), self.limit("bike_hard", week))
        ride = self.easy("bike", minutes, week)
        ride.note = note
        return ride

    def has_room(self, slot: str, week: int) -> bool:
        """A test counts as a hard session (P11, P26), and the day before the bike test is easy."""
        tests = self.tests.get(week, set())
        if not tests:
            return True
        if slot == "run_hard" and "bike" in tests:
            return False
        limits = self.rules.hard_sessions.values.max_per_week
        most = (
            limits.weeks_1_to_8 if week < 9
            else limits.weeks_9_to_12 if week < 13
            else limits.weeks_13_to_16 if week < 17
            else limits.build_and_peak
        )  # fmt: skip
        slots = [
            one for one in ("run_hard", "bike_hard", "long_ride") if week in getattr(self.rules.workouts.values, one)
        ]
        slots = [one for one in slots if one.partition("_")[0] not in tests]
        return slot not in slots[max(0, most - len(tests)) :]

    def scheduled(self, slot: str, week: int) -> str | None:
        schedule: dict[int, str] = getattr(self.rules.workouts.values, slot)
        if not self.may_be_hard(week):
            return None
        if week in self.races:
            # Any B or C race week gets the sharpening of the taper (P24).
            return str(self.sharpening[slot])
        if self.between(week):
            rule = self.rules.after_race
            assert rule is not None
            if week in self.recovery or self.tests.get(week):
                return None
            return str(getattr(rule.values.between, slot)) if slot in SHARPENED else None
        if week in self.recovery and week < self.first_taper or self.is_restart(week) or not self.has_room(slot, week):
            return None
        if week in schedule and schedule[week].endswith("-sharpen") and week < self.first_taper:
            # This workout is written for a race that isn't there. The one of the week before continues.
            earlier = [one for one in schedule if one < week and not schedule[one].endswith("-sharpen")]
            return schedule[max(earlier)]
        return schedule.get(week)

    def long_ride(self, week: int, minutes: float, full: bool, slots: dict[str, Planned]) -> Planned:
        values = self.rules.workouts.values
        tempo = self.scheduled("long_ride", week) if full and week in self.rules.workouts.values.long_ride else None
        note = None if tempo is None else self.why_easy(tempo, week)
        if tempo is not None and (ride := self.hard(tempo, minutes, week)):
            return self.outdoors(ride, week, full)
        race_effort = (
            full and week >= values.race_effort_from_week and not self.is_restart(week) and not self.between(week)
        )
        ride = (
            self.hard("bike-race-effort", minutes, week, fill=True) if race_effort and self.may_be_hard(week) else None
        )
        if ride is not None and ride.minutes < floor(minutes) and self.inputs.goal.distance == "full":
            ride = None  # Its blocks don't fill the longest rides.
        ride = ride or self.easy("bike", minutes, week, is_long=True)
        ride.hard = False
        ride.note = note
        self.outdoors(ride, week, full)
        brick = self.items.get(self.rules.bricks.values.get(week, ""))
        if self.between(week) or not isinstance(brick, Brick) or not full:
            return ride
        short = self.rules.short_bricks
        is_short = short is not None and self.inputs.goal.distance in ("sprint", "olympic")
        if not is_short and "run_3_easy" not in slots:
            return ride
        sunday = self.slot_day(week, "long_ride_or_brick")
        if any(self.held("hard", sport, sunday) for sport in ("bike", "run")) or any(
            stage.sport in ("bike", "run") and stage.start <= sunday < stage.until for stage in self.stages
        ):
            return ride
        if brick.parts[0] == brick.parts[-1] or not isinstance(brick.parts[-1], BrickRun):
            return ride
        if is_short:
            return self.short_brick(week, ride, brick, slots)
        fixed = sum(part.minutes[0] for part in brick.parts[1:-1] if isinstance(part, BrickRun))
        low, high = brick.parts[-1].minutes
        last = floor(min(max(slots["run_3_easy"].minutes - fixed, low), high))
        if ride.minutes + fixed + last > self.limit("long_ride_or_brick", week):
            return ride  # Together they would be too long. The ride and the run stay separate, so neither is lost.
        del slots["run_3_easy"]
        steps = [{"sport": "bike", **step} for step in ride.steps]
        for part in brick.parts[1:]:
            if isinstance(part, BrickRun):
                length = last if part is brick.parts[-1] else part.minutes[0]
                steps.append({"sport": "run", "type": "steady", "minutes": length, "zone": part.zone, "rpe": part.rpe})
        return Planned(
            self.day(week, "sunday"),
            week,
            "morning",
            "brick",
            brick.id,
            floor(ride.minutes + fixed + last),
            place=ride.place,
            steps=steps,
        )

    def short_brick(self, week: int, ride: Planned, brick: Brick, slots: dict[str, Planned]) -> Planned:
        """With two runs a week, a part of the shorter one moves behind the ride (P57)."""
        rule, run = self.rules.short_bricks, brick.parts[-1]
        assert rule is not None and isinstance(run, BrickRun)
        least, most = getattr(rule.values, self.inputs.goal.distance)
        # Intervals and tests keep their length, so then it comes from the other run.
        easy = [
            name for name in ("run_hard", "long_run") if name in slots and not (slots[name].hard or slots[name].test)
        ]
        shorter = min(easy, key=lambda name: slots[name].minutes, default=None)
        if shorter is None:
            return ride
        old = slots[shorter]
        after = min(most, floor(old.minutes - rule.values.run_keeps))
        if after < least or ride.minutes + after > self.limit("long_ride_or_brick", week):
            return ride
        new = self.easy(
            "run", old.minutes - after, week, is_long=old.workout == "run-long", drills=old.workout == "run-easy-drills"
        )
        new.note = old.note
        slots[shorter] = new
        steps = [{"sport": "bike", **step} for step in ride.steps]
        steps.append({"sport": "run", "type": "steady", "minutes": after, "zone": run.zone, "rpe": run.rpe})
        minutes = floor(ride.minutes + after)
        return Planned(
            self.day(week, "sunday"), week, "morning", "brick", brick.id, minutes, place=ride.place, steps=steps
        )

    def outdoors(self, ride: Planned, week: int, full: bool) -> Planned:
        """Whether the ride is outdoors (BIKE-1, BIKE-4)."""
        day = self.slot_day(week, "long_ride_or_brick")
        in_season = self.is_outdoor_season(day)
        if full and in_season and week in self.rules.outdoors.values.outdoor_long_ride_weeks:
            ride.place = "outdoor"
        return ride

    def is_outdoor_season(self, day: date) -> bool:
        goal, rule = self.inputs.goal, self.rules.winter
        if rule is None or goal.winter is None and not goal.south:
            return date(day.year, 3, 21) <= day <= date(day.year, 10, 31)
        if goal.winter is False:
            return True
        first, last = rule.values.south if goal.south else rule.values.north
        return not (first <= day.month <= last if first <= last else day.month >= first or day.month <= last)

    def strength(self, week: int, count: int, full: bool, slots: dict[str, Planned]) -> None:
        taper = self.rules.taper.values
        if week in taper.strength_whole_body:
            both = taper.strength_whole_body[week]
            slots["lower_body"] = self.lift("+".join(both), week, half=True)
            return
        if count == 1 and full and self.rules.strength_days is not None:
            # A single strength workout a week covers the whole body, so nothing waits for two weeks (STR-21). It has
            # half the sets already, so an easier week has only one of its parts.
            pairs = self.rules.strength_days.values.single_rotation
            slots["lower_body"] = self.lift("+".join(pairs[self.singles % len(pairs)]), week, half=True)
            self.singles += 1
        elif count == 1:
            rotation = self.rules.adding_sessions.values.single_strength_rotation
            slots["lower_body"] = self.lift(rotation[self.singles % len(rotation)], week, not full)
            self.singles += 1
        elif count > 1:
            pair = ("upper_a", "upper_b")
            slots["lower_body"] = self.lift("lower", week, not full)
            slots["upper_body"] = self.lift(pair[self.uppers % 2], week, not full)
            self.uppers += 1
            if count > 2 and full:
                layout = self.rules.week_layout.values
                old = layout.monday.evening == "upper_body_from_week_19"
                slots["upper_body_from_week_19" if old else "upper_body_2"] = self.lift(
                    pair[self.uppers % 2], week, not full
                )

    def lift(self, name: str, week: int, half: bool) -> Planned:
        at = min(week, self.first_taper - 1)
        guide = self.milestone(at)[0]["strength"] / max(1, self.due(at)["strength"])
        if self.each:
            guide = max(guide, self.least_strength)
        parts = name.split("+")
        if self.each and half and all(part in self.inputs.strength_sets for part in parts):
            return Planned(self.week_1, week, "evening", "strength", name, self.lifting(parts, 0), half_sets=True)
        minutes = sum(self.inputs.strength_minutes.get(part, guide) for part in parts) / (2 if half else 1)
        return Planned(self.week_1, week, "evening", "strength", name, ceil(minutes), half_sets=half)

    def race_week(self, race: Race, last: Level) -> None:
        rule, week = self.rules.race_week.values, self.last_week
        planned = dict.fromkeys(ENDURANCE, 0)
        for name in type(rule).model_fields:
            session = getattr(rule, name)
            day = self.day(week, name)
            if day >= race.day - timedelta(days=1):  # Nothing is planned on the day before a race (CAL-13).
                continue
            sport = session.workout.partition("-")[0]
            minutes = session.minutes
            if not self.is_usual:
                # Never more sessions, or longer ones, than the last full week had.
                if planned[sport] >= last.counts[sport]:
                    continue
                minutes = min(minutes, max(self.easy_minimum(sport), floor(last.minutes[sport] / last.counts[sport])))
            planned[sport] += 1
            if sport == "swim":
                one = self.swim_item(session.workout, minutes, week, shortest=not self.is_usual)
            else:
                can = self.may_be_hard(week) and not self.held("hard", sport, day)
                hard = self.hard(session.workout, minutes, week) if can else None
                one = hard or self.easy(sport, minutes, week)
                one.hard = hard is not None and session.workout.endswith("-sharpen")
            if one is not None:
                one.day = day
                kept = self.returning(one)
                here = self.in_time(kept, week) if self.each else kept
                if here is None:
                    self.notes.append(f"{day}: no time for {kept.workout}, {kept.minutes} minutes.")
                else:
                    self.out.append(here)

    def in_time(self, one: Planned, week: int) -> Planned | None:
        """The time limits also hold in the week of the race (CAL-3): use the other half of the day, or a shorter
        workout."""
        rooms = {part: self.room(one.day, part, []) for part in _parts()}
        for part in _parts():
            if rooms[part] >= one.minutes:
                return replace(one, part=part)
        part = max(_parts(), key=lambda part: rooms[part])
        new = self.fitted(one, rooms[part], week)
        return None if new is None else replace(new, day=one.day, part=part)

    # --- Days ---

    def limit(self, slot: str, week: int) -> float:
        """The most time its place in the layout has (CAL-3)."""
        layout = self.layout(week)
        for index, name in enumerate(DAYS):
            day = getattr(layout, name)
            for part in ("morning", "evening"):
                if getattr(day, part) == slot:
                    return max(
                        self.inputs.available[index >= 5, "morning"], self.inputs.available[index >= 5, "evening"]
                    )
        return 0.0

    def within(self, slot: str, one: Planned) -> Planned:
        limit = self.limit(slot, one.week)
        return self.easy(one.sport, limit, one.week) if one.minutes > limit else one

    def lay_out(self, week: int, slots: dict[str, Planned]) -> None:
        layout = self.layout(week)
        race = self.races.get(week)
        water = self.rules.outdoors.values
        water_day, replaces = str(water.open_water.day), str(water.open_water.replaces)
        # The rest day stays free, also if it is on the weekend (CAL-21).
        if DAYS.index(water_day) in rest_days(layout) and "swim_2" in slots:
            water_day, replaces = "sunday", "swim_2"
        if week in water.open_water_weeks and race is None and week not in self.recovery and replaces in slots:
            pool = slots.pop(replaces)
            swim = self.open_water(pool.minutes, week)
            slots["open_water"] = swim
            if getattr(layout, water_day).evening == "upper_body_2" and "upper_body_2" in slots:
                slots[replaces] = slots.pop("upper_body_2")
        for name in DAYS:
            day = self.day(week, name)
            here = [slot for part in ("morning", "evening") if (slot := getattr(getattr(layout, name), part)) in slots]
            sessions = [slots[slot] for slot in here]
            if name == water_day and "open_water" in slots:
                sessions.append(slots["open_water"])
            if race is not None and day in (race.day, race.day + timedelta(days=1)):
                continue
            if race is not None and day > race.day:
                sessions = [self.easy(one.sport, one.minutes, week) if one.hard else one for one in sessions]
            for one in sessions:
                one.day = day
            sessions = [self.returning(one) for one in sessions]
            self.fit(day, sessions, race is not None and day == race.day - timedelta(days=1))
        dropped, self.dropped = self.dropped, []
        if self.each and week not in self.after_weeks:
            self.find_room(week, dropped)

    def fit(self, day: date, sessions: list[Planned], morning_only: bool) -> None:
        """Places the workouts of a day: mornings first, never more than there is time for (CAL-3, CAL-11, CAL-13)."""
        weekend = day.weekday() >= 5
        left = {part: self.inputs.available[weekend, part] for part in ("morning", "evening")}
        if morning_only:
            left["evening"] = 0.0
        used: set[str] = set()
        for one in sorted(sessions, key=lambda one: ORDER[one.sport]):
            parts: list[Part] = ["morning", "evening"]
            # Use the other half of the day before putting two in a row.
            parts.sort(key=lambda part: part in used)
            part = next((part for part in parts if left[part] >= one.minutes), None)
            if part is None:
                if self.each:
                    self.dropped.append(one)
                elif not morning_only:
                    self.notes.append(f"{day}: no time for {one.workout}, {one.minutes} minutes.")
                continue
            one.part = part
            left[part] -= one.minutes
            used.add(part)
            self.out.append(one)

    # --- One of each (P60) ---

    def find_room(self, week: int, dropped: list[Planned]) -> None:
        """A workout without room on its day goes to another one, and no sport has two before each has one (CAL-27)."""
        here = [one for one in self.out if one.week == week]
        strength = sum(one.sport == "strength" for one in (*here, *dropped))
        dropped = sorted(dropped, key=lambda one: (one.sport in _sports(here), ORDER[one.sport], one.day))
        for one in dropped:
            if self.move(week, one, here):
                continue
            if one.sport not in _sports(here) and one.sport != "brick" and self.make_way(week, one, here):
                continue
            self.notes.append(f"{one.day}: no time for {one.workout}, {one.minutes} minutes.")
        left = [one for one in here if one.sport == "strength"]
        if strength > 1 and len(left) == 1 and "+" not in left[0].workout and week not in self.recovery:
            self.widen(week, left[0])
        found = _sports(here)
        self.waited = {sport: 0 if sport in found else count + 1 for sport, count in self.waited.items()}

    def move(self, week: int, one: Planned, here: list[Planned]) -> bool:
        """Moves a workout to the day of the week that suits it best. A hard one needs a day that breaks no rule
        (CAL-7)."""
        places = [
            (self.clashes(one, day, here), sum(other.day == day for other in here), part == "evening", day, part)
            for day in self.training_days(week)
            for part in _parts()
            if self.room(day, part, here) >= one.minutes and not any(o.day == day and _shared(o, one) for o in here)
        ]
        if one.hard or one.test:
            places = [place for place in places if not place[0]]
        if not places:
            return False
        *_, one.day, one.part = min(places)
        self.out.append(one)
        here.append(one)
        return True

    def make_way(self, week: int, one: Planned, here: list[Planned]) -> bool:
        """Makes room for a sport the week would not have at all: shorter, instead of the second workout of another
        sport, or in turn with one."""
        days = self.training_days(week)
        rooms = [(self.room(day, part, here), day, part) for day in days for part in _parts()]
        for room, day, part in sorted(rooms, key=lambda found: (-found[0], found[1], found[2])):
            if self.take(self.fitted(one, room, week), day, part, here):
                return True
        counts = {sport: sum(sport in _sports([other]) for other in here) for sport in SPORTS}
        for in_turn in (False, True):
            instead = [
                other
                for other in here
                if other.sport in SPORTS
                and not other.test
                and other.day in days
                and (self.waited[one.sport] > self.waited[other.sport] if in_turn else counts[other.sport] > 1)
            ]
            instead.sort(key=lambda other: (other.hard, other.workout.endswith("-long"), other.minutes, other.day))
            for other in instead:
                rest = [each for each in here if each is not other]
                room = self.room(other.day, other.part, rest)
                new = self.fitted(one, room, week)
                if new is not None and not any(o.day == other.day and _shared(o, new) for o in rest):
                    here.remove(other)
                    self.out = [each for each in self.out if each is not other]
                    self.notes.append(
                        f"{other.day}: {one.sport} instead of {other.workout}, so the week has each sport."
                    )
                    return self.take(new, other.day, other.part, here)
        return False

    def take(self, one: Planned | None, day: date, part: Part, here: list[Planned]) -> bool:
        if one is None or any(other.day == day and _shared(other, one) for other in here):
            return False
        one.day, one.part = day, part
        self.out.append(one)
        here.append(one)
        return True

    def fitted(self, one: Planned, room: float, week: int) -> Planned | None:
        """A workout of the same sport in this time, easy if it has to be shorter. Null if its shortest workout is
        longer."""
        if one.minutes <= room and not one.hard and not one.test:
            return replace(one)
        if one.sport != "strength":
            new = self.easy(one.sport, min(one.minutes, room), week)
            return new if new.minutes <= room else None
        return self.lifted(one.workout.split("+"), room, week)

    def lifted(self, parts: list[str], room: float, week: int) -> Planned | None:
        """A strength workout with fewer and fewer sets, then with only one part of the body, in turn."""
        sets, rule = self.inputs.strength_sets, self.rules.one_of_each
        assert rule is not None
        if not all(part in sets for part in parts):
            # Without any exercises there is only a guide value.
            if room < self.least_strength / 2:
                return None
            return Planned(self.week_1, week, "evening", "strength", "+".join(parts), floor(room), half_sets=True)
        for some in (parts, [parts[week % len(parts)]]):
            most = max((_halved(count) for part in some for count in sets[part]), default=0)
            for fewer in range(max(1, most - rule.values.least_sets + 1)):
                minutes = self.lifting(some, fewer)
                if minutes <= room:
                    return Planned(
                        self.week_1, week, "evening", "strength", "+".join(some), minutes, half_sets=True,
                        fewer_sets=fewer,
                    )  # fmt: skip
        return None

    def lifting(self, parts: list[str], fewer: int) -> int:
        """The minutes of half the sets, minus this many (STR-17)."""
        rule = self.rules.one_of_each
        assert rule is not None
        sets = [
            max(rule.values.least_sets, _halved(count) - fewer)
            for part in parts
            for count in self.inputs.strength_sets[part]
        ]
        return ceil(sum(sets) * 0.5 + (sum(sets) - 1) * 2 + len(sets) - 1) if sets else 0

    def widen(self, week: int, one: Planned) -> None:
        """If only one strength workout is left, it covers the whole body (STR-21)."""
        if self.rules.strength_days is None:
            return
        others = [other for other in self.out if other.week == week and other is not one]
        pairs = self.rules.strength_days.values.single_rotation
        new = self.lift("+".join(pairs[self.singles % len(pairs)]), week, half=True)
        fits = self.fitted(new, self.room(one.day, one.part, others), week)
        if fits is None:
            return
        self.singles += 1
        one.workout, one.minutes = fits.workout, fits.minutes
        one.half_sets, one.fewer_sets = True, fits.fewer_sets

    def training_days(self, week: int) -> list[date]:
        rest, race = rest_days(self.layout(week)), self.races.get(week)
        days = [self.day(week, name) for at, name in enumerate(DAYS) if at not in rest]
        if race is not None:
            days = [day for day in days if not -1 <= (day - race.day).days <= 1]
        return days

    def room(self, day: date, part: Part, here: list[Planned]) -> float:
        used = sum(one.minutes for one in here if one.day == day and one.part == part)
        return self.inputs.available[day.weekday() >= 5, part] - used

    def clashes(self, one: Planned, day: date, here: list[Planned]) -> int:
        """How many rules of CAL-7 this day would break."""
        near = {gap: [other for other in here if (other.day - day).days == gap] for gap in (-1, 0, 1)}

        def is_big_run(other: Planned) -> bool:
            return other.sport == "run" and (other.hard or other.test or other.workout == "run-long")

        def is_hard(other: Planned) -> bool:
            return other.hard or other.test

        legs = one.sport == "strength" and "lower" in one.workout
        found = 0
        if one.sport == "run" or legs or is_hard(one):
            found += any(is_big_run(other) for other in near[1])
        if legs or is_hard(one):
            found += any(is_hard(other) and other.sport in ("bike", "run") for other in near[1])
        if is_hard(one):
            found += any(is_hard(other) for other in (*near[-1], *near[0]))
            found += any(other.sport == "strength" and "lower" in other.workout for other in near[-1])
        if is_big_run(one):
            found += any(other.sport in ("run", "brick") for other in near[-1])
        return found

    # --- Workouts ---

    def add_easy(self, week: int, name: str, part: Part, sport: str, minutes: float) -> None:
        one = self.easy(sport, minutes, week)
        one.day, one.part = self.day(week, name), part
        self.out.append(one)

    def test(self, sport: str, minutes: float, week: int) -> Planned:
        name = {"bike": "bike-test-ramp", "run": "run-test-30", "swim": "swim-test"}[sport]
        return Planned(self.week_1, week, "morning", sport, name, ceil(minutes), test=True)

    def easy(self, sport: str, minutes: float, week: int, is_long: bool = False, drills: bool = False) -> Planned:
        """The first easy workout that fits this length."""
        if sport == "swim":
            return self.swim("swim_1", week, minutes, False, False)
        names = {"bike": ["bike-endurance", "bike-recovery"], "run": ["run-easy"]}[sport]
        if is_long:
            names.insert(0, f"{sport}-long")
        # Before the first stage of the library there are no drills to do.
        if drills and week >= self.first_run_drills:
            names.insert(0, "run-easy-drills")
        for name in names:
            if filled := self.fill(name, minutes, 0):
                steps, total = filled
                return Planned(self.week_1, week, "morning", sport, name, total, steps=steps)
        # If the time is shorter than the shortest workout, that one is used.
        steps, total = self.fill(names[-1], minutes, 0, shortest=True) or ([], 0)
        return Planned(self.week_1, week, "morning", sport, names[-1], total, steps=steps)

    def hard(self, name: str, room: float, week: int, fill: bool = False) -> Planned | None:
        """A hard workout at the level it has reached, or shorter if the time is short (P21). With `fill`, the blocks
        take up the whole ride."""
        sport = name.partition("-")[0]
        if (week != self.last_week or self.a_race is None) and self.held("hard", sport, self.day_of(name, week)):
            return None
        if sport == "bike" and not fill:
            self.follow_ftp(name, week)
        moved = self.moved.get(name, 0.0)
        start = self.returns.get(name, 0)
        whole = floor(start)
        levels = [float(one) for one in range(60)] if fill else [start, *(float(one) for one in range(whole, -1, -1))]
        share = self.kept if self.change(week, sport, self.zone(name)) == "less" else 1.0
        best = None
        for level in levels:
            filled = self.fill(name, room, level, share=share, moved=moved)
            if filled is None:
                if fill:
                    break
                continue
            best = (level, *filled)
            if not fill or filled[1] >= floor(room):
                break
        if best is None:
            return None
        level, steps, total = best
        self.done[name] = level
        # The level only grows while the weeks do.
        self.returns[name] = level + (0 if self.between(week) else 1)
        return Planned(self.week_1, week, "morning", sport, name, total, hard=True, steps=steps)

    def follow_ftp(self, name: str, week: int) -> None:
        """After an increase, the ride restarts near the last watts that were finished in its zone, but not below that
        zone (FTP-4, FTP-5). If that is still too large a step, the blocks get shorter."""
        rule = self.rules.ftp_steps
        day = self.day_of(name, week)
        events: list[tuple[date, Rise | Away]] = [(one.day, one) for one in self.inputs.rises]
        events += [(one.back, one) for one in self.inputs.aways if one.sport == "bike"]
        events.sort(key=lambda one: (one[0], isinstance(one[1], Away)))
        due = [one for when, one in events if when <= day][self.risen.get(name, 0) :]
        self.risen[name] = self.risen.get(name, 0) + len(due)
        item = self.items[name]
        # A workout that hasn't been done yet starts at its lowest level anyway.
        if rule is None or name not in self.returns or not isinstance(item, BikeWorkout):
            return
        work = [
            (one.minutes[0], one.pct[0])
            for step in item.steps
            for one in (step.steps if isinstance(step, Repeat) else [step])
            if isinstance(one, BikeSteady) and one.role == "work"
        ]
        if not work:
            return
        low, least = work[0]
        for rise in due:
            level = self.returns[name]
            filled = self.fill(name, ALL_DAY, level, moved=self.moved.get(name, 0.0))
            assert filled is not None
            block = next(
                one
                for step in filled[0]
                for one in (step["steps"] if step["type"] == "repeat" else [step])
                if one["role"] == "work"
            )
            planned = block["pct"]
            edge = self.zone_edge(planned)
            if isinstance(rise, Away):
                # Lower targets after a break, which then grow again in normal steps (P42). The saved FTP stays.
                breaks = self.rules.breaks
                less = 0.0 if breaks is None else slower(rise, breaks.values)
                if less:
                    target = max(edge, floor(planned * (1 - less / 100)))
                    self.moved[name] = self.moved.get(name, 0.0) + target - planned
                continue
            last = next(
                (new for old, new in rise.finished if self.zone_edge(old) == edge),
                planned * rise.ratio,
            )
            target = max(edge, min(planned, floor(last)))
            if target > last * (1 + rule.values.above_last_watts_percent / 100):
                # In half minutes, so that the next step is a whole one again.
                shorter = floor(block["minutes"] * (1 - rule.values.shorter_percent / 100) * 2) / 2
                self.returns[name] = min(level, (shorter - low) / self.rules.progression.values.block_minutes)
                self.moved[name] = target - least
            else:
                self.moved[name] = self.moved.get(name, 0.0) + target - planned

    def zone_edge(self, percent: float) -> float:
        """The lowest whole % of FTP in the zone of this target."""
        zones = self.rules.zones_bike.values
        tops = [top for one in type(zones).model_fields if (top := getattr(zones, one)) is not None]
        return max((top + 1 for top in tops if top < percent), default=0)

    # --- Swims ---

    def swim(self, slot: str, week: int, minutes: float, is_test: bool, full: bool) -> Planned:
        if is_test:
            return self.test("swim", minutes, week)
        schedule: dict[int, str] = getattr(self.rules.workouts.values, slot)
        note = None
        reached = 1 if self.between(week) else week
        name = schedule[max((one for one in schedule if one <= reached), default=min(schedule))]
        # Outside normal weeks, the easy repeats replace it. They suit recovery and taper.
        names = [name, "swim-technique", "swim-repeats-100"] if full else ["swim-repeats-100"]
        reason = self.held("hard", "swim", self.slot_day(week, slot))
        for one in names:
            if planned := self.swim_item(one, minutes, week):
                if planned.hard and reason is not None:
                    note = f"Easy instead of hard, because of {reason}."
                    continue
                if planned.hard and not self.may_be_hard(week):
                    continue
                planned.note = note
                return planned
        shortest = self.swim_item(names[-1], minutes, week, shortest=True)
        assert shortest is not None
        return shortest
