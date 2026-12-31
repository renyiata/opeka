"""The calendar of a season for the user's level, race and goal (CAL-19, CAL-20).

The planner knows one calendar: weeks 1 to 39, counted back from the A race, for a 70.3 at the intermediate level.
This module changes the approved rules so that the same planner makes the other plans. The 70.3 plan itself stays
unchanged.
"""

import json
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any, Literal, Protocol, get_args

from opeka.rules import LAST_WEEK, LevelStart, LongestSessions, Milestone, Phases, RaceDistance, Rules, WeekLayout

Distance = Literal["sprint", "olympic", "half", "full"]
LevelName = Literal["beginner", "intermediate", "advanced"]
DAYS = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
DISTANCES: tuple[Distance, ...] = get_args(Distance)
LEVELS: tuple[LevelName, ...] = get_args(LevelName)
WEEK = timedelta(weeks=1)
LAST_NORMAL = 35
"""The last week before the taper."""
AHEAD = timedelta(weeks=26)
"""How far a plan without a race day reaches at least. This only decides how much is shown."""


@dataclass(frozen=True)
class Goal:
    """What the plan is for. The default is the only plan that existed at first."""

    kind: Literal["race", "distance", "none", "between"] = "race"
    """An A race with its date, a race without one, no race, or the time after an A race until the next one is entered.
    """
    distance: Distance = "half"
    level: LevelName = "intermediate"
    winter: bool | None = None
    """Whether rides stay indoors in winter (BIKE-4). Null if the user didn't choose, which keeps the dates of BIKE-1.
    """
    south: bool = False
    carried: bool = False
    """The plan follows another one, so it starts from the newest training, even if that is above the first week of the
    level."""
    last_week: int = LAST_WEEK
    """The last week of the calendar. Without a race day it moves on automatically."""
    short_taper: bool = False
    """The A race before this one was so close that the taper is short (P56)."""
    moved_up: bool = False
    """The level went up automatically, so workouts are added slowly (CAL-30)."""

    @property
    def key(self) -> tuple[str, str, str]:
        """What starts a new season when it changes."""
        return self.kind, "" if self.kind == "none" else self.distance, self.level


class Before(Protocol):
    @property
    def sessions(self) -> dict[str, int]: ...
    @property
    def minutes(self) -> dict[str, float]: ...
    @property
    def longest(self) -> dict[str, float]: ...


@dataclass(frozen=True)
class Shape:
    rules: Rules
    week_1: date
    last_week: int
    first_taper: int
    """One after the last week if there is no race to taper for."""


def goal_of(inputs_json: str) -> Goal:
    """The goal that a saved plan was made for."""
    found: dict[str, Any] = json.loads(inputs_json).get("goal", {})
    return Goal(**found)


def distance_of(rules: Rules, bike_m: float | None) -> Distance:
    """The distance of a race, by its ride, whose length differs most. A race without one is planned as before."""
    if rules.distances is None or not bike_m:
        return "half"
    distances, km = rules.distances.values, bike_m / 1000

    def apart(name: Distance) -> float:
        usual = getattr(distances, name).race_bike_km
        return float(max(km / usual, usual / km))

    return min(DISTANCES, key=apart)


def until(rules: Rules, today: date) -> date | None:
    """CAL-28: the Monday after the last week that the plan should have. Null in older libraries."""
    if rules.year_ahead is None:
        return None
    return today - timedelta(days=today.weekday()) + (rules.year_ahead.values.weeks + 1) * WEEK


def is_close(rules: Rules | None, raced: date, following: date) -> bool:
    """Whether the next race is too soon after an A race for a whole taper (P56)."""
    if rules is None or rules.after_race is None:
        return False
    return (following - raced).days <= rules.after_race.values.close_race.weeks * 7


def last_week_from(rules: Rules, started: date, today: date) -> int:
    """Adds whole rounds of the repeated weeks until the plan reaches far enough."""
    assert rules.without_date is not None
    end = until(rules, today)
    first, last = rules.without_date.values.repeat_weeks
    weeks = last + (last - first + 1)
    while started + weeks * WEEK < (today + AHEAD if end is None else end):
        weeks += last - first + 1
    return weeks


def last_day(goal: Goal, started: date) -> date:
    """The last day of a plan without a race day."""
    return started - timedelta(days=started.weekday()) + goal.last_week * WEEK - timedelta(days=1)


@dataclass(frozen=True)
class FirstWeek:
    """Replaces the logs of the week before the start for a user without any (CAL-24)."""

    sessions: dict[str, int]
    minutes: dict[str, float]
    longest: dict[str, float]


def first_week(rules: Rules, level: str) -> FirstWeek | None:
    """The training a plan of this [level] begins with. The planner never starts above the first week of the plan
    itself."""
    if rules.levels is None:
        return None
    names = ("swim", "bike", "run", "strength")
    goals = rules.milestones.values
    usual = goals[min(goals)]
    start: LevelStart | None = getattr(rules.levels.values, level, None)
    sessions = usual.sessions if start is None else start.sessions
    minutes = usual.minutes if start is None else start.minutes
    longest = {
        name: minutes[at] if sessions[at] == 1 else minutes[at] * long / usual.minutes[at]
        for name, at, long in (("bike", 1, usual.long_ride), ("run", 2, usual.long_run))
    }
    return FirstWeek(dict(zip(names, sessions, strict=True)), dict(zip(names, minutes, strict=True)), longest)


def shape(rules: Rules, goal: Goal, end: date, before: Before | None = None) -> Shape:
    """[end] is the day of the A race, or the last day of a plan without one."""
    week_1 = end - timedelta(days=end.weekday()) - (goal.last_week - 1) * WEEK
    if rules.distances is None or rules.levels is None or rules.rest_days is None or rules.without_date is None:
        return Shape(rules, week_1, LAST_WEEK, LAST_NORMAL + 1)
    levels, rest = rules.levels.values, rules.rest_days.values
    distance: RaceDistance = getattr(rules.distances.values, goal.distance)
    if goal.kind != "race":
        rules = _repeated(rules, goal)
    first_taper = LAST_NORMAL + 1 if goal.kind == "race" else goal.last_week + 1
    if goal.short_taper and rules.after_race is not None:
        first_taper = LAST_WEEK + 1 - rules.after_race.values.close_race.taper_weeks
        rules = _short_taper(rules, first_taper)
    if goal.distance in ("sprint", "olympic") and goal.kind in ("race", "distance"):
        rules = _short_bricks(rules)
    level: LevelStart | None = getattr(levels, goal.level, None)
    if goal.key[1:] != ("half", "intermediate") or goal.kind == "distance" or goal.carried:
        rules = _sized(rules, goal, distance, level, before if goal.carried else None)
    pace = level
    if goal.kind == "none":
        pace = levels.beginner
    if pace is not None:
        rules = _paced(rules, pace)
    if goal.level == "beginner":
        rules = _with(rules, "week_layout", rest.beginner)
        # The test of this plan is longer than any run so far, so it waits until that is no big step.
        rules = _with(rules, "tests", rules.tests.values.model_copy(update={"run_limit_exempt_weeks": ()}))
    return Shape(rules, week_1, goal.last_week, first_taper)


def _with(rules: Rules, name: str, values: Any) -> Rules:
    return rules.model_copy(update={name: getattr(rules, name).model_copy(update={"values": values})})


@dataclass(frozen=True)
class Easier:
    """The easy weeks of a plan."""

    after_race: dict[int, float]
    """By week, the share of the last full week (P56)."""
    scheduled: set[int]
    """The recovery weeks of the calendar."""
    first_normal: int


def is_between(rules: Rules, goal: Goal, week: int) -> bool:
    """Whether the time stays as it is until there is a new A race, and until its week 1 (P56)."""
    return rules.after_race is not None and (goal.kind == "between" or goal.carried and week < 1)


def easier_weeks(rules: Rules, goal: Goal, first: int, raced: Distance | None, recovers: bool = True) -> Easier:
    """[first]: the week in which the plan starts. [raced]: the distance of the A race before it, if it follows one."""
    scheduled = set(rules.calendar.values.recovery_weeks)
    if rules.after_race is None:
        return Easier({}, scheduled, first)
    rule, after = rules.after_race.values, {}
    if raced is not None and recovers:
        after = {first + at: percent / 100 for at, percent in enumerate(getattr(rule, raced).percent)}
    normal = first + len(after)
    if is_between(rules, goal, first):
        every = rule.between.recovery_every_weeks
        last = goal.last_week if goal.kind == "between" else 0
        # Before week 1, the recovery weeks continue the rhythm of the calendar.
        rest = 0 if goal.kind == "race" else (normal - 1) % every
        scheduled = {week for week in scheduled if not is_between(rules, goal, week)}
        scheduled |= {week for week in range(first, last + 1) if week % every == rest}
    if raced is not None:
        # Not so soon after the recovery from the race, and never in the week with the FTP test.
        scheduled -= set(range(first, normal + 2))
    return Easier(after, scheduled, normal)


def _short_taper(rules: Rules, first: int) -> Rules:
    """Keeps the last weeks of the usual taper. The others are normal again."""
    taper, calendar = rules.taper.values, rules.calendar.values
    phases = calendar.phases.model_copy(
        update={"peak": (calendar.phases.peak[0], first - 1), "taper": (first, calendar.phases.taper[1])}
    )
    rules = _with(rules, "calendar", calendar.model_copy(update={"phases": phases}))
    return _with(
        rules,
        "taper",
        taper.model_copy(
            update={
                name: {week: one for week, one in getattr(taper, name).items() if week >= first}
                for name in ("percent", "strength_sessions", "strength_whole_body")
            }
        ),
    )


def _short_bricks(rules: Rules) -> Rules:
    """Bricks for Sprint and Olympic, always easy (P57). Before library version 1.20.0 there were none, because these
    plans have no third run to replace."""
    if rules.short_bricks is None:
        return rules
    return _with(rules, "bricks", dict.fromkeys(rules.bricks.values, rules.short_bricks.values.workout))


def _sized(rules: Rules, goal: Goal, distance: RaceDistance, level: LevelStart | None, before: Before | None) -> Rules:
    """The milestones from the first week of the level to the highest week of the distance."""
    goals = rules.milestones.values
    usual_first, usual_peak = goals[min(goals)], goals[max(goals)]
    sessions = usual_first.sessions if level is None else level.sessions
    first = list(usual_first.minutes if level is None else level.minutes)
    # The longest ride and run have the same share of the week as in the 70.3 plan, or are the only ones.
    long_ride, long_run = (
        first[at] if sessions[at] == 1 else first[at] * usual / usual_first.minutes[at]
        for at, usual in ((1, usual_first.long_ride), (2, usual_first.long_run))
    )
    if goal.distance == "half":
        peak = list(usual_peak.minutes)
        peak_ride, peak_run = usual_peak.long_ride, usual_peak.long_run
    else:
        usual = sum(usual_peak.minutes[:3])
        peak = [minutes * distance.hours * 60 / usual for minutes in usual_peak.minutes[:3]] + [usual_peak.minutes[3]]
        peak_ride, peak_run = distance.longest.bike_minutes, distance.longest.run_minutes
    most = (*distance.sessions, distance.strength_at_most)
    if before is not None:
        names = ("swim", "bike", "run", "strength")
        done = [before.sessions.get(name, 0) for name in names]
        sessions = tuple(max(a, min(b, top)) for a, b, top in zip(sessions, done, most, strict=True))  # type: ignore[assignment]
        first = [max(a, before.minutes.get(name, 0.0)) for a, name in zip(first, names, strict=True)]
        long_ride = max(long_ride, before.longest.get("bike", 0.0))
        long_run = max(long_run, before.longest.get("run", 0.0))
    first = [min(a, b) for a, b in zip(first, peak, strict=True)]
    long_ride, long_run = min(long_ride, peak_ride), min(long_run, peak_run)

    def share(week: int, usual: float, low: float, high: float) -> float:
        """How far the 70.3 plan has come in this week."""
        return (usual - low) / (high - low) if high > low else 1.0

    def between(low: float, high: float, share: float) -> float:
        return low + (high - low) * share

    new: dict[int, Milestone] = {}
    for week, one in goals.items():
        minutes = tuple(
            between(first[at], peak[at], share(week, one.minutes[at], usual_first.minutes[at], usual_peak.minutes[at]))
            for at in range(4)
        )
        new[week] = one.model_copy(
            update={
                "sessions": sessions,
                "minutes": minutes,
                "long_ride": between(
                    long_ride, peak_ride, share(week, one.long_ride, usual_first.long_ride, usual_peak.long_ride)
                ),
                "long_run": between(
                    long_run, peak_run, share(week, one.long_run, usual_first.long_run, usual_peak.long_run)
                ),
            }
        )
    if goal.kind == "distance":
        # The length grows first, over the weeks this distance needs at least. The limits can make it slower.
        new = {1: new[min(goals)], distance.least_weeks: new[max(goals)]}
    rules = _with(rules, "milestones", new)

    adding = rules.adding_sessions.values.week if level is None else level.adding
    top = dict(zip(("swim", "bike", "run", "strength"), most, strict=True))
    adding = {week: one for week, one in adding.items() if int(one[-1]) <= top[one.partition("_")[0]]}
    rules = _with(rules, "adding_sessions", rules.adding_sessions.values.model_copy(update={"week": adding}))
    if goal.distance == "full":
        swims = {
            week: name.replace("swim-long", "swim-long-full") for week, name in rules.workouts.values.swim_1.items()
        }
        rules = _with(rules, "workouts", rules.workouts.values.model_copy(update={"swim_1": swims}))
    longest = LongestSessions.model_validate(distance.longest.model_dump())
    return _with(rules, "longest_sessions", longest)


def _paced(rules: Rules, level: LevelStart) -> Rules:
    """The increases of LIMITS, or a share of them (P50)."""
    if level.increase_percent == 100:
        return rules
    limits, part = rules.limits.values, level.increase_percent / 100
    sport, run = limits.sport_increase, limits.run_session_increase
    slower = limits.model_copy(
        update={
            "sport_increase": sport.model_copy(
                update={"percent": sport.percent * part, "or_minutes_if_larger": sport.or_minutes_if_larger * part}
            ),
            "run_session_increase": run.model_copy(
                update={"percent": run.percent * part, "or_minutes_if_smaller": run.or_minutes_if_smaller * part}
            ),
        }
    )
    return _with(rules, "limits", slower)


def _repeated(rules: Rules, goal: Goal) -> Rules:
    """Weeks 1 to 35, then the last ones again and again, without a taper (P54)."""
    assert rules.without_date is not None
    first, last = rules.without_date.values.repeat_weeks
    length = last - first + 1
    weeks = range(1, goal.last_week + 1)

    def usual(week: int) -> int:
        return week if week <= last else first + (week - last - 1) % length

    def schedule[Value](values: dict[int, Value]) -> dict[int, Value]:
        return {week: values[usual(week)] for week in weeks if usual(week) in values}

    def those(values: tuple[int, ...]) -> tuple[int, ...]:
        return tuple(week for week in weeks if usual(week) in values)

    calendar, workouts, outdoors = rules.calendar.values, rules.workouts.values, rules.outdoors.values
    tests = calendar.test_weeks
    end = goal.last_week
    phases: Phases = calendar.phases.model_copy(
        update={"peak": (calendar.phases.peak[0], end), "taper": (end + 1, end + 1)}
    )
    rules = _with(
        rules,
        "calendar",
        calendar.model_copy(
            update={
                "phases": phases,
                "recovery_weeks": those(calendar.recovery_weeks),
                "test_weeks": tests.model_copy(
                    update={"bike": those(tests.bike), "swim": those(tests.swim), "run": those(tests.run)}
                ),
            }
        ),
    )
    rules = _with(
        rules,
        "workouts",
        workouts.model_copy(
            update={name: schedule(getattr(workouts, name)) for name in ("bike_hard", "run_hard", "long_ride")}
        ),
    )
    rules = _with(rules, "bricks", schedule(rules.bricks.values) if goal.kind == "distance" else {})
    rules = _with(
        rules,
        "outdoors",
        outdoors.model_copy(
            update={"outdoor_long_ride_weeks": those(outdoors.outdoor_long_ride_weeks), "open_water_weeks": ()}
        ),
    )
    rules = _with(
        rules,
        "taper",
        rules.taper.values.model_copy(update={"percent": {}, "strength_sessions": {}, "strength_whole_body": {}}),
    )
    special = rules.tests.values
    return _with(
        rules,
        "tests",
        special.model_copy(
            update={
                "run_limit_exempt_weeks": those(special.run_limit_exempt_weeks),
                "third_strength_session_until_week": end,
            }
        ),
    )


def is_weekend_shorter(available: Iterable[tuple[bool, float]]) -> bool:
    """[available]: whether it is a weekend, and the most minutes in a part of the day."""
    longest = {False: 0.0, True: 0.0}
    for weekend, minutes in available:
        longest[weekend] = max(longest[weekend], minutes)
    return longest[True] < longest[False]


def layout_of(rules: Rules, moves: bool) -> WeekLayout:
    """The week layout with its rest day (CAL-21). [moves]: the weekend has less time, and no race is near."""
    usual = rules.week_layout.values
    if not moves or rules.rest_days is None:
        return usual
    first = DAYS.index(rules.rest_days.values.weekend_is_shorter.monday_moves_to)
    return usual.model_copy(
        update={name: getattr(usual, DAYS[(at - first) % len(DAYS)]) for at, name in enumerate(DAYS)}
    )


def rest_days(layout: WeekLayout) -> list[int]:
    """The rest days, from 0 for Monday. In plans from before library version 1.21.0, a third strength workout may be on
    one of them."""
    allowed = {None, "upper_body_2", "upper_body_from_week_19"}
    return [at for at, name in enumerate(DAYS) if {(day := getattr(layout, name)).morning, day.evening} <= allowed]


def reach(rules: Rules) -> tuple[int, int]:
    """The longest ride and run of these milestones, in minutes."""
    goals = rules.milestones.values
    last = goals[max(goals)]
    return int(last.long_ride), int(last.long_run)
