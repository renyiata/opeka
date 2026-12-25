"""Strength progression. All values are invented."""

from collections.abc import Sequence
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest

from opeka.library import read_library
from opeka.records import ExerciseDone, SetDone
from opeka.rules import StrengthSteps
from opeka.strength import Decision, Result, Target, WeekDone, decide

MONDAY = date(2027, 1, 4)
LIFT = Target("lift", "weight", sets=3, reps=8, weight=100, weight_unit="lb")
FULL, NEAR, FAIL = [8, 8, 8], [8, 8, 5], [8, 8, 4]


@pytest.fixture(scope="module")
def rule() -> StrengthSteps:
    found = read_library(Path(__file__).parents[2] / "library").rules.rules.strength
    assert found is not None
    return found.values


def done(reps: Sequence[int | None], target: Target = LIFT, weight: float | None = None, **more: Any) -> ExerciseDone:
    """Null is a set without a tick."""
    timed = target.kind == "timed"
    used = target.weight if weight is None else weight
    sets = [
        SetDone(reps=None if timed else one, hold_s=one if timed else None, weight=used, done=one is not None)
        for one in reps
    ]
    values: dict[str, Any] = {
        "exercise_id": target.id,
        "name": "Invented",
        "kind": target.kind,
        "per_side": False,
        "target_sets": target.sets,
        "target_reps": target.reps,
        "target_hold_s": target.hold_s,
        "target_weight": target.weight,
        "weight_unit": target.weight_unit,
        "sets": sets,
    }
    return ExerciseDone.model_construct(**(values | more))


def after(rule: StrengthSteps, *weeks: Any, target: Target = LIFT, easy: tuple[int, ...] = (), **more: Any) -> Decision:
    """Each week is null (missed), the reps of one workout, or a list of exercises, one for each workout."""
    found = []
    for number, week in enumerate(weeks):
        monday = MONDAY + timedelta(weeks=number)
        if week is None:
            entries = []
        elif isinstance(week[0], ExerciseDone):
            entries = week
        else:
            entries = [done(week, target)]
        days = tuple((monday + timedelta(days=index), (one,)) for index, one in enumerate(entries))
        found.append(WeekDone(monday, number not in easy, days))
    return decide(target, found, rule, **more)


def weight(decision: Decision) -> float | None:
    return None if decision.new is None else decision.new.weight


# STR-3, STR-4, STR-5
def test_a_week_moves_the_weight_only_as_the_rules_say(rule: StrengthSteps) -> None:
    assert weight(after(rule, FULL)) == 105
    assert weight(after(rule, None)) is None
    assert weight(after(rule, FULL, None)) is None  # an old success counts once
    assert [weight(after(rule, *[NEAR] * count)) for count in (1, 2, 5)] == [None] * 3
    assert [weight(after(rule, *[FAIL] * count)) for count in (1, 2, 3, 4)] == [None, 95, None, 95]


# STR-4: 4 reps short is a failure, 3 is not
def test_a_near_miss_ends_the_count(rule: StrengthSteps) -> None:
    assert after(rule, NEAR).result is Result.NEAR_MISS
    assert after(rule, FAIL).result is Result.FAILED
    assert weight(after(rule, FAIL, NEAR, FAIL)) is None
    assert weight(after(rule, FAIL, FULL, FAIL)) is None


# STR-4, STR-8
def test_missed_and_recovery_weeks_are_ignored_between_failures(rule: StrengthSteps) -> None:
    assert weight(after(rule, FAIL, None, FAIL)) == 95
    assert weight(after(rule, FAIL, FULL, FAIL, easy=(1,))) == 95
    # The week before a recovery week is judged after it.
    assert weight(after(rule, FULL, FAIL, easy=(1,))) == 105
    assert weight(after(rule, FAIL, FAIL, FULL, easy=(2,))) == 95


# STR-4, STR-9
def test_a_long_break_starts_the_count_again(rule: StrengthSteps) -> None:
    back = [MONDAY + timedelta(weeks=3)]
    assert weight(after(rule, FAIL, None, None, FAIL, returned=back)) is None
    assert weight(after(rule, FAIL, None, None, FAIL, FAIL, returned=back)) == 95


# STR-15
def test_a_set_without_a_tick_was_not_attempted(rule: StrengthSteps) -> None:
    assert after(rule, [8, 8, None]).result is Result.FAILED
    assert after(rule, [None, None, None]).result is Result.SKIPPED


# STR-6
def test_skipping_and_swapping(rule: StrengthSteps) -> None:
    skipped = [done([], skipped=True)]
    swapped = [done(FULL, exercise_id="other", instead_of="lift")]
    assert weight(after(rule, skipped)) is None
    assert weight(after(rule, skipped, skipped)) == 95
    assert after(rule, swapped, swapped).result is None


# STR-7
def test_every_workout_of_the_week_must_succeed(rule: StrengthSteps) -> None:
    assert weight(after(rule, [done(FULL), done(FULL)])) == 105
    assert weight(after(rule, [done(FULL), done(NEAR)])) is None
    assert after(rule, [done(FAIL), done(FULL)]).result is Result.FAILED


# STR-3: only at the prescribed weight
def test_less_than_planned_never_raises_the_weight(rule: StrengthSteps) -> None:
    assert weight(after(rule, [done(FULL, weight=90)])) is None
    assert weight(after(rule, [done([8, 8], target_sets=2)])) is None
    assert weight(after(rule, [done([8, 8, 8, 3], weight=110)])) == 105


# STR-3, STR-10
@pytest.mark.parametrize(
    ("reps", "step", "up", "down"),
    [
        (10, None, 11, 9),
        (45, None, 47, 43),
        (50, None, None, 48),
        (49, None, 50, 47),
        (10, 3, 13, 7),
        (10, 0, None, None),
    ],
)
def test_bodyweight_steps(rule: StrengthSteps, reps: int, step: float | None, up: int | None, down: int | None) -> None:
    target = Target("b", "bodyweight", sets=1, reps=reps, step=step)
    raised, lowered = after(rule, [reps], target=target).new, after(rule, [1], [1], target=target).new
    assert (raised and raised.reps, lowered and lowered.reps) == (up, down)


# STR-3, STR-10
def test_timed_and_own_steps(rule: StrengthSteps) -> None:
    hold = Target("h", "timed", sets=2, hold_s=30)
    raised = after(rule, [30, 30], target=hold).new
    assert raised and raised.hold_s == 35
    # STR-4: 5 seconds short is a near miss, 6 is a failure
    assert after(rule, [30, 25], target=hold).result is Result.NEAR_MISS
    assert after(rule, [30, 24], target=hold).result is Result.FAILED
    own = Target("o", "weight", sets=1, reps=5, weight=50, weight_unit="lb", step=2.5)
    assert weight(after(rule, [5], target=own)) == 52.5
    assert weight(after(rule, [1], [1], target=own)) == 47.5
    light = Target("l", "weight", sets=1, reps=5, weight=2.5, weight_unit="lb")
    assert after(rule, [0], [0], target=light).new is None


# STR-16
def test_an_exercise_that_is_often_skipped_is_flagged(rule: StrengthSteps) -> None:
    skipped = [done([], skipped=True)]
    assert after(rule, skipped, FULL, skipped).skipped_often
    assert not after(rule, skipped, FULL, FULL, skipped).skipped_often
    assert not after(rule, None, None, skipped).skipped_often
    assert after(rule, skipped, FULL, skipped, FULL, easy=(1,)).skipped_often
