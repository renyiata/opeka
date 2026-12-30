"""One of each sport a week, a year ahead, and levels that go up (CAL-27 to CAL-30). All values are invented."""

import itertools
from dataclasses import replace
from datetime import date, timedelta

import pytest
from test_app_copy import SHORT, room, years
from test_planner import library, week
from test_shape import OPEN, RACES, inputs_of, name

from opeka.levels import WeekKept, fits, good_months, is_time_short, time_note, weekly
from opeka.library import Library
from opeka.planner import SPORTS, Inputs, Part, Planned, plan
from opeka.shape import Goal, last_week_from, until
from opeka.year import plan_year

__all__ = ["library"]

WEEK = timedelta(weeks=1)


def sports(found: list[Planned]) -> set[str]:
    return {sport for one in found for sport in (("bike", "run") if one.sport == "brick" else (one.sport,))}


def weeks_of(workouts: list[Planned]) -> dict[date, list[Planned]]:
    found: dict[date, list[Planned]] = {}
    for one in workouts:
        found.setdefault(one.day - timedelta(days=one.day.weekday()), []).append(one)
    return found


ROOMY = {f"{name(goal)}": inputs_of(goal) for goal in RACES + OPEN}


# CAL-27
@pytest.mark.parametrize("title", [*ROOMY, *(one for one in SHORT if "15 min" not in one and "weekends" not in one)])
def test_every_week_has_each_sport(title: str, library: Library) -> None:
    inputs = (ROOMY | SHORT)[title]
    for monday, found in weeks_of(plan(library, inputs).workouts).items():
        if any(one.sport == "race" for one in found):
            continue
        assert sports(found) == set(SPORTS), monday


# CAL-27: with too few places, no sport waits for ever
@pytest.mark.parametrize("title", [one for one in SHORT if "weekends" in one])
def test_the_sports_take_turns(title: str, library: Library) -> None:
    weeks = weeks_of(plan(library, SHORT[title]).workouts)
    assert all(
        sports(a) | sports(b) | sports(c) >= set(SPORTS)
        for a, b, c in zip(*(list(weeks.values())[at:-3] for at in range(3)), strict=False)
    )


# CAL-3, CAL-21, CAL-27: my time and the rest days are the last word
@pytest.mark.parametrize("title", SHORT)
def test_the_plan_never_takes_more_than_my_time(title: str, library: Library) -> None:
    inputs = SHORT[title]
    used: dict[tuple[date, Part], int] = {}
    days: dict[date, set[date]] = {}
    for one in plan(library, inputs).workouts:
        if one.sport != "race":
            used[one.day, one.part] = used.get((one.day, one.part), 0) + one.minutes
            days.setdefault(one.day - timedelta(days=one.day.weekday()), set()).add(one.day)
    for (day, part), minutes in used.items():
        assert minutes <= inputs.available[day.weekday() >= 5, part], day
    assert all(len(found) <= (5 if "beginner" in title else 6) for found in days.values())


# CAL-28
@pytest.mark.parametrize("title", years())
def test_there_is_always_a_year_ahead(title: str, library: Library) -> None:
    inputs = years()[title]
    made = plan_year(library, inputs)
    weeks = weeks_of(made.plan.workouts)
    assert inputs.until is not None
    first = min(weeks)
    wanted = {first + at * WEEK for at in range((inputs.until - first).days // 7)}
    # Only a week right after a race can be empty.
    missing = wanted - weeks.keys()
    assert all(any(part.end < monday <= part.end + WEEK for part in made.parts) for monday in missing), missing
    assert all(a.end < b.inputs.started for a, b in itertools.pairwise(made.parts))  # type: ignore[operator]
    if "nothing" not in title:
        after = [one for one in made.plan.workouts if made.parts[0].end < one.day <= made.parts[0].end + WEEK]
        assert not any(one.hard or one.test for one in after)


# CAL-28: a week more at the end changes nothing before it
def test_a_finished_week_adds_one_at_the_end(library: Library) -> None:
    rules, monday = library.rules.rules, date(2027, 2, 8)
    ends = [last_week_from(rules, monday, monday + n * WEEK) for n in range(3)]
    assert ends == [59, 59, 59], "whole rounds"
    assert until(rules, date(2027, 1, 6)) == date(2028, 1, 10), "the first week of January 2028 is the last one"
    for goal in (Goal("distance", "olympic"), Goal("none", "half", "beginner")):
        inputs = replace(inputs_of(goal), today=monday, started=monday)
        plans = [
            plan_year(
                library, replace(inputs, until=monday + n * WEEK, goal=replace(goal, last_week=end))
            ).plan.workouts
            for n, end in ((53, 59), (54, 59), (60, 71))
        ]
        for shorter, longer in itertools.pairwise(plans):
            last = max(one.day for one in shorter)
            assert last < max(one.day for one in longer)
            assert shorter == [one for one in longer if one.day <= last]
    race = inputs_of(Goal(distance="olympic"))
    assert race.started is not None
    short, long = (plan_year(library, replace(race, until=race.started + n * WEEK)).plan.workouts for n in (53, 54))
    assert short == long[: len(short)] and len(long) > len(short)


def months(*missed: int | None) -> list[WeekKept]:
    """Whole months from January 2026, each with this many missed weeks at its start. Null is a month without any."""
    found, monday = [], date(2025, 12, 29)
    for at, count in enumerate(missed):
        here = 0
        while (thursday := monday + timedelta(days=3)).month == at % 12 + 1 and thursday.year == 2026 + at // 12:
            is_missed = count is None or here < count
            found.append(WeekKept(monday, 6, 2 if is_missed else 3))
            here += 1
            monday += WEEK
    return found


# CAL-30, P63
@pytest.mark.parametrize(
    ("missed", "good"),
    [
        ((0,) * 5, 5),
        ((0,) * 6, 6),
        ((0,) * 8, 6),
        ((1, 2, 0, 2, 1, 0), 6),
        ((0, 0, 3, 0), 2),
        ((3, 0), 1),
        ((0, 0, 0, None, 0), 1),
    ],
)
def test_months_count_for_the_next_level(missed: tuple[int | None, ...], good: int, library: Library) -> None:
    weeks = months(*missed)
    assert good_months(library.rules.rules, "beginner", weeks, date(2025, 12, 29), weeks[-1].monday + WEEK) == good


# CAL-30: a year for the last step, none after it, and ill weeks count for nothing
def test_weeks_away_and_the_other_levels(library: Library) -> None:
    rules, weeks, first = library.rules.rules, months(*(0,) * 14), date(2025, 12, 29)
    end = weeks[-1].monday + WEEK
    assert good_months(rules, "intermediate", weeks, first, end) == 12
    assert good_months(rules, "advanced", weeks, first, end) == 0
    ill = [replace(one, away=True, done=0) if one.monday.month == 3 else one for one in months(*(0,) * 5)]
    assert good_months(rules, "beginner", ill, first, ill[-1].monday + WEEK) == 4
    # A month that isn't over, or that I began in the middle of.
    assert good_months(rules, "beginner", months(0, 0), first, date(2026, 2, 20)) == 1
    assert good_months(rules, "beginner", months(0, 0), date(2026, 1, 14), date(2026, 3, 2)) == 1


# CAL-29, CAL-30
def test_my_time_decides_what_fits(library: Library) -> None:
    rules = library.rules.rules
    little, some, much = room(15, 0, 15, 0), room(45, 30, 60, 0), room(90, 60, 300, 90)
    assert [fits(rules, "intermediate", one) for one in (little, some, much)] == [False, True, True]
    assert [fits(rules, "advanced", one) for one in (little, some, much)] == [False, False, True]
    assert weekly(room(30, 0, 15, 0)) == (4 * 30 + 1 * 15 + 30, 6, 30)
    full, sprint = Goal(distance="full"), Goal(distance="sprint")
    assert [is_time_short(rules, full, one) for one in (some, much)] == [True, False]
    assert not is_time_short(rules, sprint, much)
    assert "beginner level" in (time_note(rules, Goal(level="beginner"), little) or "")
    assert "a 140.6" in (time_note(rules, replace(full, level="advanced"), some) or "")
    assert time_note(rules, Goal(distance="sprint", level="advanced"), much) is None


# CAL-30: at most one more workout in two weeks
def test_a_new_level_adds_workouts_slowly(library: Library) -> None:
    goal = Goal(distance="olympic", carried=True, moved_up=True)
    before = week((1, 2, 2, 1), (30, 80, 45, 30), 50, 25)
    inputs: Inputs = replace(inputs_of(goal, 20), before=before)
    counts = [len(found) for found in weeks_of(plan(library, inputs).workouts).values()][:14]
    best = 6
    for at, count in enumerate(counts):
        assert count <= 7 + at // 2, (at, counts)
        best = max(best, count)
    assert best > 6
