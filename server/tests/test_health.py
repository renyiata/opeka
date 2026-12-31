"""Injury, illness and breaks."""

from dataclasses import replace
from datetime import date, timedelta
from typing import Any

import pytest
from test_planner import NORMAL, SCENARIOS, WEEK_1, library

from opeka.health import Away, Health, Illness, Injury, Span, Stop, healed, spans, stages
from opeka.library import Library
from opeka.planner import Adjustment, Inputs, Plan, Planned, plan

__all__ = ["library"]
WEEK = timedelta(weeks=1)
DAY = timedelta(days=1)
MARCH = date(2027, 3, 1)


def injury(*ratings: tuple[int, int], location: str | None = "knee", **more: Any) -> Injury:
    """Each rating with its day in March."""
    return Injury("your left knee", location, tuple((date(2027, 3, day), rating) for day, rating in ratings), **more)


# PAIN-4: a week at 2/10 or less heals an injury, and a missing answer doesn't
@pytest.mark.parametrize(
    ("ratings", "expected"),
    [
        ([(1, 5)], None),
        ([(1, 5), (3, 2), (9, 2)], None),
        ([(1, 5), (3, 2), (10, 1)], 10),
        ([(1, 5), (3, 2), (12, 2)], 12),
        ([(1, 5), (3, 2), (5, 3), (6, 2), (10, 2)], None),
        ([(1, 5), (3, 2), (5, 3), (6, 2), (13, 2)], 13),
        ([(1, 2), (8, 0)], 8),
    ],
)
def test_when_an_injury_is_over(library: Library, ratings: list[tuple[int, int]], expected: int | None) -> None:
    rule = library.rules.rules.injury
    assert rule is not None
    assert healed(injury(*ratings), rule.values) == (None if expected is None else date(2027, 3, expected))


def found(library: Library, *injuries: Injury, ill: Illness | None = None, stop: Stop | None = None) -> list[Span]:
    rule = library.rules.rules.injury
    health = Health(injuries, (ill,) if ill else (), (stop,) if stop else (), date(2027, 3, 22))
    assert rule is not None
    return spans(health, rule.values)


def ends(spans: list[Span], kind: str) -> dict[str, date]:
    return {one.sport: one.until for one in spans if one.kind == kind}


# PAIN-1, PAIN-4, TEST-2
def test_what_an_injury_holds(library: Library) -> None:
    ahead = date(2027, 3, 22)
    still = found(library, injury((1, 5)))
    assert (ends(still, "hard"), ends(still, "growth")) == ({"run": ahead}, {"run": ahead})
    assert ends(still, "test") == {"run": ahead + 4 * WEEK}
    over = found(library, injury((1, 5), (3, 2), (10, 2)))
    assert ends(over, "growth") == {"run": date(2027, 3, 10)}
    assert ends(over, "test") == {"run": date(2027, 3, 3) + 4 * WEEK}
    assert ends(over, "hard") == {"run": ahead}, "until I am cleared"
    cleared = found(library, injury((1, 5), (3, 2), (10, 2), cleared=date(2027, 3, 11)))
    assert ends(cleared, "hard") == {"run": date(2027, 3, 11)}
    # Being cleared counts only once it is healed.
    assert ends(found(library, injury((1, 5), cleared=MARCH)), "hard") == {"run": ahead}
    # A low rating restricts nothing, and a shoulder injury doesn't stop runs unless the user stopped for it.
    assert found(library, injury((1, 2))) == []
    assert ends(found(library, injury((1, 6), location="shoulder")), "hard") == {}
    stopped = injury((1, 6), location="shoulder", stopped=(("swim", MARCH),))
    assert ends(found(library, stopped), "hard") == {"swim": ahead}


# PAIN-1
def test_what_an_illness_holds(library: Library) -> None:
    ahead = date(2027, 3, 22)
    well = MARCH + 3 * DAY
    assert ends(found(library, ill=Illness(MARCH)), "hard") == {"all": ahead}
    assert ends(found(library, ill=Illness(MARCH, well)), "hard") == {"all": well}
    assert ends(found(library, ill=Illness(MARCH, well, fever=True)), "hard") == {"all": ahead}
    assert ends(found(library, ill=Illness(MARCH, well, fever=True, cleared=well + DAY)), "hard") == {"all": well + DAY}
    assert ends(found(library, stop=Stop("bike", MARCH, "your illness")), "hard") == {"bike": ahead}


# The table in "Returning from a break"
@pytest.mark.parametrize(
    ("days", "expected"),
    [
        (4, [(4, 100, True, 0)]),
        (6, [(3, 50, True, 0), (3, 75, False, 0)]),
        (7, [(4, 50, True, 1), (4, 75, False, 1)]),
        (14, [(7, 50, True, 3), (7, 75, False, 3)]),
        (21, [(11, 50, True, 5), (11, 75, False, 5)]),
        (28, [(14, 50, True, 7), (14, 75, False, 7)]),
        (30, [(10, 33, True, 7), (10, 50, True, 7), (10, 75, True, 7)]),
        (200, [(28, 33, True, 7), (28, 50, True, 7), (28, 75, True, 7)]),
    ],
)
def test_the_stages_after_a_break(library: Library, days: int, expected: list[tuple[int, float, bool, float]]) -> None:
    rule = library.rules.rules.breaks
    assert rule is not None
    made = stages(Away("run", MARCH - days * DAY, MARCH), rule.values)
    assert [((one.until - one.start).days, one.percent, one.easy, one.slower) for one in made] == expected
    assert made[0].start == MARCH
    assert all(one.until == two.start for one, two in zip(made, made[1:], strict=False))


# --- In the plan ---


def of(result: Plan, sport: str, first: date, end: date) -> list[Planned]:
    return [one for one in result.workouts if one.sport == sport and first <= one.day < end]


def away(sport: str, days: int, back: date) -> Inputs:
    return replace(NORMAL, aways=(Away(sport, back - days * DAY, back),))


BACK = WEEK_1 + timedelta(weeks=20)


# P42: the way back after 14 days
def test_a_break_makes_only_its_own_sport_shorter(library: Library) -> None:
    before, after = plan(library, NORMAL), plan(library, away("run", 14, BACK))
    for sport in ("swim", "bike", "strength"):
        assert [(one.day, one.minutes) for one in of(before, sport, BACK, BACK + WEEK)] == [
            (one.day, one.minutes) for one in of(after, sport, BACK, BACK + WEEK)
        ]
    first = of(after, "run", BACK, BACK + WEEK)
    usual = {one.day: one.minutes for one in of(before, "run", BACK, BACK + WEEK)}
    assert first
    assert not any(one.hard for one in first)
    # Rounded, and never shorter than the shortest run.
    assert all(one.minutes <= max(15, usual[one.day] / 2 + 1) for one in first)
    assert all(one.slower_percent == 3 and one.note for one in first)
    second = of(after, "run", BACK + WEEK, BACK + 2 * WEEK)
    assert sum(one.minutes for one in first) < sum(one.minutes for one in second)
    later = of(after, "run", BACK + 2 * WEEK, BACK + 3 * WEEK)
    assert all(one.slower_percent is None for one in later)


# ADJ-1, ADJ-2, "does not raise any weekly limit"
@pytest.mark.parametrize("name", SCENARIOS)
@pytest.mark.parametrize("days", [4, 10, 40])
def test_nothing_grows_faster_after_a_break(library: Library, name: str, days: int) -> None:
    inputs = SCENARIOS[name]
    back = max(inputs.today, WEEK_1) + timedelta(weeks=8, days=2)
    aways = tuple(Away(sport, back - days * DAY, back) for sport in ("swim", "bike", "run"))
    before, after = plan(library, inputs), plan(library, replace(inputs, aways=aways))
    for sport in ("swim", "bike", "run"):
        total = [sum(one.minutes for one in of(made, sport, back, back + 6 * WEEK)) for made in (before, after)]
        assert total[1] <= total[0] + 30
    longest = [max(one.minutes for one in made.workouts if one.workout == "run-long") for made in (before, after)]
    assert longest[1] <= longest[0]


# P42: lower targets, but the FTP stays
def test_bike_targets_are_lower_after_a_break(library: Library) -> None:
    def targets(made: Plan) -> list[tuple[date, float]]:
        return [
            (one.day, block["pct"])
            for one in of(made, "bike", BACK, BACK + 8 * WEEK)
            if one.workout == "bike-vo2-4x4"
            for step in one.steps
            for block in (step["steps"] if step["type"] == "repeat" else [step])
            if block["role"] == "work"
        ]

    before, after = plan(library, NORMAL), plan(library, away("bike", 21, BACK))
    assert targets(after)
    assert min(pct for _, pct in targets(after)) >= 106, "never below the zone"
    assert targets(after)[-1][1] < targets(before)[-1][1]
    easy = [one for one in of(after, "bike", BACK, BACK + WEEK) if one.workout == "bike-endurance"]
    assert all(step["pct"] < 60 for one in easy for step in one.steps if step["type"] == "steady")


# "Easy, then retest before hard work"
def test_after_a_long_break_a_test_comes_before_hard_rides(library: Library) -> None:
    made = plan(library, away("bike", 35, BACK))
    end = BACK + 36 * DAY
    test = next(one for one in made.workouts if one.workout == "bike-test-ramp" and one.day >= BACK)
    assert test.day >= end
    assert not [one for one in of(made, "bike", BACK, test.day) if one.hard]
    assert [one for one in of(made, "bike", test.day + DAY, test.day + 6 * WEEK) if one.hard]


# STR-9
def test_strength_has_fewer_sets_for_a_week(library: Library) -> None:
    for days, half, fewer in ((13, False, None), (14, False, 1), (29, True, None)):
        made = plan(library, away("strength", days, BACK))
        first = of(made, "strength", BACK, BACK + WEEK)
        assert first
        assert {(one.half_sets, one.fewer_sets) for one in first} == {(half, fewer)}
        assert not any(one.fewer_sets for one in of(made, "strength", BACK + WEEK, BACK + 2 * WEEK))


def test_an_injury_makes_hard_runs_easy_and_says_why(library: Library) -> None:
    day = BACK + WEEK + DAY
    health = Health((Injury("your left knee", "knee", ((BACK, 5),)),), (), (), BACK + 2 * WEEK)
    before, after = plan(library, NORMAL), plan(library, replace(NORMAL, health=health))
    old = next(one for one in of(before, "run", day, day + DAY))
    new = next(one for one in of(after, "run", day, day + DAY))
    assert (old.hard, new.hard) == (True, False)
    assert new.note is not None
    assert new.note.endswith("because of your left knee.")
    assert [one.hard for one in of(before, "bike", BACK, BACK + WEEK)] == [
        one.hard for one in of(after, "bike", BACK, BACK + WEEK)
    ]
    assert [one for one in before.workouts if one.day < BACK - WEEK] == [
        one for one in after.workouts if one.day < BACK - WEEK
    ]


# P35: never more than 15% from the milestones, and within the weekly limits
def test_time_moves_between_sports(library: Library) -> None:
    def weekly(made: Plan, sport: str) -> int:
        return sum(one.minutes for one in of(made, sport, BACK + 4 * WEEK, BACK + 5 * WEEK))

    before = plan(library, NORMAL)
    one = Adjustment(BACK, "swim", "time", "value", (("bike", -8.0), ("swim", 8.0)))
    after = plan(library, replace(NORMAL, adjustments=(one,)))
    assert weekly(after, "swim") > weekly(before, "swim")
    assert weekly(after, "bike") < weekly(before, "bike")
    assert weekly(after, "run") == weekly(before, "run")
    much = replace(one, detail=(("bike", -500.0), ("swim", 500.0)))
    most = plan(library, replace(NORMAL, adjustments=(much,)))
    assert weekly(most, "bike") >= 0.8 * weekly(before, "bike")


# P42
def test_a_restart_goes_on_from_what_i_did(library: Library) -> None:
    detail = (("bike", 60.0), ("long_ride", 40.0), ("long_run", 25.0), ("run", 40.0), ("swim", 30.0))
    one = Adjustment(BACK, "all", "restart", "restart", detail)
    made = plan(library, replace(NORMAL, adjustments=(one,)))
    for sport, most in (("run", 60), ("swim", 45)):
        assert sum(each.minutes for each in of(made, sport, BACK, BACK + WEEK)) <= most
