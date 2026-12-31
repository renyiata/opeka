"""What each strength exercise should do next week (STR-3 to STR-7, STR-10, STR-16). A pure module that only proposes.

Increases apply automatically, and decreases need an answer in the weekly review (STR-14). The values come from P36
in library/rules.yaml.
"""

from collections.abc import Collection, Iterable, Sequence
from dataclasses import dataclass, replace
from datetime import date, timedelta
from enum import IntEnum
from math import floor

from opeka.records import ExerciseDone, SetDone
from opeka.rules import StrengthSteps


@dataclass(frozen=True)
class Target:
    """An exercise as it is now. Only the amount of its kind is set."""

    id: str
    kind: str
    sets: int
    reps: int | None = None
    hold_s: int | None = None
    weight: float | None = None
    weight_unit: str | None = None
    step: float | None = None
    """Null is the usual step of its kind, and 0 means never (STR-10)."""

    @property
    def amount(self) -> float | None:
        """The value that a step changes: weight, reps or seconds."""
        return {"weight": self.weight, "timed": self.hold_s}.get(self.kind, self.reps)


@dataclass(frozen=True)
class WeekDone:
    monday: date
    normal: bool
    """False for a recovery, race or taper week, which is not judged (STR-8)."""
    workouts: tuple[tuple[date, tuple[ExerciseDone, ...]], ...]
    half_sets: bool = False
    """The one workout of this week had the whole body with half the sets, and still counts in full (STR-21)."""
    fewer_sets: int = 0
    """How many sets were left out in addition, because the time was short (P60)."""


class Result(IntEnum):
    """The result of an exercise in one week. The lowest one of its workouts counts (STR-7)."""

    SKIPPED = 0
    FAILED = 1
    NEAR_MISS = 2
    DONE = 3

    @property
    def is_failed(self) -> bool:
        return self <= Result.FAILED


@dataclass(frozen=True)
class Decision:
    result: Result | None
    """Null if the exercise wasn't done that week, which changes nothing (STR-5)."""
    new: Target | None = None
    """Null if it stays as it is."""
    failed_weeks: int = 0
    skipped_often: bool = False


def decide(target: Target, weeks: Iterable[WeekDone], rule: StrengthSteps, returned: Collection[date] = ()) -> Decision:
    """[weeks] are all weeks up to the one that just ended, oldest first, also those without a workout.

    The last normal week is judged. Call this only when the coming week is normal too: a recovery week keeps the
    weights (STR-8), and the week before it is judged after it, once.

    [returned] has the first day after each break of 14 days or more, which starts the count of failed weeks again.
    """
    normal = [week for week in weeks if week.normal]
    results = [_week(target, week, rule) for week in normal]
    often = rule.skipped_often
    skipped_often = results[-often.of_last :].count(Result.SKIPPED) >= often.weeks
    last = results[-1] if results else None
    if last is None:
        return Decision(None, skipped_often=skipped_often)
    if last is Result.DONE:
        return Decision(last, _changed(target, 1, rule), skipped_often=skipped_often)
    failed = _failed_in_a_row(normal, results, returned)
    # The count starts again after each decrease, so only every second failed week takes a step off.
    down = last.is_failed and failed % rule.failed_weeks == 0
    return Decision(last, _changed(target, -1, rule) if down else None, failed, skipped_often)


def _failed_in_a_row(weeks: Sequence[WeekDone], results: Sequence[Result | None], returned: Collection[date]) -> int:
    count = 0
    for week, result in zip(reversed(weeks), reversed(results), strict=True):
        if result is not None:
            if not result.is_failed:
                break
            count += 1
        if any(week.monday <= day < week.monday + timedelta(weeks=1) for day in returned):
            break
    return count


def _week(target: Target, week: WeekDone, rule: StrengthSteps) -> Result | None:
    # A swapped exercise has the ID of its substitute, so it is not here and changes nothing (STR-6).
    sized = replace(target, sets=max(1, (target.sets + 1) // 2 - week.fewer_sets)) if week.half_sets else target
    found = [_workout(sized, one, rule) for _, done in week.workouts for one in done if one.exercise_id == target.id]
    return min(found, default=None)


def _workout(target: Target, done: ExerciseDone, rule: StrengthSteps) -> Result:
    if done.skipped or not any(one.done for one in done.sets):
        return Result.SKIPPED
    ticked = [one for one in done.sets if one.done]
    if len(ticked) < done.target_sets:
        return Result.FAILED
    # Extra sets can't make it worse, so the best ones count.
    short = sorted(_short(done, one) for one in ticked)[: done.target_sets]
    worst = max(short, default=0)
    if worst > (rule.near_miss_hold_s if done.kind == "timed" else rule.near_miss_reps):
        return Result.FAILED
    # Less weight or a smaller target than the exercise has now doesn't count as reaching it.
    as_planned = done.target_sets >= target.sets and _amount_reached(target, done, ticked)
    return Result.DONE if worst == 0 and as_planned else Result.NEAR_MISS


def _short(done: ExerciseDone, one: SetDone) -> int:
    """Reps or seconds below the target. A blank counts as none done."""
    if done.kind == "timed":
        return max(0, (done.target_hold_s or 0) - (one.hold_s or 0))
    return max(0, (done.target_reps or 0) - (one.reps or 0))


def _amount_reached(target: Target, done: ExerciseDone, ticked: list[SetDone]) -> bool:
    if done.kind != target.kind or (target.kind == "weight" and done.weight_unit != target.weight_unit):
        return False
    if target.kind == "timed":
        return (done.target_hold_s or 0) >= (target.hold_s or 0)
    if (done.target_reps or 0) < (target.reps or 0):
        return False
    if target.kind == "bodyweight":
        return True
    heavy = [one for one in ticked if (one.weight or 0) >= (target.weight or 0)]
    return len(heavy) >= target.sets


def usual_step(rule: StrengthSteps, unit: str | None, weight: float) -> float | None:
    """The usual step for this weight (STR-3). Null if there is none for this unit."""
    if unit == "lb":
        return rule.step.weight_lb
    if unit == "kg" and rule.step.light_below_kg is not None and weight < rule.step.light_below_kg:
        return rule.step.light_weight_kg
    return rule.step.weight_kg if unit == "kg" else None


def _changed(target: Target, way: int, rule: StrengthSteps) -> Target | None:
    """One step up or down. Null if it never changes, is at its limit, or its usual step isn't known."""
    now = target.amount
    if now is None or target.step == 0:
        return None
    step = target.step
    if step is None:
        if target.kind == "bodyweight":
            step = max(1, floor(now * rule.step.reps_percent / 100))
        elif target.kind == "timed":
            step = rule.step.hold_s
        else:
            step = usual_step(rule, target.weight_unit, now)
            if step is None:
                return None
    new = now + way * step
    if target.kind == "weight":
        return replace(target, weight=new) if new >= 0 else None
    if new < 1:
        return None
    if target.kind == "timed":
        return replace(target, hold_s=round(new))
    # A higher number of reps that the user entered stays.
    new = min(new, max(now, rule.max_reps))
    return replace(target, reps=round(new)) if new != now else None
