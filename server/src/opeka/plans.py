"""Keeps the saved plan in step with what I entered (CAL-1, LIB-7, SYS-5)."""

import json
import logging
from collections.abc import Callable
from dataclasses import asdict, dataclass, replace
from datetime import date, datetime, timedelta
from typing import Any

from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka import absence, fitness
from opeka.backup import HOME
from opeka.clock import now
from opeka.config import Config
from opeka.database import current_revision, newest_revision, open_engine
from opeka.errors import Refused
from opeka.ids import uuid7
from opeka.library import ActiveLibrary, read_stored
from opeka.planner import ENDURANCE, SPORTS, Adjustment, CannotPlan, Inputs, Plan, Planned, Race, Week, plan
from opeka.records import COMPLETED_WORKOUT, EXERCISE, RACE, USER_STAT
from opeka.storage import check_markers, server_lock
from opeka.tables import (
    CompletedWorkout,
    Exercise,
    PlannedWorkout,
    PlanVersion,
    UserStat,
    WeeklyAdjustment,
    WeeklyReview,
)
from opeka.tables import Race as RaceRow

log = logging.getLogger("opeka")

PLANNED_FROM = frozenset({RACE, USER_STAT, EXERCISE, COMPLETED_WORKOUT})
"""A change to one of these can change the plan."""
AVAILABLE = {
    "available_weekday_morning_s": (False, "morning"),
    "available_weekday_evening_s": (False, "evening"),
    "available_weekend_morning_s": (True, "morning"),
    "available_weekend_evening_s": (True, "evening"),
}
PLANNER = 3
"""Raise it when the planner would make another plan from the same input. Then the server makes a new one."""
NEEDED = {"ftp": "your FTP", "easy_run_pace_s_per_mi": "your easy run pace", "pool_pace_s_per_100yd": "your pool pace"}


class Missing(Exception):
    """What I still have to enter, in plain words."""

    def __init__(self, items: list[str]) -> None:
        self.items = items
        super().__init__(", ".join(items))


def home_today() -> date:
    return datetime.now(HOME).date()


def next_monday(today: date) -> date:
    return today + timedelta(days=-today.weekday() % 7)


def _logged(session: Session, monday: date) -> Week:
    """CAL-12: what I did in the week from this Monday."""
    done: dict[str, list[float]] = {sport: [] for sport in SPORTS}
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.local_date >= monday.isoformat(),
        CompletedWorkout.local_date < (monday + timedelta(weeks=1)).isoformat(),
    )
    for row in session.scalars(query):
        seconds = row.duration_s if row.workout_ms is None else row.workout_ms / 1000
        sport = "bike" if row.sport in ("indoor_bike", "outdoor_bike") else row.sport
        if seconds:
            done[sport].append(seconds / 60)
    return Week(
        {sport: len(minutes) for sport, minutes in done.items()},
        {sport: sum(minutes) for sport, minutes in done.items()},
        {sport: max(minutes, default=0.0) for sport, minutes in done.items()},
    )


def read_inputs(session: Session, today: date, started: date | None = None) -> Inputs:
    """[started] is the Monday the season's plan began, once there is one."""
    missing = []
    stats: dict[str, UserStat] = {}
    entered = select(UserStat).where(UserStat.deleted.is_(False), UserStat.local_date <= today.isoformat())
    for row in sorted(session.scalars(entered), key=lambda row: (row.local_date, row.id)):
        stats[row.name] = row
    races = tuple(
        Race(row.name, date.fromisoformat(row.local_date), row.priority)
        for row in session.scalars(
            select(RaceRow).where(RaceRow.deleted.is_(False)).order_by(RaceRow.local_date, RaceRow.id)
        )
    )
    if not [race for race in races if race.priority == "a" and race.day >= today]:
        missing.append("your A race")
    if not AVAILABLE.keys() <= stats.keys():
        missing.append("your time to train, all four values")
    missing += [text for name, text in NEEDED.items() if name not in stats]

    started = started or next_monday(today)
    before = _logged(session, started - timedelta(weeks=1))
    if not any(before.sessions[sport] for sport in ENDURANCE):
        missing.append("a logged swim, ride or run in the week before the plan starts")
    if missing:
        raise Missing(missing)
    return Inputs(
        # Until the first Monday, every new log can still change where the plan starts.
        today=max(today, started),
        races=races,
        available={key: (stats[name].value or 0) / 60 for name, key in AVAILABLE.items()},  # type: ignore[misc]
        before=before,
        started=started,
        pool_pace_s=stats["pool_pace_s_per_100yd"].value or 0,
        ftp_tested=_ftp_tested(session, today),
        strength_minutes=_strength_minutes(session),
        adjustments=_adjustments(session, started),
        rises=fitness.rises(session, started, today),
        health=absence.health(session, started, today),
        aways=absence.aways(session, started, today),
    )


def _ftp_tested(session: Session, today: date) -> date | None:
    """An FTP from a review is no test, so the next one stays where it is (FTP-3)."""
    rows = fitness.history(session, fitness.FTP, today, without=fitness.suggested(session))
    return date.fromisoformat(rows[-1].local_date) if rows else None


def _adjustments(session: Session, started: date) -> tuple[Adjustment, ...]:
    """What applies from the weekly reviews of this season, with or without my answer (ADJ-7)."""
    query = (
        select(WeeklyReview.monday, WeeklyAdjustment)
        .join(WeeklyAdjustment, WeeklyAdjustment.review_id == WeeklyReview.id)
        .where(
            WeeklyAdjustment.exercise_id.is_(None),
            WeeklyAdjustment.stat.is_(None),
            WeeklyAdjustment.status.in_(("approved", "automatic")),
            WeeklyReview.monday >= started.isoformat(),
        )
        .order_by(WeeklyReview.monday, WeeklyAdjustment.subject)
    )
    return tuple(
        Adjustment(
            date.fromisoformat(monday),
            one.sport,
            one.zone,
            one.change,
            tuple((name, float(minutes)) for name, minutes in sorted(json.loads(one.detail_json or "{}").items())),
        )
        for monday, one in session.execute(query)
    )


def _strength_minutes(session: Session) -> dict[str, float]:
    """STR-17: 30 seconds per set, 2 minutes of rest between sets, and 1 more minute between exercises."""
    result = {}
    exercises = session.scalars(select(Exercise).where(Exercise.deleted.is_(False))).all()
    for name in ("lower", "upper_a", "upper_b"):
        sets = [one.sets for one in exercises if getattr(one, f"{name}_position") is not None]
        if sets:
            result[name] = sum(sets) * 0.5 + (sum(sets) - 1) * 2 + (len(sets) - 1)
    return result


def _fingerprint(inputs: Inputs) -> str:
    """Not the day: a plan reaches to the race, so a new day needs no new one."""
    values: dict[str, Any] = asdict(replace(inputs, today=date.min, started=None))
    values["planner"] = PLANNER
    for name in ("adjustments", "rises", "health", "aways"):
        if not values[name]:
            del values[name]
    values["available"] = sorted([*key, minutes] for key, minutes in values["available"].items())
    return json.dumps(values, default=str, sort_keys=True)


@dataclass(frozen=True)
class Saved:
    version: PlanVersion
    workouts: list[PlannedWorkout]


def newest(session: Session, status: str) -> PlanVersion | None:
    query = select(PlanVersion).where(PlanVersion.status == status).order_by(PlanVersion.seq.desc()).limit(1)
    return session.scalar(query)


def saved(session: Session, version: PlanVersion) -> Saved:
    query = select(PlannedWorkout).where(PlannedWorkout.plan_version_id == version.id).order_by(PlannedWorkout.position)
    return Saved(version, list(session.scalars(query)))


def refresh(engine: Engine, active: ActiveLibrary | None, today: date | None = None) -> None:
    """Makes a new plan if something it depends on changed. Logging and sync work even if this fails."""
    if active is None:
        return
    try:
        with Session(engine) as session, session.begin():
            _refresh(session, active, today or home_today())
    except (Missing, CannotPlan):
        # Not an error, and what is missing is personal enough to stay out of the log. The command shows it.
        log.info("The plan was not updated: something has to be entered first.")
    except Exception as error:
        log.error("The plan could not be updated: %s", type(error).__name__)


def _refresh(session: Session, active: ActiveLibrary, today: date) -> None:
    current = newest(session, "approved")
    started = None if current is None else date.fromisoformat(current.started)
    if current is not None and date.fromisoformat(current.a_race_date) < today:
        raise CannotPlan("The rules for the season after an A race are not approved yet (CAL-17, CAL-18).")
    inputs = read_inputs(session, today, started)
    if current is None:
        _save(session, active, inputs, "approved")
        return

    used = current.library_version_id
    library = active.content if used == active.id else read_stored(session, used)
    if library is not None and current.inputs_json != _fingerprint(inputs):
        current = _save(session, ActiveLibrary(used, library), inputs, "approved")
    if current.library_version_id == active.id:
        _drop_proposals(session)
        return

    # LIB-7: new files change the plan only after I approved it.
    new = plan(active.content, inputs)
    if _same(new.workouts, _from(saved(session, current).workouts, inputs.today)):
        _drop_proposals(session)
        _save(session, active, inputs, "approved", new)
        return
    proposal = newest(session, "proposed")
    if proposal is None or (proposal.library_version_id, proposal.inputs_json) != (active.id, _fingerprint(inputs)):
        _drop_proposals(session)
        _save(session, active, inputs, "proposed", new)


def _drop_proposals(session: Session) -> None:
    for old in session.scalars(select(PlanVersion).where(PlanVersion.status == "proposed")):
        old.status = "replaced"


def _save(
    session: Session, library: ActiveLibrary, inputs: Inputs, status: str, made: Plan | None = None
) -> PlanVersion:
    made = made or plan(library.content, inputs)
    a_race = next(race.day for race in inputs.races if race.priority == "a" and race.day >= inputs.today)
    version = PlanVersion(
        id=uuid7(),
        created_at=now(),
        status=status,
        first_day=inputs.today.isoformat(),
        started=(inputs.started or inputs.today).isoformat(),
        a_race_date=a_race.isoformat(),
        library_version_id=library.id,
        inputs_json=_fingerprint(inputs),
        notes_json=json.dumps(made.notes),
    )
    session.add(version)
    session.flush()
    session.add_all(
        PlannedWorkout(id=uuid7(), plan_version_id=version.id, position=position, **_row(one))
        for position, one in enumerate(made.workouts)
    )
    session.flush()
    log.info("A new plan was made: %s", status)
    return version


def _row(one: Planned) -> dict[str, Any]:
    return {
        "local_date": one.day.isoformat(),
        "week": one.week,
        "part": one.part,
        "sport": one.sport,
        "workout": one.workout,
        "minutes": one.minutes,
        "hard": one.hard,
        "test": one.test,
        "place": one.place,
        "half_sets": one.half_sets,
        "fewer_sets": one.fewer_sets,
        "slower_percent": one.slower_percent,
        "note": one.note,
        "steps_json": json.dumps(one.steps),
    }


def _from(workouts: list[PlannedWorkout], day: date) -> list[PlannedWorkout]:
    return [one for one in workouts if one.local_date >= day.isoformat()]


def _same(new: list[Planned], old: list[PlannedWorkout]) -> bool:
    rows = [_row(one) for one in new]
    return rows == [{name: getattr(one, name) for name in rows[0]} for one in old] if rows else not old


# --- The command on the NAS ---


def show(config: Config, say: Callable[[str], None]) -> None:
    """It only reads, so the server can keep running."""
    check_markers(config)
    if not config.database.is_file():
        raise Refused(f"There is no database at {config.database}.")
    engine = open_engine(config.database, read_only=True)
    try:
        if current_revision(engine) != newest_revision():
            raise Refused("The database has a different version than this command. Start the updated server first.")
        with Session(engine) as session:
            _show(session, home_today(), say)
    finally:
        engine.dispose()


def _show(session: Session, today: date, say: Callable[[str], None]) -> None:
    current = newest(session, "approved")
    try:
        read_inputs(session, today, None if current is None else date.fromisoformat(current.started))
    except Missing as missing:
        say("Still to enter in the app: " + "; ".join(missing.items) + ".")
    if current is None:
        say("There is no plan yet.")
        return
    plan_now = saved(session, current)
    say(f"Plan of {current.first_day}, up to the A race on {current.a_race_date}.")
    _show_weeks(_from(plan_now.workouts, today), say)
    for note in json.loads(current.notes_json):
        say(f"Note: {note}")
    proposal = newest(session, "proposed")
    if proposal is not None:
        old = {_line(one) for one in _from(plan_now.workouts, today)}
        new = {_line(one) for one in _from(saved(session, proposal).workouts, today)}
        say("New library files would change the plan. To accept: stop the server and run plan --approve.")
        for line in sorted(old ^ new):
            say(f"{'+' if line in new else '-'} {line}")


def _line(one: PlannedWorkout) -> str:
    length = "" if one.sport == "race" else f", {one.minutes} min"
    extra = "".join([", hard" if one.hard else "", ", half the sets" if one.half_sets else ""])
    place = f", {one.place.replace('_', ' ')}" if one.place in ("outdoor", "open_water") else ""
    return f"{one.local_date} {one.part}: {one.sport}, {one.workout}{length}{extra}{place}"


def _show_weeks(workouts: list[PlannedWorkout], say: Callable[[str], None]) -> None:
    for week in sorted({one.week for one in workouts}):
        here = [one for one in workouts if one.week == week]
        say(f"\nWeek {week}: {sum(one.minutes for one in here) / 60:.1f} hours")
        for one in here:
            say(f"  {date.fromisoformat(one.local_date):%a} {_line(one)}")


def approve(config: Config) -> None:
    check_markers(config)
    with server_lock(config):
        engine = open_engine(config.database)
        try:
            with Session(engine) as session, session.begin():
                proposal = newest(session, "proposed")
                if proposal is None:
                    raise Refused("There is no changed plan to approve.")
                proposal.status = "approved"
        finally:
            engine.dispose()
