"""Continues the plan after the A race, so that it always covers a year (CAL-28, P61). A pure module, like the planner.

What comes after the race is planned from what the plan has before it. On the Monday after the race a new season
replaces it, planned from the training that was really done.
"""

from dataclasses import dataclass, replace
from datetime import date, timedelta

from opeka.library import Library
from opeka.planner import ENDURANCE, SPORTS, After, Inputs, Plan, Planned, Week, coming_a_race, plan
from opeka.rules import Rules
from opeka.shape import DISTANCES, Goal, is_close, last_day, last_week_from, shape

WEEK = timedelta(weeks=1)


@dataclass(frozen=True)
class Part:
    """One season of the plan."""

    inputs: Inputs
    end: date
    """The day of the A race, or the last day."""


@dataclass(frozen=True)
class Year:
    plan: Plan
    parts: list[Part]
    """The seasons in order. The first is the current one."""


def plan_year(library: Library, inputs: Inputs) -> Year:
    made = plan(library, inputs)
    parts: list[Part] = []
    workouts, notes, now = list(made.workouts), list(made.notes), inputs
    while True:
        parts.append(Part(now, end_of(now)))
        if now.goal.kind != "race" or now.until is None or parts[-1].end >= now.until - timedelta(days=1):
            # Without a race day, the rounds of P54 are planned as a whole, so that one more week changes nothing before
            # it. A race further away keeps its whole season.
            last = parts[-1].end if now.until is None or now.goal.kind == "race" else now.until - timedelta(days=1)
            return Year(Plan([one for one in workouts if one.day <= last], notes), parts)
        now = _following(library.rules.rules, now, made.workouts, parts[-1].end)
        made = plan(library, now)
        workouts += made.workouts
        notes += made.notes


def end_of(inputs: Inputs) -> date:
    if inputs.goal.kind == "race":
        return coming_a_race(inputs.races, inputs.today).day
    return last_day(inputs.goal, inputs.started or inputs.today)


def _following(rules: Rules, before: Inputs, workouts: list[Planned], raced: date) -> Inputs:
    """The season after this race, assuming that everything planned before it is done."""
    assert rules.after_race is not None and before.until is not None
    goal = before.goal
    made = shape(rules, goal, raced, before.before)
    full_week = made.week_1 + (made.first_taper - 2) * WEEK
    after = before.trained or After(goal.distance, raced, full_week, _planned(workouts, full_week) or before.before)
    started = raced + timedelta(days=7 - raced.weekday())
    share = rules.after_race.values.start_percent / 100
    later = tuple(race for race in before.races if race.day > raced)
    following = min((race for race in later if race.priority == "a"), key=lambda race: race.day, default=None)
    common = replace(goal, carried=True, short_taper=False, moved_up=False)
    if following is not None:
        close = is_close(rules, raced, following.day)
        new = replace(common, distance=following.distance, short_taper=close, last_week=Goal().last_week)
    else:
        weeks = last_week_from(rules, started, before.until - (rules.year_ahead.values.weeks + 1) * WEEK)  # type: ignore[union-attr]
        distance = next((one for one in DISTANCES if one == before.wanted), goal.distance)
        new = replace(common, kind="distance", distance=distance, last_week=weeks)
        if before.wanted == "none" and rules.without_date is not None:
            new = replace(new, kind="none", distance=rules.without_date.values.no_race.distance)
    return replace(
        before,
        today=started,
        started=started,
        races=later,
        before=Week(
            after.week.sessions,
            {sport: one if sport == "strength" else one * share for sport, one in after.week.minutes.items()},
            {sport: one * share for sport, one in after.week.longest.items()},
        ),
        ftp_tested=None,
        adjustments=(),
        rises=(),
        health=None,
        aways=(),
        goal=new,
        after=replace(after, run_tested=True),
        opening=None,
        settling=None,
        trained=None,
    )


def _planned(workouts: list[Planned], monday: date) -> Week | None:
    """What the plan has in this week. Null if it is over, or has nothing."""
    minutes: dict[str, list[float]] = {sport: [] for sport in SPORTS}
    for one in workouts:
        if not monday <= one.day < monday + WEEK or one.sport == "race":
            continue
        if one.sport == "brick":
            run = sum(step["minutes"] for step in one.steps if step["sport"] == "run")
            minutes["run"].append(run)
            minutes["bike"].append(one.minutes - run)
        else:
            minutes[one.sport].append(one.minutes)
    if not any(minutes[sport] for sport in ENDURANCE):
        return None
    return Week(
        {sport: len(found) for sport, found in minutes.items()},
        {sport: float(sum(found)) for sport, found in minutes.items()},
        {sport: float(max(found, default=0)) for sport, found in minutes.items()},
    )
