"""The weekly review: what last week changes in the coming ones (section 7 of the requirements, REV-1 to REV-4).

It is made as Monday begins and follows late logs until it is answered or Monday ends (ADJ-7). Every value comes from
the rules.
"""

import json
import logging
from collections.abc import Callable, Iterable
from dataclasses import dataclass, replace
from datetime import date, timedelta
from itertools import pairwise
from math import floor
from typing import Any

from pydantic import BaseModel
from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka import equipment, estimate, fitness, levels, monthly, plans
from opeka.absence import FEW_DAYS
from opeka.clock import now
from opeka.health import is_long, spans
from opeka.history import save_revision
from opeka.ids import uuid7
from opeka.library import ActiveLibrary, Library, read_stored
from opeka.logged import (
    WEEK,
    Judge,
    Rated,
    and_text,
    average,
    back,
    logged,
    pace,
    seconds,
    strength_weeks,
    weights,
)
from opeka.planned import by_id, rows
from opeka.planner import ENDURANCE, Adjustment, CannotPlan, Inputs, Planned, SeasonWeeks, plan, zone_of
from opeka.progress import PHASE, Note, Progress, WeightTrend, efforts
from opeka.records import (
    BODY_WEIGHT,
    INJURY_CHECK,
    INJURY_ILLNESS,
    PLAN_CHANGE,
    SLEEP_SCORE,
    TRAINING_READINESS,
    WEIGHT_PHASE,
)
from opeka.rules import Rules, Signals
from opeka.season import time_text
from opeka.settling import first_ftp, first_pace
from opeka.strength import Decision, Result, Target, WeekDone, decide, usual_step
from opeka.tables import (
    CompletedWorkout,
    Device,
    Exercise,
    InjuryIllness,
    PlanChange,
    PlannedWorkout,
    SleepScore,
    StrengthBreak,
    TrainingReadiness,
    UserStat,
    WeeklyAdjustment,
    WeeklyReview,
    WeightPhase,
)
from opeka.units import Units, clock, units

log = logging.getLogger("opeka")

FOLLOWS = plans.PLANNED_FROM | {
    BODY_WEIGHT,
    INJURY_CHECK,
    INJURY_ILLNESS,
    PLAN_CHANGE,
    SLEEP_SCORE,
    TRAINING_READINESS,
    WEIGHT_PHASE,
}
"""A change to one of these can change the plan or the review."""
SERVER_DEVICE = "00000000-0000-7000-8000-000000000001"
"""Changes to exercises need a device in their history. This one can never log in."""
LONG_BREAK = timedelta(days=14)
"""A strength break is at least this long (STR-4, STR-9)."""
SPORT = {"swim": "Swim", "bike": "Bike", "run": "Run", "all": "Swim, bike and run"}
DOING = {"swim": "swimming", "bike": "cycling", "run": "running", "strength": "strength training"}
ZONE = {"tempo": "tempo", "threshold": "threshold", "vo2max": "VO2 max"}
IN_EFFECT = frozenset({"applied", "approved", "automatic"})
UNANSWERED = frozenset({"waiting", "applied", "automatic", "not_applied"})


# --- The signals (P34) ---


@dataclass(frozen=True)
class _Signal:
    warning: str | None
    text: str


def _scores(session: Session, table: type[SleepScore] | type[TrainingReadiness], end: date) -> dict[date, float]:
    query = select(table).where(
        table.deleted.is_(False),
        table.local_date >= (end - timedelta(days=28)).isoformat(),
        table.local_date < end.isoformat(),
    )
    # The later one of a day counts.
    found: list[Any] = sorted(session.scalars(query), key=lambda row: str(row.id))
    return {date.fromisoformat(row.local_date): row.score for row in found}


def _recovery_signal(session: Session, rule: Signals, end: date) -> _Signal | None:
    for name, table in (("Training Readiness", TrainingReadiness), ("sleep score", SleepScore)):
        scores = _scores(session, table, end)
        week = [score for day, score in scores.items() if day >= end - WEEK]
        if len(week) < rule.least_readings:
            continue
        low = (average(scores.values()) or 0) - (average(week) or 0) >= rule.readiness_points_below_28_days
        if low:
            return _Signal("recovery", f"Your {name} was much lower than usual.")
        return _Signal(None, name)
    return None


def _weight_signal(session: Session, rule: Signals, end: date) -> _Signal | None:
    found = weights(session, end - 2 * WEEK, end)
    split = (end - WEEK).isoformat()
    before = [weight for day, weight in found.items() if day < end - WEEK]
    after = [weight for day, weight in found.items() if day >= end - WEEK]
    if min(len(before), len(after)) < rule.least_readings:
        return None
    cuts = select(WeightPhase).where(
        WeightPhase.deleted.is_(False),
        WeightPhase.kind == "cut",
        WeightPhase.start_date < end.isoformat(),
        WeightPhase.end_date >= split,
    )
    lost = 100 * (1 - (average(after) or 0) / (average(before) or 1))
    if lost > rule.weight_percent_lost_in_week and session.scalars(cuts).first() is None:
        return _Signal("weight", f"Your average weight fell by {lost:.1f}% in a week.")
    return _Signal(None, "weight")


def _time_signal(
    session: Session, rule: Signals, monday: date, logs: list[CompletedWorkout], planned: dict[str, PlannedWorkout]
) -> _Signal | None:
    """A warning if less was done than planned, unless the reason was travel or lack of time, or the user removed the
    workouts."""
    removed = {
        one.id
        for one in session.scalars(
            select(PlanChange).where(PlanChange.removed.is_(True), PlanChange.deleted.is_(False))
        )
    }
    skipped = {id(row) for key, row in planned.items() if key in removed}
    first, end = (monday - WEEK).isoformat(), monday.isoformat()
    wanted = {id(row): row.minutes for row in planned.values() if first <= row.local_date < end}
    minutes = sum(length for key, length in wanted.items() if key not in skipped)
    trips = select(InjuryIllness).where(
        InjuryIllness.deleted.is_(False),
        InjuryIllness.kind == "travel",
        InjuryIllness.start_date < end,
        InjuryIllness.end_date >= first,
    )
    if not minutes or any(row.end_reason == "time" for row in logs) or session.scalars(trips).first() is not None:
        return None
    done = sum(seconds(row) for row in logs) / 60
    if 100 * done / minutes < rule.done_percent_below:
        return _Signal("time", f"You did less than {rule.done_percent_below:g}% of the planned time.")
    return None


# --- What changes ---


@dataclass(frozen=True)
class _Change:
    subject: str
    sport: str
    zone: str
    change: str
    title: str
    before: str
    after: str
    reason: str
    exercise_id: str | None = None
    old_value: float | None = None
    new_value: float | None = None
    stat: str | None = None
    detail_json: str | None = None


def _rpe(values: list[Rated]) -> str:
    rated = [(one.rated, one.expected) for one in values if one.rated is not None and one.expected is not None]
    mine = average(rpe for rpe, _ in rated) or 0
    planned = average(rpe for _, rpe in rated) or 0
    return f"average RPE {round(mine, 1):g}, where {round(planned, 1):g} was expected"


def _from_table(
    rules: Rules, sessions: list[Rated], first: date, normal_end: date
) -> dict[tuple[str, str], tuple[str, str]]:
    """The change and the reason for each sport and zone. [first] to [normal_end] is the last week that built up. Later
    ones were easier, so they can only make the result more careful (ADJ-8)."""
    assert rules.weekly_table is not None
    rule = rules.weekly_table.values
    found = {}
    for key in sorted({(one.sport, one.zone) for one in sessions if one.zone is not None}):
        mine = [one for one in sessions if (one.sport, one.zone) == key]
        in_a_row = 0
        cut = False
        for one in mine:
            in_a_row = in_a_row + 1 if one.cut else 0
            cut = cut or (one.day >= first and in_a_row >= rule.cut_after_workouts)
        rated = [one for one in mine if one.day >= first and one.difference is not None]
        normal = [one for one in rated if one.day < normal_end]
        later = [one for one in rated if one.day >= normal_end]
        means = [(part, average(one.difference or 0 for one in part) or 0) for part in (normal, later) if part]
        hard = [part for part, mean in means if mean > rule.difference]
        if cut:
            found[key] = "less", f"{rule.cut_after_workouts} workouts in a row were cut short or lowered as too hard."
        elif hard:
            found[key] = "same", f"Harder than expected: {_rpe(hard[0])}."
        elif normal and means[0][1] < -rule.difference:
            found[key] = "more", f"Easier than expected: {_rpe(normal)}."
    return found


class _Effect:
    """What an adjustment changes in the plan, in words. Both plans keep to all limits."""

    def __init__(self, library: Library, inputs: Inputs, monday: date, saved: list[PlannedWorkout], last: date) -> None:
        self.library = library
        self.monday = monday
        others = tuple(one for one in inputs.adjustments if one.monday != monday)
        self.inputs = replace(inputs, today=monday, adjustments=others)
        self.zones = {item.id: zone_of(item) for item in library.items()}
        self.plan = plan(library, self.inputs).workouts
        self.saved = saved
        self.last = last

    def of(self, one: Adjustment) -> tuple[str, str] | None:
        new = plan(self.library, replace(self.inputs, adjustments=(*self.inputs.adjustments, one))).workouts
        if one.zone in ("easy", "all"):
            planned, changed = self.minutes(self.plan, one.sport), self.minutes(new, one.sport)
            if planned == changed:
                return None
            before = sum(
                _minutes(row, one.sport)
                for row in self.saved
                if self.last.isoformat() <= row.local_date < (self.last + WEEK).isoformat()
            )
            texts = [time_text(60 * round(value)) for value in (before, changed, planned)]
        else:
            pair = self.first(new, one.sport, one.zone)
            if pair is None:
                return None
            old, made = pair
            earlier = [
                row for row in self.saved if row.workout == old.workout and row.local_date < self.monday.isoformat()
            ]
            now_ = blocks_text(json.loads(earlier[-1].steps_json)) if earlier else "Not done yet"
            texts = [now_, blocks_text(made.steps), blocks_text(old.steps)]
            if old.day >= self.monday + WEEK:
                texts[1] += f" on {old.day:%B} {old.day.day}"
        return texts[0], f"{texts[1]}, not {texts[2]}"

    def minutes(self, workouts: list[Planned], sport: str) -> float:
        return sum(_minutes(one, sport) for one in workouts if self.monday <= one.day < self.monday + WEEK)

    def first(self, new: list[Planned], sport: str, zone: str) -> tuple[Planned, Planned] | None:
        """The next hard workout of this zone that differs."""
        made = {(one.day, one.workout): one for one in new}
        for old in self.plan:
            if old.sport == sport and self.zones.get(old.workout) == zone and not old.test:
                other = made.get((old.day, old.workout))
                if other is not None and blocks_text(other.steps) != blocks_text(old.steps):
                    return old, other
        return None


def _minutes(one: Planned | PlannedWorkout, sport: str) -> float:
    """The minutes of one sport, or of all three. A brick counts for both its sports."""
    if one.sport == "brick":
        steps = one.steps if isinstance(one, Planned) else json.loads(one.steps_json)
        run = sum(step["minutes"] for step in steps if step["sport"] == "run")
        return float({"run": run, "bike": one.minutes - run, "all": one.minutes}.get(sport, 0))
    return one.minutes if one.sport == sport or (sport == "all" and one.sport in ENDURANCE) else 0


def blocks_text(steps: list[dict[str, Any]]) -> str:
    """Only the hard blocks, for example "3 × 10 min at 95%"."""
    texts = []
    for step in steps:
        count = f"{step['count']} × " if step["type"] == "repeat" else ""
        for one in step["steps"] if step["type"] == "repeat" else [step]:
            if one.get("role") == "work" and "minutes" in one:
                pct = f" at {one['pct']:g}%" if "pct" in one else ""
                texts.append(f"{count}{time_text(one['minutes'] * 60)}{pct}")
    return " + ".join(texts)


# --- Strength ---


def amount_text(target: Target, value: float) -> str:
    unit = {"weight": target.weight_unit or "", "timed": "s"}.get(target.kind, "reps")
    return f"{value:g} {unit}"


FIELD = {"weight": "weight", "timed": "hold_s", "bodyweight": "reps"}


def target_of(row: Exercise, amount: float | None) -> Target:
    values: dict[str, Any] = {name: getattr(row, name) for name in ("reps", "hold_s", "weight")}
    if amount is not None:
        values[FIELD[row.kind]] = amount if row.kind == "weight" else round(amount)
    return Target(id=row.id, kind=row.kind, sets=row.sets, weight_unit=row.weight_unit, step=row.step, **values)


def set_amount(session: Session, exercise_id: str | None, expected: float | None, value: float | None) -> bool:
    """Changes the exercise only if it still has the value the review expected. A value the user changed since then
    stays."""
    row = session.get(Exercise, exercise_id)
    if row is None or row.deleted or value is None or getattr(row, FIELD[row.kind]) != expected:
        return False
    if value != expected:
        setattr(row, FIELD[row.kind], value if row.kind == "weight" else round(value))
        server_device(session)
        save_revision(session, row, SERVER_DEVICE, None)
    return True


def server_device(session: Session) -> None:
    if session.get(Device, SERVER_DEVICE) is None:
        # No token has this hash, and it is locked out besides.
        at = now()
        values = {"token_hash": "none", "created_at": at, "last_seen_at": at, "revoked_at": at, "role": "server"}
        session.add(Device(id=SERVER_DEVICE, name="Weekly review", **values))
        session.flush()


def _returned(weeks: list[WeekDone], planned: Iterable[PlannedWorkout], grows: Callable[[date], bool]) -> set[date]:
    """The first day after each long break, counted from the first planned strength workout that was missed."""
    days = sorted({day for week in weeks for day, _ in week.workouts})
    due = [date.fromisoformat(row.local_date) for row in planned if row.sport == "strength"]
    due = [day for day in due if grows(day - timedelta(days=day.weekday()))]
    found = set()
    for before, after in pairwise(days):
        missed = min((day for day in due if before < day < after), default=None)
        if missed is not None and after - missed >= LONG_BREAK:
            found.add(after)
    return found


def _why(decision: Decision, target: Target, rules: Rules) -> str:
    assert rules.strength is not None
    if decision.result is Result.DONE:
        return "Every set and rep done."
    short = f"{rules.strength.values.near_miss_reps} reps"
    if target.kind == "timed":
        short = f"{rules.strength.values.near_miss_hold_s} seconds"
    return f"Skipped, or more than {short} short, {rules.strength.values.failed_weeks} weeks in a row."


# --- The review ---


class Facts(BaseModel):
    """The facts the review was decided from (REV-4)."""

    training_s: int = 0
    warnings: list[str] = []
    text: list[str] = []
    """The overview, in sentences (REV-2)."""
    planned_minutes: dict[str, tuple[float, float]] = {}
    """The minutes of each sport in the last week and the coming one: the steps the plan takes without a review."""
    notable: list[Note] = []
    """Notable workouts (REV-8)."""
    stall: list[str] = []
    """What was flat (PROG-4)."""
    weight: WeightTrend | None = None
    """Null while the trend follows the phase (WT-5)."""
    time_checked: bool = False
    """Whether this review compared the sports with each other (P35)."""


def update(engine: Engine, active: ActiveLibrary | None, today: date | None = None) -> None:
    """Brings the plan and the review of this week up to date. Logging and sync work even if this fails."""
    today = today or plans.home_today()
    _level_up(engine, today)
    plans.refresh(engine, active, today)
    try:
        with Session(engine) as session, session.begin():
            _lighten(session, today)
            changed = _update(session, today)
    except (plans.Missing, CannotPlan):
        return
    except Exception as error:
        log.error("The weekly review could not be updated: %s", type(error).__name__)
        return
    if changed:
        plans.refresh(engine, active, today)
    monthly.update(engine, today)
    _check_equipment(engine, today)


def _level_up(engine: Engine, today: date) -> None:
    try:
        with Session(engine) as session, session.begin():
            levels.update(session, today)
    except Exception as error:
        log.error("The level could not be updated: %s", type(error).__name__)


def _check_equipment(engine: Engine, today: date) -> None:
    try:
        with Session(engine) as session, session.begin():
            rules = equipment.rules_now(session)
            if rules is not None:
                equipment.add_checks(session, rules, today)
    except Exception as error:
        log.error("The equipment could not be updated: %s", type(error).__name__)


def _lighten(session: Session, today: date) -> None:
    """Makes weights lighter once a break is long enough, and lighter still if it lasts longer (STR-9). They stay when
    the user is back, and grow from there. If it turns out that there was training, they return."""
    current = plans.newest(session, "approved")
    library = None if current is None else read_stored(session, current.library_version_id)
    if current is None or library is None or library.rules.rules.breaks is None:
        return
    breaks = library.rules.rules.breaks.values
    rule = breaks.strength
    steps = library.rules.rules.strength
    aways = {
        one.missed.isoformat(): one
        for one in plans.read_inputs(session, today, library.rules.rules, date.fromisoformat(current.started)).aways
        if one.sport == "strength" and one.days >= rule.from_days
    }
    done = {row.missed_on: row for row in session.scalars(select(StrengthBreak))}
    for missed_on, row in done.items():
        if missed_on not in aways:
            for key, (before, after) in json.loads(row.weights_json).items():
                set_amount(session, key, after, before)
            session.delete(row)
    for missed_on, away in aways.items():
        percent = rule.long.lighter_percent if is_long(away, breaks) else rule.medium.lighter_percent
        earlier = done.get(missed_on)
        if earlier is not None and earlier.percent == percent:
            continue
        if earlier is None and today - away.back >= timedelta(weeks=rule.weeks):
            # This break is from before this server version, or was logged long after. The current weights are right.
            continue
        weights = {} if earlier is None else json.loads(earlier.weights_json)
        for exercise in session.scalars(select(Exercise).where(Exercise.deleted.is_(False))):
            if exercise.kind != "weight" or not exercise.weight:
                continue
            before, now_ = weights.get(exercise.id, (exercise.weight, exercise.weight))
            wanted = before * (100 - percent) / 100
            usual = None if steps is None else usual_step(steps.values, exercise.weight_unit, wanted)
            step = exercise.step or usual or 0
            lighter = floor(round(wanted / step, 6)) * step if step else wanted
            if 0 < lighter < before and set_amount(session, exercise.id, now_, lighter):
                weights[exercise.id] = (before, lighter)
        if earlier is None:
            session.add(StrengthBreak(missed_on=missed_on, percent=percent, weights_json=json.dumps(weights)))
        else:
            earlier.percent, earlier.weights_json = percent, json.dumps(weights)
    session.flush()


def _update(session: Session, today: date) -> bool:
    """Updates the review of this week. Returns whether the plan has to follow."""
    monday = today - timedelta(days=today.weekday())
    changed = _close_earlier(session, monday)
    current = plans.newest(session, "approved")
    if current is None or monday < date.fromisoformat(current.started):
        return changed
    review = session.scalar(select(WeeklyReview).where(WeeklyReview.monday == monday.isoformat()))
    # The very first one waits for a Monday, so that nothing applies without a day to answer.
    if review is None and today != monday and session.scalars(select(WeeklyReview)).first() is None:
        return changed
    library = read_stored(session, current.library_version_id)
    if library is None or library.rules.rules.weekly_table is None:
        return changed
    inputs = plans.read_inputs(session, today, library.rules.rules, date.fromisoformat(current.started))
    is_open = today == monday
    if review is None:
        at = now()
        review = WeeklyReview(
            id=uuid7(), monday=monday.isoformat(), library_version_id=current.library_version_id,
            facts_json="{}", created_at=at, updated_at=at,
        )  # fmt: skip
        session.add(review)
        session.flush()
        first_time = True
    else:
        first_time = False
    made = _Maker(session, library, inputs, monday)
    if is_open or first_time:
        facts, changes = made.endurance()
        lifts, notes = made.strength()
        facts.text += notes
        _store(session, review, changes, is_open)
        _store_strength(session, review, lifts, made, is_open)
        content = facts.model_dump_json()
        if content != review.facts_json:
            review.facts_json, review.updated_at = content, now()
        return True
    changed = _close(session, review) or changed
    session.flush()
    made = _Maker(session, library, plans.read_inputs(session, today, library.rules.rules, inputs.started), monday)
    lifts, _ = made.strength()
    if made.recovers:
        _store_strength(session, review, lifts, made, is_open)
        return changed
    # A workout that arrives later still counts for what never asks. Nothing else moves within a week.
    known = {one.subject for one in items_of(session, review)}
    late = [one for one in lifts if one.change == "more" and one.subject not in known]
    _store_strength(session, review, late, made, is_open, only_new=True)
    return changed


def items_of(session: Session, review: WeeklyReview) -> list[WeeklyAdjustment]:
    return list(session.scalars(select(WeeklyAdjustment).where(WeeklyAdjustment.review_id == review.id)))


def _close_earlier(session: Session, monday: date) -> bool:
    earlier = session.scalars(select(WeeklyReview).where(WeeklyReview.monday < monday.isoformat())).all()
    return any([_close(session, one) for one in earlier])


def _close(session: Session, review: WeeklyReview) -> bool:
    """A change that makes the week easier applies without an answer, and a larger step doesn't (ADJ-7)."""
    changed = False
    for one in items_of(session, review):
        if one.status == "waiting":
            one.status = _unanswered(one)
            changed = True
            if one.exercise_id is not None and one.status == "automatic":
                set_amount(session, one.exercise_id, one.old_value, one.new_value)
    return changed


def _first_status(one: "_Change", is_open: bool) -> str:
    if one.stat is not None and one.stat.startswith("target_"):
        return "applied"  # A race target changes no workout, so it needs no answer (GOAL-7).
    return "waiting" if is_open else _unanswered(one)


def _unanswered(one: "WeeklyAdjustment | _Change") -> str:
    """A new FTP or pace always needs approval, also a lower one (FTP-3, TEST-6)."""
    return "not_applied" if one.change in ("more", "value") or one.stat is not None else "automatic"


def newest_stat(session: Session, name: str) -> UserStat | None:
    return max(
        session.scalars(select(UserStat).where(UserStat.name == name, UserStat.deleted.is_(False))),
        key=lambda row: (row.local_date, row.id),
        default=None,
    )


def set_stat(session: Session, review: WeeklyReview, one: WeeklyAdjustment) -> bool:
    """Saves a new value. Returns false if the user changed it since."""
    if one.stat == PHASE:
        return _set_phase(session, review, one)
    current = newest_stat(session, one.stat or "")
    if (None if current is None else current.value) != one.old_value:
        return False
    values = {"weight_unit": None, "text": None, "deleted": False, "revision_id": ""}
    row = UserStat(id=uuid7(), name=one.stat, local_date=review.monday, value=one.new_value, **values)
    session.add(row)
    server_device(session)
    save_revision(session, row, SERVER_DEVICE, None)
    session.flush()
    one.stat_id = row.id
    return True


def _set_phase(session: Session, review: WeeklyReview, one: WeeklyAdjustment) -> bool:
    """Starts a new weight phase and ends the current one the day before (WT-8). False if the phases changed since."""
    detail = json.loads(one.detail_json or "{}")
    day_before = (date.fromisoformat(review.monday) - timedelta(days=1)).isoformat()
    others = [
        row
        for row in session.scalars(select(WeightPhase).where(WeightPhase.deleted.is_(False)))
        if row.start_date <= detail["end"] and row.end_date >= review.monday
    ]
    if len(others) > 1 or any(row.start_date > review.monday for row in others):
        return False
    server_device(session)
    detail["ended"] = None
    for row in others:
        # One that began today would have no day left.
        detail["ended"] = {"id": row.id, "end": row.end_date, "removed": row.start_date == review.monday}
        if row.start_date == review.monday:
            row.deleted = True
        else:
            row.end_date = day_before
        save_revision(session, row, SERVER_DEVICE, None)
    new = WeightPhase(
        id=uuid7(), revision_id="", kind=one.zone, start_date=review.monday, end_date=detail["end"],
        weekly_change=None, weight_unit=None, deleted=False,
    )  # fmt: skip
    session.add(new)
    save_revision(session, new, SERVER_DEVICE, None)
    session.flush()
    one.stat_id, one.detail_json = new.id, json.dumps(detail)
    return True


def _drop_phase(session: Session, one: WeeklyAdjustment) -> None:
    row = None if one.stat_id is None else session.get(WeightPhase, one.stat_id)
    detail = json.loads(one.detail_json or "{}")
    ended = detail.pop("ended", None)
    one.stat_id, one.detail_json = None, json.dumps(detail)
    if row is None or row.deleted:
        return
    row.deleted = True
    save_revision(session, row, SERVER_DEVICE, None)
    before = None if ended is None else session.get(WeightPhase, ended["id"])
    if before is None:
        return
    if ended["removed"]:
        before.deleted = False
    elif not before.deleted and before.end_date == (date.fromisoformat(row.start_date) - timedelta(days=1)).isoformat():
        before.end_date = ended["end"]
    else:
        return
    save_revision(session, before, SERVER_DEVICE, None)


def drop_stat(session: Session, one: WeeklyAdjustment) -> None:
    if one.stat == PHASE:
        _drop_phase(session, one)
        return
    row = None if one.stat_id is None else session.get(UserStat, one.stat_id)
    if row is not None and not row.deleted:
        row.deleted = True
        save_revision(session, row, SERVER_DEVICE, None)
    one.stat_id = None


def _row(review: WeeklyReview, one: _Change, status: str) -> WeeklyAdjustment:
    values = {name: getattr(one, name) for name in _Change.__dataclass_fields__}
    return WeeklyAdjustment(id=uuid7(), review_id=review.id, status=status, answered_at=None, **values)


def _store(session: Session, review: WeeklyReview, changes: list[_Change], is_open: bool) -> None:
    """Saves the changes of the review. An answer stays as long as it is about the same change."""
    wanted = {one.subject: one for one in changes}
    for row in items_of(session, review):
        if row.exercise_id is not None:
            continue
        new = wanted.pop(row.subject, None)
        if new is not None and (new.change, new.after) == (row.change, row.after):
            row.reason, row.before = new.reason, new.before
            continue
        if row.stat_id is not None:
            newest = newest_stat(session, row.stat or "")
            if newest is not None and newest.id != row.stat_id:
                # The user entered another value after approving this one.
                continue
            drop_stat(session, row)
        session.delete(row)
        session.flush()
        if new is not None:
            wanted[new.subject] = new
    for one in wanted.values():
        added = _row(review, one, _first_status(one, is_open))
        if added.status != "applied" or set_stat(session, review, added):
            session.add(added)
    session.flush()


def _store_strength(
    session: Session, review: WeeklyReview, lifts: list[_Change], made: "_Maker", is_open: bool, only_new: bool = False
) -> None:
    wanted = {one.subject: one for one in lifts}
    for row in [] if only_new else items_of(session, review):
        if row.exercise_id is None:
            continue
        new = wanted.pop(row.subject, None)
        same = new is not None and (new.old_value, new.change) == (row.old_value, row.change)
        # An amount that was edited in the answer stays too.
        if (
            same and (new is None or new.new_value == row.new_value or row.status not in UNANSWERED)
        ) or row.subject in made.mine:
            continue
        if row.status in IN_EFFECT:
            set_amount(session, row.exercise_id, row.new_value, row.old_value)
        session.delete(row)
        session.flush()
        if new is not None:
            wanted[new.subject] = new
    for one in wanted.values():
        status = "applied" if one.change == "more" else "waiting" if is_open else "automatic"
        session.add(_row(review, one, status))
        if status in IN_EFFECT:
            set_amount(session, one.exercise_id, one.old_value, one.new_value)
    session.flush()


class _Maker:
    def __init__(self, session: Session, library: Library, inputs: Inputs, monday: date) -> None:
        self.session = session
        self.library = library
        self.rules = library.rules.rules
        self.inputs = inputs
        self.monday = monday
        self.started = inputs.started or monday
        others = tuple(one for one in inputs.adjustments if one.monday != monday)
        # The state without what this review changes itself. Otherwise an approved recovery week would remove its own
        # reason.
        self.weeks = SeasonWeeks(library, replace(inputs, today=monday, adjustments=others))
        self.recovers = any(one.monday == monday and one.change == "recovery" for one in inputs.adjustments)
        self.saved = sorted(
            (row for _, planned in rows(session) for row in planned), key=lambda row: (row.local_date, row.position)
        )
        self.planned = by_id(self.saved)
        self.progress = Progress(session, self.rules, inputs, monday, self.weeks, self.saved, self.planned)
        self.mine: set[str] = set()
        """The exercises that the user changed after this review did."""

    def endurance(self) -> tuple[Facts, list[_Change]]:
        week = self.monday - WEEK
        logs = logged(self.session, week, self.monday)
        facts = Facts(training_s=round(sum(map(seconds, logs))))
        judge = Judge(self.session, self.library, self.planned)
        normal = next(
            (one for one in back(week, self.started) if self.weeks.grows(one)),
            None,
        )
        similar = self.rules.similar_hr
        first = self.monday - timedelta(days=28)
        earliest = first if similar is None else min(first, week - timedelta(days=similar.values.earlier_days))
        # As far back as the last change of the FTP, because threshold rides can be weeks apart.
        ftp = self.ftp()
        stall_from = self.progress.stall_since()
        if stall_from is not None:
            earliest = min(earliest, stall_from)
        since = earliest if ftp is None else min(earliest, date.fromisoformat(ftp.local_date))
        history = [one for row in logged(self.session, since, self.monday) if (one := judge.judge(row)) is not None]
        sessions = [one for one in history if one.day >= first]
        self.signals(facts, logs, [one for one in sessions if one.day >= week], history)
        for sport in ENDURANCE:
            before, after = (
                sum(
                    _minutes(r, sport) for r in self.saved if one.isoformat() <= r.local_date < (one + WEEK).isoformat()
                )
                for one in (week, self.monday)
            )
            facts.planned_minutes[sport] = (before, after)
        facts.notable = self.progress.notable(history)
        facts.stall = self.progress.stall(history, lambda day: bool(self.facts_of(day).stall))
        paces = [*self.first_values(history), *self.easy_pace(history), *self.beside(facts)]
        if not self.weeks.grows(self.monday) or normal is None:
            return facts, paces
        restart = self.restart(normal)
        if restart is not None:
            # Everything else counts from the level it replaces.
            return facts, [restart, *paces]
        change = self.ftp_change(ftp, history, normal, len(facts.warnings))
        split = self.time_split(facts, normal)
        return facts, self.changes(facts, sessions, normal, change) + split + paces

    def facts_of(self, monday: date) -> "Facts":
        """The facts of an earlier review. Empty if there was none."""
        row = self.session.scalar(select(WeeklyReview).where(WeeklyReview.monday == monday.isoformat()))
        return Facts() if row is None else Facts.model_validate_json(row.facts_json)

    def beside(self, facts: Facts) -> list[_Change]:
        """The weight phase and the race targets. They change no workout, so they are offered in an easier week too."""
        facts.weight = self.progress.weight_trend()
        result = []
        phase = self.progress.new_phase(facts.warnings, [self.facts_of(self.monday - WEEK).warnings])
        if phase is not None:
            result.append(
                _Change(
                    PHASE,
                    "all",
                    phase.kind,
                    "value",
                    "Weight phase",
                    phase.before,
                    phase.after,
                    phase.reason,
                    stat=PHASE,
                    detail_json=json.dumps({"end": phase.end.isoformat()}),
                )  # fmt: skip
            )
        for one in self.progress.targets(self.values):
            name = f"target_{one.sport}_s"
            result.append(
                _Change(
                    f"stat:{name}",
                    one.sport,
                    "",
                    "value",
                    f"Race target, {one.sport}",
                    clock(one.old_s),
                    clock(one.new_s),
                    one.reason,
                    old_value=one.old_s,
                    new_value=one.new_s,
                    stat=name,
                )  # fmt: skip
            )
        return result

    # --- Time ---

    def restart(self, normal: date) -> _Change | None:
        """Far less training than planned in 2 normal weeks in a row, without a break that already changed the plan
        (P42)."""
        if self.rules.breaks is None:
            return None
        rule = self.rules.breaks.values.restart
        weeks = [normal]
        while len(weeks) < rule.weeks:
            before = next((one for one in back(weeks[-1] - WEEK, self.started) if self.weeks.grows(one)), None)
            if before is None:
                return None
            weeks.append(before)
        if weeks[-1] < self.started:
            return None
        end = normal + WEEK
        if any(one.missed < end and one.back > weeks[-1] and one.days > FEW_DAYS for one in self.inputs.aways):
            return None
        if any(
            one.change == "restart" and one.monday > weeks[-1]
            for one in self.inputs.adjustments
            if one.monday < self.monday
        ):
            return None
        planned_all, done_all = 0.0, 0.0
        done = dict.fromkeys(ENDURANCE, 0.0)
        longest = dict.fromkeys(ENDURANCE, 0.0)
        for week in weeks:
            planned = sum(
                _minutes(row, "all")
                for row in self.saved
                if week.isoformat() <= row.local_date < (week + WEEK).isoformat()
            )
            real = 0.0
            for row in logged(self.session, week, week + WEEK):
                sport = "bike" if row.sport in ("indoor_bike", "outdoor_bike") else row.sport
                if sport in done:
                    minutes = seconds(row) / 60
                    real += minutes
                    done[sport] += minutes / len(weeks)
                    longest[sport] = max(longest[sport], minutes)
            if not planned or 100 * real / planned >= rule.below_percent:
                return None
            planned_all += planned / len(weeks)
            done_all += real / len(weeks)
        detail = {sport: round(minutes, 1) for sport, minutes in done.items()}
        detail |= {"long_ride": round(longest["bike"], 1), "long_run": round(longest["run"], 1)}
        return _Change(
            "all:restart", "all", "restart", "restart", "Training time",
            f"{time_text(60 * round(planned_all))} a week",
            f"Restart from the {time_text(60 * round(done_all))} a week you did",
            f"You did less than {rule.below_percent:g}% of the planned time in {rule.weeks} normal weeks.",
            detail_json=json.dumps(detail),
        )  # fmt: skip

    def time_split(self, facts: Facts, normal: date) -> list[_Change]:
        """Moves time between the sports, every 4 weeks and after a test (P35). It never applies without an answer."""
        rule = self.rules.time_shift
        if rule is None or self.rules.signals is None or not self.time_is_due(rule.values.every_weeks):
            return []
        facts.time_checked = True
        ranking = estimate.estimate(self.session, self.rules, self.monday).ranking
        if len(ranking) < len(ENDURANCE) or len(facts.warnings) >= self.rules.signals.values.warnings.no_extra:
            return []
        first, last = ranking[0], ranking[-1]
        if first.saved_s / first.weekly_s < (1 + rule.values.lead_percent / 100) * last.saved_s / last.weekly_s:
            return []
        if first.sport == "run" and self.is_injured():
            return []
        end = (normal + WEEK).isoformat()
        weekly = {
            sport: sum(_minutes(row, sport) for row in self.saved if normal.isoformat() <= row.local_date < end)
            for sport in (first.sport, last.sport)
        }
        moved = floor(min(weekly[last.sport] * rule.values.moved_percent / 100, rule.values.max_minutes))
        if moved < 1:
            return []
        change = Adjustment(
            self.monday, first.sport, "time", "value",
            ((first.sport, float(moved)), (last.sport, float(-moved))),
        )  # fmt: skip
        if not self.moves(change):
            return []
        names = {"swim": "swimming", "bike": "cycling", "run": "running"}

        def text(more: int) -> str:
            gains, gives = (
                time_text(60 * round(weekly[one.sport] + way * more)) for one, way in ((first, 1), (last, -1))
            )
            return f"{names[first.sport].capitalize()} {gains}, {names[last.sport]} {gives} a week"

        return [
            _Change(
                "time",
                first.sport,
                "time",
                "value",
                "Time split",
                text(0),
                text(moved),
                f"An hour of {names[first.sport]} saves the most race time now, and an hour of {names[last.sport]} "
                "the least. It moves step by step, within the weekly limits.",
                detail_json=json.dumps(dict(change.detail)),
            )  # fmt: skip
        ]

    def moves(self, change: Adjustment) -> bool:
        """Whether the plan would differ: not if the sport is already as far from its milestones as allowed."""
        others = tuple(one for one in self.inputs.adjustments if one.monday != self.monday)
        inputs = replace(self.inputs, today=self.monday, adjustments=others)
        new = plan(self.library, replace(inputs, adjustments=(*others, change)))
        return new.workouts != plan(self.library, inputs).workouts

    def time_is_due(self, every: int) -> bool:
        if self.monday - every * WEEK < self.started:
            return False
        since = (self.monday - (every - 1) * WEEK).isoformat()
        recent = self.session.scalars(
            select(WeeklyReview).where(WeeklyReview.monday >= since, WeeklyReview.monday < self.monday.isoformat())
        )
        if not any(Facts.model_validate_json(row.facts_json).time_checked for row in recent):
            return True
        # A test whose result was accepted (TIME-5).
        tested = ("ftp", "threshold_run_pace_s_per_mi", "threshold_swim_pace_s_per_100yd")
        week = (self.monday - WEEK).isoformat()
        suggested = fitness.suggested(self.session)
        return any(
            row.id not in suggested
            for row in self.session.scalars(
                select(UserStat).where(
                    UserStat.deleted.is_(False), UserStat.name.in_(tested),
                    UserStat.local_date >= week, UserStat.local_date < self.monday.isoformat(),
                )
            )
        )  # fmt: skip

    # --- FTP and easy pace ---

    def values(self, name: str) -> list[UserStat]:
        """Without what this review changed itself, like [weeks]."""
        query = (
            select(WeeklyAdjustment.stat_id)
            .join(WeeklyReview, WeeklyReview.id == WeeklyAdjustment.review_id)
            .where(WeeklyReview.monday == self.monday.isoformat(), WeeklyAdjustment.stat_id.is_not(None))
        )
        own = [one for one in self.session.scalars(query) if one is not None]
        return fitness.history(self.session, name, self.monday, without=own)

    def ftp(self) -> UserStat | None:
        """The entry that last changed it. A later one with the same value starts nothing again."""
        found = None
        for row in self.values(fitness.FTP):
            if found is None or row.value != found.value:
                found = row
        return found

    def ftp_change(self, ftp: UserStat | None, sessions: list[Rated], normal: date, warnings: int) -> _Change | None:
        """A new FTP, only from rides on the trainer (FTP-1 to FTP-3, P39, BIKE-3)."""
        rule, table = self.rules.ftp_steps, self.rules.weekly_table
        if rule is None or table is None or ftp is None or ftp.value is None:
            return None
        rides = [
            fitness.HardRide(
                one.day,
                one.row.status == "completed"
                and not one.cut
                and one.difference is not None
                and one.difference < -table.values.difference,
                one.cut,
            )
            for one in sessions
            if one.row.sport == "indoor_bike"
            and one.zone in ("threshold", "vo2max")
            and one.day >= date.fromisoformat(ftp.local_date)
        ]
        new = fitness.new_ftp(rule.values, ftp.value, rides)
        # Without a new hard ride there is no new reason for a change.
        if new is None or rides[-1].day < normal:
            return None
        is_up = new > ftp.value
        if is_up and self.rules.signals is not None and warnings >= self.rules.signals.values.warnings.no_extra:
            return None
        if is_up:
            reason = (
                f"Your last {rule.values.easier_rides} threshold or VO2 max rides felt easier than expected. "
                "Hard rides restart near the watts you finished last."
            )
        else:
            reason = f"{rule.values.failed_rides} threshold or VO2 max rides in a row were too hard."
        return _Change(
            "stat:ftp", "bike", "", "more" if is_up else "less", "FTP", f"{ftp.value:g} W", f"{new} W", reason,
            old_value=ftp.value, new_value=new, stat=fitness.FTP,
        )  # fmt: skip

    def first_values(self, sessions: list[Rated], only: str | None = None) -> list[_Change]:
        """What the first weeks say about the FTP and the easy pace (CAL-26). It is offered on two Mondays, while there
        is no value."""
        new_here, settling = self.inputs.settling, self.rules.settling_in
        if new_here is None or settling is None or not new_here.until <= self.monday <= new_here.until + WEEK:
            return []
        rule, found = settling.values, []

        def offer(sport: str, name: str, stat: str, text: str, value: float, reason: str) -> None:
            found.append(
                _Change(
                    f"stat:{'easy_pace' if sport == 'run' else stat}",
                    sport,
                    "",
                    "value",
                    name,
                    "not entered",
                    text,
                    reason,
                    old_value=None,
                    new_value=value,
                    stat=stat,
                )  # fmt: skip
            )

        def is_open(sport: str, stat: str) -> bool:
            return sport in new_here.sports and only in (None, sport) and not self.values(stat)

        if is_open("bike", fitness.FTP) and (ftp := first_ftp(self.session, rule, sessions, new_here)) is not None:
            reason = (
                f"Your strongest easy ride of the first weeks was at {ftp[1]} W. This counts it as "
                f"{rule.ftp_from_percent:g}% of your FTP, so the estimate is careful. A test will be more exact."
            )
            offer("bike", "FTP", fitness.FTP, f"{ftp[0]} W", ftp[0], reason)
        if is_open("run", fitness.EASY_PACE) and (slowest := first_pace(rule, sessions, new_here)) is not None:
            text = _pace_text(slowest, units(self.session))
            reason = "The slowest of your easy runs in the first weeks that didn't feel harder than expected."
            offer("run", "Easy run pace", fitness.EASY_PACE, text, slowest, reason)
        return found

    def easy_pace(self, sessions: list[Rated]) -> list[_Change]:
        """A new easy run pace (TEST-6, P40). It is offered in an easier week too, because it changes no workout."""
        values = self.values(fitness.EASY_PACE)
        if self.rules.easy_run_pace is None or (values and values[-1].value is None):
            return []
        new_here = self.inputs.settling
        if (
            not values
            and new_here is not None
            and "run" in new_here.sports
            and (self.monday < new_here.until or self.first_values(sessions, only="run"))
        ):
            return []
        # Without an easy run pace, the first one is offered from the same runs (P55).
        rule, old = self.rules.easy_run_pace.values, values[-1].value if values else None
        first = self.monday - timedelta(days=rule.days)
        paces = [
            found
            for one in sessions
            if one.day >= first and one.sport == "run" and one.zone == "easy" and not one.brick
            if (found := pace(one.row)) is not None
        ]
        new = round(average(paces) or 0)
        if len(paces) < rule.least_runs or (old is not None and abs(new - old) < rule.least_difference_s_per_mi):
            return []
        reason = f"The average of your {len(paces)} easy runs in the last {rule.days} days."
        return [
            _Change(
                "stat:easy_pace",
                "run",
                "",
                "value",
                "Easy run pace",
                "not entered" if old is None else _pace_text(old, units(self.session)),
                _pace_text(new, units(self.session)),
                reason,
                old_value=old,
                new_value=new,
                stat=fitness.EASY_PACE,
            )  # fmt: skip
        ]

    def heart_rate(self, sessions: list[Rated]) -> _Signal | None:
        """The warning signs from the heart rate (P34, P38). Each sport is compared only with itself, because the heart
        rate is normally lower on the bike (TEST-7)."""
        if self.rules.signals is None or self.rules.similar_hr is None:
            return None
        rule = self.rules.similar_hr.values
        week = self.monday - WEEK
        first = week - timedelta(days=rule.earlier_days)
        recent = [one for one in sessions if one.day >= first]
        changes = {}
        for sport, kind in (("run", "run"), ("ride", "indoor_bike")):
            change = fitness.hr_change(rule, sport, efforts(self.session, recent, kind), week)
            if change is not None:
                changes[f"{sport}s"] = change
        high = [name for name, one in changes.items() if one >= self.rules.signals.values.easy_hr_percent_above_28_days]
        if high:
            return _Signal("heart_rate", f"Your heart rate in easy {and_text(high)} was much higher than usual.")
        return _Signal(None, "heart rate") if changes else None

    # --- The weekly table ---

    def changes(self, facts: Facts, sessions: list[Rated], normal: date, ftp: _Change | None) -> list[_Change]:
        rule = self.rules.signals
        effect = _Effect(self.library, self.inputs, self.monday, self.saved, normal)
        found = _from_table(self.rules, sessions, normal, normal + WEEK)
        new_here = self.inputs.settling
        if new_here is not None and self.monday < new_here.until:
            # The first weeks already adapt after each workout (CAL-26).
            found = {key: one for key, one in found.items() if key[0] not in new_here.sports}
        if ftp is not None and ftp.change == "more":
            # Never both a new FTP and a larger step for the same rides.
            found = {key: one for key, one in found.items() if key[0] != "bike" or key[1] == "easy" or one[0] != "more"}
        count = len(facts.warnings)
        if rule is not None:
            limits = rule.values.warnings
            again = limits.recovery_week_after_weeks_of_hold
            if count >= limits.no_extra:
                found = {key: one for key, one in found.items() if one[0] != "more"}
            if count >= limits.hold_all:
                # The whole sport repeats its level, so only decreases are still of interest.
                found = {key: one for key, one in found.items() if one[0] == "less"}
                if self.held_before(limits.hold_all, again - 1):
                    reason = f"{limits.hold_all} or more warning signs, {again} weeks in a row."
                    found = {("all", "all"): ("recovery", reason)}
                else:
                    found["all", "all"] = "same", f"{count} warning signs last week."
        result = [ftp] if ftp is not None else []
        for (sport, zone), (change, reason) in found.items():
            if change == "more" and sport == "run" and self.is_injured():
                continue
            texts = effect.of(Adjustment(self.monday, sport, zone, change))
            if texts is None:
                continue
            title = f"{SPORT[sport]}, {ZONE[zone]}" if zone in ZONE else f"{SPORT[sport]}, weekly time"
            if change == "recovery":
                title = "Recovery week"
            result.append(_Change(f"{sport}:{zone}", sport, zone, change, title, *texts, reason))
        # The most careful first, as on the page.
        order = ("recovery", "less", "same", "more")
        return sorted(result, key=lambda one: (order.index(one.change), one.subject))

    def held_before(self, least: int, weeks: int) -> bool:
        for number in range(1, weeks + 1):
            day = (self.monday - number * WEEK).isoformat()
            row = self.session.scalar(select(WeeklyReview).where(WeeklyReview.monday == day))
            if row is None or len(Facts.model_validate_json(row.facts_json).warnings) < least:
                return False
        return True

    def is_injured(self) -> bool:
        """The injury counts until its rating was low enough for a week (PAIN-4). Rules from before version 1.15.0 only
        know the last rating."""
        if self.rules.injury is not None:
            found = spans(self.inputs.health, self.rules.injury.values)
            return any(one.covers("growth", "run", self.monday - WEEK, self.monday + WEEK) for one in found)
        rule = self.rules.time_shift
        limit = 0 if rule is None else rule.values.run_max_injury
        query = select(InjuryIllness).where(
            InjuryIllness.deleted.is_(False),
            InjuryIllness.kind == "injury",
            InjuryIllness.start_date < self.monday.isoformat(),
        )
        week = (self.monday - WEEK).isoformat()
        return any(
            (row.severity or 0) > limit and (row.end_date is None or row.end_date >= week)
            for row in self.session.scalars(query)
        )

    def signals(self, facts: Facts, logs: list[CompletedWorkout], sessions: list[Rated], history: list[Rated]) -> None:
        if self.rules.signals is None:
            return
        rule = self.rules.signals.values
        found: list[_Signal | None] = []
        hard = []
        for sport in ENDURANCE:
            mean = average(one.difference for one in sessions if one.sport == sport and one.difference is not None)
            if mean is not None and mean > rule.rpe_above_expected:
                hard.append({"swim": "swims", "bike": "rides", "run": "runs"}[sport])
        if hard:
            found.append(_Signal("rpe", f"Your {and_text(hard)} felt harder than expected."))
        found += [
            _recovery_signal(self.session, rule, self.monday),
            self.heart_rate(history),
            self.failed_lifts(),
            _weight_signal(self.session, rule, self.monday),
        ]
        if self.monday - WEEK >= self.started:
            found.append(_time_signal(self.session, rule, self.monday, logs, self.planned))
        usual = [one.text for one in found if one is not None and one.warning is None]
        facts.warnings = [one.warning for one in found if one is not None and one.warning is not None]
        facts.text = [one.text for one in found if one is not None and one.warning is not None]
        for away in self.inputs.aways:
            if self.monday - WEEK <= away.back < self.monday and away.days > FEW_DAYS:
                facts.text.append(f"You are back to {DOING[away.sport]} after {away.days} days.")
        if self.is_injured():
            facts.text.append("Running doesn't increase until your injury was at 2/10 or less for a week.")
        if usual:
            text = and_text(usual)
            verb = "was in its" if len(usual) == 1 else "were in their"
            facts.text.append(f"Your {text} {verb} usual range.")
        if not facts.warnings:
            facts.text.append("There are no warning signs.")
        elif not self.weeks.grows(self.monday):
            pass
        elif len(facts.warnings) >= rule.warnings.hold_all:
            facts.text.append("With that many warning signs, nothing should increase this week.")
        elif len(facts.warnings) >= rule.warnings.no_extra:
            facts.text.append(f"With {len(facts.warnings)} warning signs, nothing takes a larger step than planned.")
        if not self.weeks.grows(self.monday):
            facts.text.append("This is an easier week, so the plan stays as it is.")

    # --- Strength ---

    def decisions(self) -> list[tuple[Exercise, Target, Decision]]:
        if self.rules.strength is None:
            return []
        rule = self.rules.strength.values
        weeks = strength_weeks(self.session, self.monday, self.weeks.grows)
        returned = _returned(weeks, self.saved, self.weeks.grows)
        applied = {
            one.exercise_id: one
            for one in self.session.scalars(
                select(WeeklyAdjustment)
                .join(WeeklyReview, WeeklyReview.id == WeeklyAdjustment.review_id)
                .where(WeeklyReview.monday == self.monday.isoformat(), WeeklyAdjustment.exercise_id.is_not(None))
            )
        }
        result = []
        query = select(Exercise).where(Exercise.deleted.is_(False)).order_by(Exercise.name, Exercise.id)
        for row in self.session.scalars(query):
            earlier = applied.get(row.id)
            amount = None
            if earlier is not None:
                expected = earlier.new_value if earlier.status in IN_EFFECT else earlier.old_value
                if getattr(row, FIELD[row.kind]) != expected:
                    self.mine.add(earlier.subject)
                    continue
                amount = earlier.old_value
            target = target_of(row, amount)
            result.append((row, target, decide(target, weeks, rule, returned)))
        return result

    def strength(self) -> tuple[list[_Change], list[str]]:
        """Changes of the strength exercises (STR-14). In a recovery week the weights stay (STR-8), and the week before
        it is judged after it."""
        decisions = self.decisions()
        often = [row.name for row, _, one in decisions if one.skipped_often]
        notes = [f"You often skip {and_text(often)}. Consider fewer sets or fewer exercises."] if often else []
        if self.recovers or not self.weeks.grows(self.monday):
            return [], notes
        result = []
        for row, target, decision in decisions:
            old, new = target.amount, None if decision.new is None else decision.new.amount
            if old is None or new is None:
                continue
            result.append(
                _Change(
                    f"strength:{row.id}",
                    "strength",
                    "",
                    "more" if new > old else "less",
                    f"Strength, {row.name}",
                    amount_text(target, old),
                    amount_text(target, new),
                    _why(decision, target, self.rules),
                    row.id,
                    old,
                    new,
                )  # fmt: skip
            )
        return result, notes

    def failed_lifts(self) -> _Signal | None:
        """The warning sign from failed strength exercises. A skipped one counts as failed (STR-16)."""
        assert self.rules.signals is not None
        if not self.weeks.grows(self.monday - WEEK):
            return None
        week = [
            one
            for one in strength_weeks(self.session, self.monday, self.weeks.grows)
            if one.monday == self.monday - WEEK
        ]
        if not week or self.rules.strength is None:
            return None
        rule = self.rules.strength.values
        exercises = self.session.scalars(select(Exercise).where(Exercise.deleted.is_(False)))
        results = [decide(target_of(row, None), week, rule).result for row in exercises]
        judged = [one for one in results if one is not None]
        if (
            judged
            and 100 * sum(one.is_failed for one in judged) / len(judged)
            >= self.rules.signals.values.failed_exercises_percent
        ):
            return _Signal("strength", "Half or more of your strength exercises failed.")
        return None


def _pace_text(per_mile: float, shown: Units) -> str:
    return f"{clock(shown.run_pace(per_mile))}{shown.per_long}"
