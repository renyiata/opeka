"""The parts of the weekly review beside the weekly adjustment: notable workouts, stalls, the weight phase and the race
targets (REV-8, PROG-4 to PROG-6, WT-5, WT-8, GOAL-1, GOAL-6). The values are P43 to P46. No workout changes here."""

import json
from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass
from datetime import date, timedelta
from itertools import islice
from typing import Any

from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import estimate, fitness
from opeka.absence import FEW_DAYS
from opeka.estimate import Sport
from opeka.health import spans
from opeka.logged import (
    WEEK,
    Rated,
    as_object,
    average,
    average_power,
    back,
    logged,
    pace,
    seconds,
    strength_weeks,
    weights,
)
from opeka.planner import Inputs, SeasonWeeks
from opeka.rules import Rules, Stall
from opeka.season import time_text
from opeka.strength import WeekDone
from opeka.tables import (
    CompletedWorkout,
    CustomWorkout,
    InjuryIllness,
    PlanChange,
    PlannedWorkout,
    Race,
    UserStat,
    WeeklyAdjustment,
    WeeklyReview,
    WeightPhase,
)
from opeka.units import Units, clock, units

UNUSUAL = 4
FAR_TOO_HARD = 8
"""The same value as in Effort.kt (RPE-5)."""
PHASE = "weight_phase"
WAIST = "waist_m"
NAMES = {
    "swim": "Swim",
    "run": "Run",
    "indoor_bike": "Indoor ride",
    "outdoor_bike": "Outdoor ride",
    "strength": "Strength",
}
REASONS = {"too_hard": "too hard", "pain": "injury"}
RESULTS: dict[str, Callable[[float, Units], str]] = {
    fitness.FTP: lambda value, _: f"FTP {value:g} W",
    "threshold_run_pace_s_per_mi": lambda value, shown: (
        f"threshold pace {clock(shown.run_pace(value))}{shown.per_long}"
    ),
    "threshold_swim_pace_s_per_100yd": lambda value, shown: (
        f"threshold pace {clock(shown.swim_pace(value))}{shown.per_short}"
    ),
}
SERIES: dict[Sport, tuple[str, ...]] = {
    "swim": ("threshold_swim_pace_s_per_100yd", "pool_pace_s_per_100yd"),
    "bike": (fitness.FTP,),
    "run": ("threshold_run_pace_s_per_mi", fitness.EASY_PACE),
}
"""The value that the race estimate of each sport uses: the first one that is known (P28)."""
CALLED = {
    fitness.FTP: "FTP",
    "threshold_run_pace_s_per_mi": "threshold pace",
    fitness.EASY_PACE: "easy run pace",
    "threshold_swim_pace_s_per_100yd": "threshold pace",
    "pool_pace_s_per_100yd": "pool pace",
}


def day_text(day: date) -> str:
    return f"{day:%B} {day.day}"


class Note(BaseModel):
    """One line of a list, for example a notable workout."""

    day: str
    name: str
    text: str


class WeightTrend(BaseModel):
    trend: str
    aim: str
    text: str


@dataclass(frozen=True)
class NewPhase:
    kind: str
    end: date
    before: str
    after: str
    reason: str


@dataclass(frozen=True)
class NewTarget:
    sport: Sport
    old_s: float
    new_s: float
    reason: str


# --- Strength score (STR-18), as in StrengthScore.kt ---


def strength_scores(weeks: Iterable[WeekDone]) -> list[tuple[date, float]]:
    """The score after each week that counts, by its Monday."""
    seen: set[str] = set()
    last: dict[str, tuple[float, float]] = {}
    score = 100.0
    result = []
    for week in weeks:
        if not week.normal:
            continue
        lifted: dict[str, list[tuple[float, int]]] = {}
        for _, exercises in week.workouts:
            for one in exercises:
                if one.kind != "weight" or one.per_side or one.weight_unit is None:
                    continue
                factor = 0.45359237 if one.weight_unit == "lb" else 1
                sets = [
                    (done.weight * factor, done.reps) for done in one.sets if done.done and done.weight and done.reps
                ]
                if sets:
                    lifted.setdefault(one.exercise_id, []).extend(sets)
        changes = []
        for key, sets in lifted.items():
            # The first week is ignored, the second is the baseline, and the third is the first to count.
            if key not in seen:
                seen.add(key)
                continue
            now = max(weight * (1 + reps / 30) for weight, reps in sets), sum(weight * reps for weight, reps in sets)
            before = last.get(key)
            last[key] = now
            if before is not None:
                changes.append(0.75 * (now[0] / before[0] - 1) + 0.25 * (now[1] / before[1] - 1))
        if changes:
            score *= 1 + sum(changes) / len(changes)
        if last:
            result.append((week.monday, score))
    return result


def score_before(scores: Sequence[tuple[date, float]], day: date) -> float | None:
    """The score after the last week that was over by [day]."""
    return next((score for monday, score in reversed(scores) if monday + WEEK <= day), None)


def improvement[T](
    later: Sequence[T], earlier: Sequence[T], alike: Callable[[T, T], bool], value: Callable[[T], float], least: int
) -> float | None:
    """The improvement in %, each later value against the similar earlier ones. A higher [value] is better. Null if
    there are too few."""
    changes = []
    used: set[int] = set()
    for one in later:
        same = [number for number, other in enumerate(earlier) if alike(one, other)]
        if same:
            used.update(same)
            changes.append(100 * (value(one) / (sum(value(earlier[number]) for number in same) / len(same)) - 1))
    return sum(changes) / len(changes) if len(changes) >= least and len(used) >= least else None


def efforts(session: Session, sessions: Iterable[Rated], kind: str) -> list[fitness.Effort]:
    """Easy workouts with a heart rate: runs with their pace, or indoor rides with their average power (P38)."""
    found = []
    for one in sessions:
        if one.zone == "easy" and not one.brick and one.row.avg_hr and one.row.sport == kind and seconds(one.row) > 0:
            amount = pace(one.row) if kind == "run" else average_power(session, one.row.id)
            if amount:
                found.append(fitness.Effort(one.day, amount, one.row.avg_hr, seconds(one.row)))
    return found


class Progress:
    """What a review needs to know about the logs, for the review of one Monday."""

    def __init__(
        self,
        session: Session,
        rules: Rules,
        inputs: Inputs,
        monday: date,
        weeks: SeasonWeeks,
        saved: list[PlannedWorkout],
        planned: dict[str, PlannedWorkout],
    ) -> None:
        self.session = session
        self.rules = rules
        self.inputs = inputs
        self.monday = monday
        self.started = inputs.started or monday
        self.weeks = weeks
        self.saved = saved
        self.planned = planned
        self.changes = {row.id: row for row in session.scalars(select(PlanChange).where(PlanChange.deleted.is_(False)))}

    # --- What was planned ---

    def due(self, first: date, end: date) -> list[tuple[PlannedWorkout, date]]:
        """Planned workouts of these days, on the day they were moved to and without removed ones."""
        ids: dict[int, list[str]] = {}
        for key, row in self.planned.items():
            ids.setdefault(id(row), []).append(key)
        found = []
        for row in self.saved:
            mine = [self.changes[key] for key in ids.get(id(row), []) if key in self.changes]
            if row.sport == "race" or any(one.removed for one in mine):
                continue
            day = date.fromisoformat(next((one.local_date for one in mine if one.local_date), row.local_date))
            if first <= day < end:
                found.append((row, day))
        return found

    def done_percent(self, first: date, end: date) -> float | None:
        """The completed time in % of the planned time. Null if nothing was planned."""
        planned = sum(row.minutes for row, _ in self.due(first, end))
        done = sum(seconds(row) for row in logged(self.session, first, end)) / 60
        return 100 * done / planned if planned else None

    # --- Notable workouts (REV-8, P43) ---

    def notable(self, history: list[Rated]) -> list[Note]:
        if self.rules.notable is None:
            return []
        rule = self.rules.notable.values
        week = self.monday - WEEK
        judged = {one.row.id: one for one in history}
        logs = logged(self.session, week, self.monday)
        found = []
        for row in logs:
            texts = [*self.unusual_rpe(judged.get(row.id), row), *self.cut_short(row)]
            texts += self.high_heart_rate(judged.get(row.id), history, rule.easy_hr_percent_above_similar)
            texts += self.test_result(row)
            if texts:
                found.append(Note(day=row.local_date or "", name=name_of(row), text=" ".join(texts)))
        found += self.races(week)
        found += self.missed(week, "long" in rule.missed, "test" in rule.missed)
        return sorted(found, key=lambda one: one.day)

    def unusual_rpe(self, one: Rated | None, row: CompletedWorkout) -> list[str]:
        """Workouts that felt far from expected, with the reason (RPE-5, RPE-6)."""
        if one is None or one.expected is None or one.rated is None:
            return []
        apart = one.rated - one.expected
        # A swim has no zone, only its planned RPE.
        too_hard = one.zone == "easy" and one.sport != "swim" and one.rated >= FAR_TOO_HARD
        if abs(apart) <= UNUSUAL and not too_hard:
            return []
        text = f"RPE {one.rated}, where {round(one.expected, 1):g} was expected."
        if row.rpe_reason is not None:
            text += f" Your reason: {REASONS.get(row.rpe_reason, row.rpe_reason)}."
        elif row.rpe_confirmed:
            text += " You confirmed it."
        return [text]

    def cut_short(self, row: CompletedWorkout) -> list[str]:
        if row.status != "partial" or row.end_reason is None:
            return []
        reason = REASONS.get(row.end_reason, row.end_reason)
        return [f"Cut short after {time_text(seconds(row))}. Your reason: {reason}."]

    def high_heart_rate(self, one: Rated | None, history: list[Rated], percent: float) -> list[str]:
        if one is None or self.rules.similar_hr is None or one.row.sport not in ("run", "indoor_bike"):
            return []
        rule = self.rules.similar_hr.values
        mine = efforts(self.session, [one], one.row.sport)
        if not mine:
            return []
        first = self.monday - WEEK - timedelta(days=rule.earlier_days)
        before = [other for other in history if first <= other.day < self.monday - WEEK]
        sport = "run" if one.row.sport == "run" else "ride"
        same = [
            other.hr
            for other in efforts(self.session, before, one.row.sport)
            if fitness.is_similar(rule, sport, mine[0], other)
        ]
        if len(same) < rule.least_earlier:
            return []
        higher = 100 * (mine[0].hr / (sum(same) / len(same)) - 1)
        return [f"Heart rate {round(higher)}% higher than in similar workouts."] if higher >= percent else []

    def test_result(self, row: CompletedWorkout) -> list[str]:
        copy = as_object(row.plan_json)
        content = as_object(copy.get("template_json")) or copy
        if not (content.get("test") or as_object(row.workout_json).get("test")):
            return []
        suggested, shown = fitness.suggested(self.session), units(self.session)
        query = select(UserStat).where(
            UserStat.deleted.is_(False), UserStat.name.in_(RESULTS), UserStat.local_date == row.local_date
        )
        found = {
            one.name: RESULTS[one.name](one.value, shown)
            for one in sorted(self.session.scalars(query), key=lambda one: one.id)
            if one.value is not None and one.id not in suggested and _sport_of(one.name) == _plain(row.sport)
        }
        return [f"Test result: {', '.join(found.values())}."] if found else ["Test done."]

    def races(self, week: date) -> list[Note]:
        query = select(Race).where(
            Race.deleted.is_(False), Race.local_date >= week.isoformat(), Race.local_date < self.monday.isoformat()
        )
        found = []
        for race in self.session.scalars(query):
            times = [race.swim_s, race.t1_s, race.bike_s, race.t2_s, race.run_s]
            known = [one for one in times if one is not None]
            text = f"Race time: {clock(sum(known))}." if len(known) == len(times) else "Race."
            found.append(Note(day=race.local_date, name=race.name, text=text))
        return found

    def missed(self, week: date, long: bool, test: bool) -> list[Note]:
        ids = {row.plan_id for row in logged(self.session, week - WEEK, self.monday + WEEK)}
        # A custom workout can take the place of a planned one (CUST-1).
        own = select(CustomWorkout).where(CustomWorkout.deleted.is_(False), CustomWorkout.replaces_id.is_not(None))
        ids |= {one.replaces_id for one in self.session.scalars(own) if one.id in ids}
        done = {id(self.planned[key]) for key in ids if key is not None and key in self.planned}
        found = []
        for row, day in self.due(max(week, self.started), self.monday):
            if id(row) in done or not ((test and row.test) or (long and _is_long(row.workout))):
                continue
            name = missed_name(row)
            found.append(Note(day=day.isoformat(), name=name, text="Not done."))
        return found

    # --- Stalls (PROG-4 to PROG-6, P44) ---

    def normal_weeks(self, count: int) -> list[date]:
        """The last weeks that built up, newest first."""
        weeks = (one for one in back(self.monday - WEEK, self.started) if self.weeks.grows(one))
        return list(islice(weeks, count))

    def stall_since(self) -> date | None:
        """The first day that the comparison needs. Null if there is none this week."""
        if self.rules.stall is None or not self.weeks.grows(self.monday - WEEK):
            return None
        count = 2 * self.rules.stall.values.weeks
        found = self.normal_weeks(count)
        return found[-1] if len(found) == count else None

    def stall(self, history: list[Rated], flagged: Callable[[date], bool]) -> list[str]:
        """The metrics that are flat, if that is enough for a stall. [flagged] says whether the review of a Monday had
        one."""
        if self.rules.stall is None or self.stall_since() is None:
            return []
        rule = self.rules.stall.values
        found = self.normal_weeks(2 * rule.weeks)
        later, earlier = found[: rule.weeks], found[rule.weeks :]
        recent = self.normal_weeks(rule.again_after_weeks)[1:]
        if any(flagged(week + WEEK) for week in recent) or self.is_explained(later):
            return []
        flat = [name for name, change in self.trends(rule, history, later, earlier) if change < rule.flat_below_percent]
        return flat if len(flat) >= rule.flat_metrics else []

    def is_explained(self, weeks: list[date]) -> bool:
        """Whether an injury, illness or travel explains the stall (PROG-5)."""
        assert self.rules.stall is not None
        first, end = weeks[-1], weeks[0] + WEEK
        planned = sum(row.minutes for week in weeks for row, _ in self.due(week, week + WEEK))
        done = sum(seconds(row) for week in weeks for row in logged(self.session, week, week + WEEK)) / 60
        if not planned or 100 * done / planned < self.rules.stall.values.least_done_percent:
            return True
        if any(one.missed < end and one.back > first and one.days > FEW_DAYS for one in self.inputs.aways):
            return True
        if self.is_unwell(first, end):
            return True
        trips = select(InjuryIllness).where(
            InjuryIllness.deleted.is_(False),
            InjuryIllness.kind == "travel",
            InjuryIllness.start_date < end.isoformat(),
            InjuryIllness.end_date >= first.isoformat(),
        )
        return self.session.scalars(trips).first() is not None

    def is_unwell(self, first: date, end: date) -> bool:
        """An illness, or an injury above the rating that counts as healed (P41)."""
        injury = None if self.rules.injury is None else self.rules.injury.values
        return any(
            one.kind != "test" and one.start < end and first < one.until for one in spans(self.inputs.health, injury)
        )

    def trends(
        self, rule: Stall, history: list[Rated], later: list[date], earlier: list[date]
    ) -> list[tuple[str, float]]:
        """How much each metric improved, in %. Those with too little data are left out."""

        def of(weeks: list[date]) -> list[Rated]:
            return [one for one in history if one.day - timedelta(days=one.day.weekday()) in weeks]

        new, old = of(later), of(earlier)
        found: list[tuple[str, float | None]] = []
        similar = self.rules.similar_hr
        if similar is not None:
            found.append(("Heart rate in easy runs", self.run_hr(new, old, rule.least_workouts)))
        found.append(
            (
                "Power per heartbeat on easy rides",
                improvement(
                    efforts(self.session, new, "indoor_bike"),
                    efforts(self.session, old, "indoor_bike"),
                    lambda one, other: True,
                    lambda one: one.amount / one.hr,
                    rule.least_workouts,
                ),
            )
        )
        found.append(("Swim pace", self.swim_speed(new, old)))
        scores = dict(self.scores())
        ends = [next((scores[week] for week in weeks if week in scores), None) for weeks in (later, earlier)]
        if ends[0] is not None and ends[1] is not None:
            found.append(("Strength score", 100 * (ends[0] / ends[1] - 1)))
        return [(name, change) for name, change in found if change is not None]

    def run_hr(self, new: list[Rated], old: list[Rated], least: int) -> float | None:
        """How much lower the heart rate is at a similar pace."""
        assert self.rules.similar_hr is not None
        rule = self.rules.similar_hr.values
        return improvement(
            efforts(self.session, new, "run"),
            efforts(self.session, old, "run"),
            lambda one, other: fitness.is_similar(rule, "run", one, other),
            lambda one: 1 / one.hr,
            least,
        )

    def swim_speed(self, new: list[Rated], old: list[Rated]) -> float | None:
        """How much faster the swims are at a similar RPE."""
        assert self.rules.stall is not None
        rule = self.rules.stall.values
        return improvement(
            _swims(new),
            _swims(old),
            lambda one, other: abs(one[0] - other[0]) <= rule.swim_rpe_apart,
            lambda one: one[1],
            rule.least_workouts,
        )

    def scores(self) -> list[tuple[date, float]]:
        return strength_scores(strength_weeks(self.session, self.monday, self.weeks.grows))

    # --- Weight (WT-5, WT-8, P45) ---

    def phases(self) -> list[WeightPhase]:
        """The phases as they were before this review, oldest first."""
        own = self.session.scalar(
            select(WeeklyAdjustment)
            .join(WeeklyReview, WeeklyReview.id == WeeklyAdjustment.review_id)
            .where(
                WeeklyReview.monday == self.monday.isoformat(),
                WeeklyAdjustment.stat == PHASE,
                WeeklyAdjustment.stat_id.is_not(None),
            )
        )
        rows = self.session.scalars(select(WeightPhase).where(WeightPhase.deleted.is_(False)))
        found = [_copy(row) for row in rows if own is None or row.id != own.stat_id]
        ended = None if own is None else json.loads(own.detail_json or "{}").get("ended")
        if ended is not None:
            for one in found:
                if one.id == ended["id"]:
                    one.end_date = ended["end"]
            removed = self.session.get(WeightPhase, ended["id"])
            if ended["removed"] and removed is not None:
                found.append(_copy(removed))
        return sorted(found, key=lambda one: one.start_date)

    def average_weight(self, end: date) -> float | None:
        """The average of the 7 days before [end] (WT-2)."""
        found = weights(self.session, end - WEEK, end)
        least = 4 if self.rules.signals is None else self.rules.signals.values.least_readings
        return average(found.values()) if len(found) >= least else None

    def current_phase(self) -> WeightPhase | None:
        today = self.monday.isoformat()
        return next((one for one in self.phases() if one.start_date <= today <= one.end_date), None)

    def weight_trend(self) -> WeightTrend | None:
        """Only set when the trend is off the aim of the phase."""
        phase = self.current_phase()
        if self.rules.weight_phases is None or phase is None:
            return None
        rule = self.rules.weight_phases.values
        now, before = (
            self.average_weight(self.monday),
            self.average_weight(self.monday - timedelta(days=rule.trend_days)),
        )
        if now is None or before is None or phase.start_date > (self.monday - WEEK).isoformat():
            return None
        trend = 100 * (now / before - 1) * 7 / rule.trend_days
        most = {"gain": rule.gain_at_most, "cut": rule.cut_at_most}.get(phase.kind, 0.0)
        wanted = None
        if phase.weekly_change:
            in_kg = phase.weekly_change * (0.45359237 if phase.weight_unit == "lb" else 1)
            wanted = min(most, 100 * in_kg / now)
        low, high = (0.0 if wanted is None else wanted), (most if wanted is None else wanted)
        aim = "no change" if not high else f"{high:.2g}% a week" if wanted is not None else f"up to {high:g}% a week"
        if phase.kind == "cut":
            low, high = -high, -low
        if high:
            aim = aim.replace("up to ", "up to +") if aim.startswith("up") else f"+{aim}"
        elif low:
            aim = aim.replace("up to ", "up to −") if aim.startswith("up") else f"−{aim}"
        if low - rule.off_target <= trend <= high + rule.off_target:
            return None
        too_high = trend > high
        text = {
            ("gain", True): "You are gaining faster than planned.",
            ("gain", False): "You are gaining less than planned.",
            ("hold", True): "Your weight is rising, although you planned to hold it.",
            ("hold", False): "Your weight is falling, although you planned to hold it.",
            ("cut", True): "You are losing less than planned.",
            ("cut", False): "You are losing faster than planned.",
        }[phase.kind, too_high]
        eat = "Eat a little less." if too_high else "Eat a little more."
        sign = "+" if trend > 0 else "−"
        return WeightTrend(trend=f"{sign}{abs(trend):.1f}% a week", aim=aim, text=f"{text} {eat}")

    def new_phase(self, warnings: list[str], before: list[list[str]]) -> NewPhase | None:
        """The weight phase to offer (WT-8). [before]: the warning signs of the last weeks' reviews, newest first."""
        if self.rules.weight_phases is None:
            return None
        rule = self.rules.weight_phases.values
        data = timedelta(weeks=rule.switch_after_weeks)
        now = self.average_weight(self.monday)
        if now is None or self.average_weight(self.monday - data + WEEK) is None:
            return None
        phase = self.current_phase()
        race = min(
            (one.day for one in self.inputs.races if one.priority == "a" and one.day >= self.monday), default=None
        )
        if race is None:
            return None
        hold_from = self.monday + (rule.hold_from_week - self.weeks.week(self.monday)) * WEEK
        found = self._wanted(phase, now, race, hold_from, warnings, before)
        if found is None:
            return None
        kind, end, reason, must = found
        if phase is not None and phase.kind == kind:
            return None
        if phase is not None and not must and phase.start_date > (self.monday - data).isoformat():
            return None
        coming = [one for one in self.phases() if one.start_date > self.monday.isoformat()]
        if coming:
            end = min(end, date.fromisoformat(coming[0].start_date) - timedelta(days=1))
        if end < self.monday + timedelta(days=6) or self._refused(kind, data):
            return None
        most = {"gain": rule.gain_at_most, "cut": rule.cut_at_most}.get(kind)
        limit = "" if most is None else f", at most {most:g}% a week"
        length = (end - self.monday).days + 1
        until = f"for {length // 7} weeks" if kind == "cut" else f"until {day_text(end)}"
        return NewPhase(
            kind, end, "No phase" if phase is None else phase.kind.capitalize(),
            f"{kind.capitalize()} {until}{limit}", reason,
        )  # fmt: skip

    def _wanted(
        self,
        phase: WeightPhase | None,
        now: float,
        race: date,
        hold_from: date,
        warnings: list[str],
        before: list[list[str]],
    ) -> tuple[str, date, str, bool] | None:
        """The kind of the phase, its last day, the reason, and whether it can't wait until the current phase has lasted
        4 weeks."""
        assert self.rules.weight_phases is not None
        rule = self.rules.weight_phases.values
        sunday = self.monday + timedelta(days=6)
        month = min(self.monday + timedelta(weeks=rule.switch_after_weeks, days=-1), race)
        if self.monday >= hold_from:
            return "hold", race, "Your A race is close, so your weight should stay as it is.", True
        if any(self.monday <= one.day <= sunday for one in self.inputs.races):
            return "hold", sunday, "You have a race this week.", True
        if self.is_unwell(self.monday, self.monday + WEEK):
            return "hold", month, "You have an injury or illness.", True
        scores = self.scores()
        latest = score_before(scores, self.monday)
        if phase is not None and phase.kind == "cut":
            first = score_before(scores, date.fromisoformat(phase.start_date))
            fell = first is not None and latest is not None and 100 * (1 - latest / first)
            if fell and fell >= rule.stop_cut_if.strength_score_percent_down:
                return "hold", month, f"Your strength score fell by {fell:.1f}% during the cut.", True
            weeks = [warnings, *before][: rule.stop_cut_if.recovery_warning_weeks]
            if len(weeks) == rule.stop_cut_if.recovery_warning_weeks and all("recovery" in one for one in weeks):
                return "hold", month, f"Your recovery was much lower than usual {len(weeks)} weeks in a row.", True
            return None
        cut = self._cut(hold_from, scores, latest)
        if cut is not None:
            return cut
        last = hold_from - timedelta(days=1)
        target = self._target_weight()
        if target is not None and now >= target:
            return "hold", last, "You are at your target weight.", False
        return "gain", last, "A slow gain supports your training until the last weeks before the A race.", False

    def _cut(
        self, hold_from: date, scores: list[tuple[date, float]], latest: float | None
    ) -> tuple[str, date, str, bool] | None:
        assert self.rules.weight_phases is not None
        rule = self.rules.weight_phases.values
        first = self.monday - rule.cut_if.in_weeks * WEEK
        waist = self.waist_growth(first)
        earlier = score_before(scores, first)
        if waist is None or earlier is None or latest is None or waist < rule.cut_if.waist_percent_up:
            return None
        stronger = 100 * (latest / earlier - 1)
        if rule.cut_if.more_than_strength_score and waist <= stronger:
            return None
        shortest, longest = rule.cut_weeks
        length = min((shortest + longest) // 2, (hold_from - self.monday).days // 7)
        if length < shortest:
            return None
        reason = (
            f"Your waist grew {waist:.1f}% in {rule.cut_if.in_weeks} weeks, and your strength score {stronger:.1f}%."
        )
        if stronger < 0:
            reason = f"Your waist grew {waist:.1f}% in {rule.cut_if.in_weeks} weeks, and your strength score did not."
        return "cut", self.monday + length * WEEK - timedelta(days=1), reason, False

    def waist_growth(self, first: date) -> float | None:
        """The change in %, from the readings of the first two weeks to those of the last two. Null if there are too
        few."""
        assert self.rules.weight_phases is not None
        count = self.rules.weight_phases.values.cut_if.readings_at_each_end
        rows = [one for one in fitness.history(self.session, WAIST, self.monday) if one.value]
        days = [(date.fromisoformat(one.local_date), one.value or 0) for one in rows]
        start = [value for day, value in days if first <= day <= first + 2 * WEEK][:count]
        end = [value for day, value in days if self.monday - 2 * WEEK <= day <= self.monday][-count:]
        if len(start) < count or len(end) < count:
            return None
        return 100 * ((sum(end) / count) / (sum(start) / count) - 1)

    def _target_weight(self) -> float | None:
        rows = fitness.history(self.session, "target_weight", self.monday)
        if not rows or rows[-1].value is None:
            return None
        return rows[-1].value * (0.45359237 if rows[-1].weight_unit == "lb" else 1)

    def _refused(self, kind: str, since: timedelta) -> bool:
        """The user rejected the same phase in the last weeks."""
        query = (
            select(WeeklyAdjustment)
            .join(WeeklyReview, WeeklyReview.id == WeeklyAdjustment.review_id)
            .where(
                WeeklyAdjustment.stat == PHASE,
                WeeklyAdjustment.zone == kind,
                WeeklyAdjustment.status == "rejected",
                WeeklyReview.monday > (self.monday - since).isoformat(),
                WeeklyReview.monday < self.monday.isoformat(),
            )
        )
        return self.session.scalars(query).first() is not None

    # --- Race targets (GOAL-1, GOAL-2, GOAL-6, P46) ---

    def targets(self, values: Callable[[str], list[UserStat]]) -> list[NewTarget]:
        """A target moves only after the value behind it changed in the last week, so no single session moves one.
        [values]: a user stat without what this review changed itself."""
        if self.rules.race_targets is None:
            return []
        rule = self.rules.race_targets.values
        taper = self.rules.calendar.values.phases.taper[0]
        left = max(0, taper - self.weeks.week(self.monday))
        suggested = fitness.suggested(self.session)
        found = []
        for sport, names in SERIES.items():
            entered = values(f"target_{sport}_s")
            name, rows = next(((name, rows) for name in names if (rows := values(name))), ("", []))
            rows = [one for one in rows if one.local_date < self.monday.isoformat() and one.value]
            if not entered or entered[-1].value is None or not rows:
                continue
            last = rows[-1]
            season = [one for one in rows[:-1] if one.local_date >= self.started.isoformat()]
            # An approved change shows how much better the new value is than the one it replaced, even if that one is
            # from before the season.
            first = season[0] if season else rows[-2] if len(rows) > 1 and last.id in suggested else None
            if first is None or last.local_date < (self.monday - WEEK).isoformat():
                continue
            old, new = first.value or 1, last.value or 1
            gained = max(0.0, new / old - 1 if name == fitness.FTP else old / new - 1)
            weeks = max(1.0, (date.fromisoformat(last.local_date) - date.fromisoformat(first.local_date)).days / 7)
            more = gained / weeks * left * rule.share_of_progress_percent
            now = estimate.estimate(self.session, self.rules, self.monday).parts.get(sport)
            then = estimate.estimate(self.session, self.rules, self.monday, {sport: -more}).parts.get(sport)
            if now is None or then is None:
                continue
            seconds_ = max(then.expected_s, now.expected_s * (1 - rule.most_percent_faster / 100))
            target = 60 * round(seconds_ / 60)
            if target == entered[-1].value:
                continue
            shown = units(self.session)

            def show(value: float, name: str = name, sport: str = sport, shown: Units = shown) -> str:
                if name == fitness.FTP:
                    return f"{value:g} W"
                return clock(shown.run_pace(value) if sport == "run" else shown.swim_pace(value))

            reason = f"Your {CALLED[name]} went from {show(old)} to {show(new)} since {day_text(_day(first))}. "
            reason += (
                "This is what you can reach by race day at half that rate."
                if gained and left
                else "This is what you can do now."
            )
            found.append(NewTarget(sport, entered[-1].value, target, f"{reason} No workout changes."))
        return found


def _day(row: UserStat) -> date:
    return date.fromisoformat(row.local_date)


def _copy(row: WeightPhase) -> WeightPhase:
    """A copy outside the session, so a change to it is never saved."""
    names = ("id", "kind", "start_date", "end_date", "weekly_change", "weight_unit")
    return WeightPhase(**{name: getattr(row, name) for name in names})


def _plain(sport: str) -> str:
    return "bike" if sport in ("indoor_bike", "outdoor_bike") else sport


def _sport_of(name: str) -> str:
    return next(sport for sport, names in SERIES.items() if name in names)


def _is_long(workout: str) -> bool:
    """The long ride, which can be a brick, and the long run (P12)."""
    return workout.startswith(("bike-long", "brick-")) or workout in ("bike-race-effort", "run-long")


def _swims(sessions: Iterable[Rated]) -> list[tuple[int, float]]:
    """The RPE and speed of each pool swim. A test is no usual swim."""
    return [
        (one.rated, 1 / found)
        for one in sessions
        if one.sport == "swim" and one.expected is not None and one.rated is not None and one.row.water != "open_water"
        if (found := pace(one.row)) is not None
    ]


def name_of(row: CompletedWorkout) -> str:
    copy = as_object(row.plan_json)
    content: dict[str, Any] = as_object(copy.get("template_json")) or copy
    name = content.get("name") or as_object(row.workout_json).get("name")
    return str(name) if name else NAMES.get(row.sport, "Workout")


def missed_name(row: PlannedWorkout) -> str:
    if row.test:
        return {"bike": "FTP Test", "run": "Run Test", "swim": "Swim Test"}.get(_plain(row.sport), "Test")
    return {"run": "Long run", "brick": "Brick"}.get(row.sport, "Long ride")
