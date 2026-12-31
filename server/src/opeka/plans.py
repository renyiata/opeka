"""Keeps the saved plan in step with the user's values and logs (CAL-1, LIB-7, SYS-5)."""

import json
import logging
from collections.abc import Callable
from dataclasses import asdict, dataclass, replace
from datetime import date, datetime, timedelta
from typing import Any

from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka import absence, fitness
from opeka.clock import home, is_southern, now, set_home
from opeka.config import Config
from opeka.database import current_revision, newest_revision, open_engine
from opeka.errors import Refused
from opeka.ids import uuid7
from opeka.library import ActiveLibrary, read_stored
from opeka.planner import ENDURANCE, SPORTS, Adjustment, After, CannotPlan, Inputs, Planned, Race, Week
from opeka.records import COMPLETED_WORKOUT, EXERCISE, RACE, USER_STAT
from opeka.rules import Rules
from opeka.shape import (
    Distance,
    FirstWeek,
    Goal,
    distance_of,
    first_week,
    goal_of,
    is_close,
    last_week_from,
    shape,
    until,
)
from opeka.storage import check_markers, server_lock
from opeka.tables import (
    CompletedWorkout,
    Exercise,
    LibraryVersion,
    PlannedWorkout,
    PlanVersion,
    UserStat,
    WeeklyAdjustment,
    WeeklyReview,
)
from opeka.tables import Race as RaceRow
from opeka.year import Part, Year, plan_year

log = logging.getLogger("opeka")

PLANNED_FROM = frozenset({RACE, USER_STAT, EXERCISE, COMPLETED_WORKOUT})
"""A change to one of these can change the plan."""
AVAILABLE = {
    "available_weekday_morning_s": (False, "morning"),
    "available_weekday_evening_s": (False, "evening"),
    "available_weekend_morning_s": (True, "morning"),
    "available_weekend_evening_s": (True, "evening"),
}
YARD_M = 0.9144
PLANNER = 5
"""Raise this when the planner would make another plan from the same input. The server then makes a new one."""


class Missing(Exception):
    """What the user still has to enter, in plain words."""

    def __init__(self, items: list[str]) -> None:
        self.items = items
        super().__init__(", ".join(items))


def home_today() -> date:
    return datetime.now(home()).date()


def next_monday(today: date) -> date:
    return today + timedelta(days=-today.weekday() % 7)


def _logged(session: Session, monday: date) -> Week:
    """What was done in the week from this Monday (CAL-12)."""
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


def _goal(
    rules: Rules | None,
    stats: dict[str, UserStat],
    races: list[RaceRow],
    today: date,
    started: date,
    carried: bool,
    after: After | None,
) -> Goal | None:
    """A coming A race counts before the chosen goal. Without either, there is only a plan after an A race, which keeps
    the user fit for the next one (CAL-17)."""

    def chosen(name: str) -> str | None:
        return stats[name].text if name in stats else None

    winter = chosen("winter")
    level_up = stats.get("level_up")
    common: dict[str, Any] = {
        "level": chosen("level") or "intermediate",
        "winter": None if winter is None else winter == "on",
        "south": is_southern(chosen("time_zone") or ""),
        "carried": carried,
        # The level went up automatically, and the user hasn't chosen another one since (CAL-30).
        "moved_up": carried
        and level_up is not None
        and stats["level"].text == level_up.text
        and stats["level"].local_date <= level_up.local_date
        and level_up.local_date > (started - timedelta(weeks=1)).isoformat(),
    }
    race = next((one for one in races if one.priority == "a" and one.local_date >= today.isoformat()), None)
    if race is not None:
        day = date.fromisoformat(race.local_date)
        close = after is not None and is_close(rules, after.raced, day)
        return Goal(distance="half" if rules is None else distance_of(rules, race.bike_m), short_taper=close, **common)
    wanted = chosen("training_for")
    if rules is None or rules.without_date is None or wanted is None and after is None:
        return None
    last = last_week_from(rules, started, max(today, started))
    if wanted is None:
        assert after is not None
        if rules.year_ahead is not None:
            # The same distance again, as long as the user chooses nothing else (CAL-28).
            return Goal("distance", after.distance, last_week=last, **common)
        return Goal("between", after.distance, last_week=last, **common)
    if wanted == "none":
        return Goal("none", rules.without_date.values.no_race.distance, last_week=last, **common)
    return Goal("distance", wanted, last_week=last, **common)  # type: ignore[arg-type]


@dataclass(frozen=True)
class Follows:
    """The A race that a plan came after, from the plan before it (CAL-17)."""

    distance: Distance
    raced: date
    full_week: date
    since: date
    """The start of the earlier plan."""

    @classmethod
    def race_of(cls, plan: PlanVersion, rules: Rules) -> "Follows":
        goal, race = goal_of(plan.inputs_json), date.fromisoformat(plan.a_race_date)
        made = shape(rules, goal, race)
        since = date.fromisoformat(plan.started)
        return cls(goal.distance, race, made.week_1 + timedelta(weeks=made.first_taper - 2), since)

    @classmethod
    def of(cls, plan: PlanVersion) -> "Follows | None":
        """The race as the earlier plan stored it."""
        saved = json.loads(plan.inputs_json).get("after")
        if saved is None:
            return None
        raced, full_week = date.fromisoformat(saved["raced"]), date.fromisoformat(saved["full_week"])
        return cls(saved["distance"], raced, full_week, full_week)


def read_inputs(
    session: Session,
    today: date,
    rules: Rules | None,
    started: date | None = None,
    carried: bool | None = None,
    follows: Follows | None = None,
) -> Inputs:
    """[started] is the Monday the season's plan began, once there is one. [carried]: it follows another plan. Null
    takes what the plan already says. Without [rules], the call only finds out what is missing."""
    missing = []
    stats: dict[str, UserStat] = {}
    entered = select(UserStat).where(UserStat.deleted.is_(False), UserStat.local_date <= today.isoformat())
    for row in sorted(session.scalars(entered), key=lambda row: (row.local_date, row.id)):
        stats[row.name] = row
    entered_races = list(
        session.scalars(select(RaceRow).where(RaceRow.deleted.is_(False)).order_by(RaceRow.local_date, RaceRow.id))
    )
    races = tuple(
        Race(
            row.name,
            date.fromisoformat(row.local_date),
            row.priority,
            distance_of(rules, row.bike_m) if rules is not None and row.priority == "a" else "half",
        )
        for row in entered_races
    )
    if carried is None:
        current = newest(session, "approved")
        carried = current is not None and goal_of(current.inputs_json).carried
        follows = None if current is None else Follows.of(current)
    after = None if follows is None else _after(session, follows, entered_races)
    goal = _goal(rules, stats, entered_races, today, started or next_monday(today), carried, after)
    if goal is None:
        missing.append("your A race, or what you train for")
    if not AVAILABLE.keys() <= stats.keys():
        missing.append("your time to train, all four values")

    started = started or next_monday(today)
    before = _logged(session, started - timedelta(weeks=1))
    if goal is not None and goal.moved_up:
        # The last week may have been a recovery week, so earlier ones count too (CAL-30).
        weeks = [_logged(session, started - timedelta(weeks=back)) for back in range(1, 5)]
        before = max(weeks, key=lambda week: sum(week.minutes[sport] for sport in ENDURANCE))
    if after is not None and rules is not None and rules.after_race is not None:
        full = after.week
        if goal is not None and not any(full.sessions[sport] for sport in ENDURANCE):
            full = _at_least(full, first_week(rules, goal.level))
        before = _share_of(full, rules.after_race.values.start_percent / 100)
    # The answer has to be from the week before the start, or it says nothing about that week. A later answer changes no
    # plan.
    answers = fitness.history(session, "first_week", started)
    said = answers[-1] if answers and answers[-1].local_date >= (started - timedelta(weeks=1)).isoformat() else None
    if goal is not None and rules is not None and not goal.carried:
        if said is not None:
            before = _at_least(before, first_week(rules, "beginner" if said.text == "beginner" else goal.level))
        elif goal.level == "beginner" and not any(before.sessions[sport] for sport in ENDURANCE):
            before = _at_least(before, first_week(rules, goal.level))
    if not any(before.sessions[sport] for sport in ENDURANCE):
        missing.append(
            "whether you trained last week, or a swim, ride or run logged in the week before the plan starts"
        )
    if missing or goal is None:
        raise Missing(missing)
    # Imported here, because it reads logged workouts, whose modules need the server, which needs this one.
    from opeka.settling import newcomer

    end, trained = None if rules is None else until(rules, today), None
    if rules is not None and end is not None and goal.kind == "race":
        raced = min(race.day for race in races if race.priority == "a" and race.day >= today)
        made = shape(rules, goal, raced, before)
        full_week = made.week_1 + timedelta(weeks=made.first_taper - 2)
        if full_week + timedelta(weeks=1) <= today and full_week >= started:
            trained = _after(session, Follows(goal.distance, raced, full_week, started), entered_races)
            if not any(trained.week.sessions[sport] for sport in ENDURANCE):
                trained = None
    new = None if rules is None else newcomer(session, rules, started, goal.carried)
    opening = None if new is None else new.opening
    return Inputs(
        # Until the first Monday, every new log can still change where the plan starts.
        today=max(today, opening or started),
        races=races,
        available={key: (stats[name].value or 0) / 60 for name, key in AVAILABLE.items()},  # type: ignore[misc]
        before=before,
        started=started,
        pool_pace_s=_pool_pace(session, stats, rules),
        ftp_tested=_ftp_tested(session, today),
        strength_minutes=_strength_minutes(session),
        strength_sets={} if rules is None or rules.one_of_each is None else _strength_sets(session),
        adjustments=_adjustments(session, started),
        rises=fitness.rises(session, started, today),
        # An injury in the taper or the race still counts.
        health=absence.health(session, (opening or started) if after is None else after.full_week, today),
        # Rest after a race is no break.
        aways=absence.aways(session, _back_to_normal(started, after, rules), today),
        goal=goal,
        after=after,
        metric_pool="pool" in stats and stats["pool"].text != "25yd",
        opening=opening,
        settling=None if new is None else new.settling,
        until=end,
        wanted=stats["training_for"].text if goal.kind == "race" and "training_for" in stats else None,
        trained=trained,
    )


def _after(session: Session, follows: Follows, races: list[RaceRow]) -> After:
    """The last full week, or an earlier one if nothing was logged in it."""
    monday = follows.full_week
    week = _logged(session, monday)
    while monday > follows.since and not any(week.sessions[sport] for sport in ENDURANCE):
        monday -= timedelta(weeks=1)
        week = _logged(session, monday)
    skipped = any(
        race.not_started for race in races if race.priority == "a" and race.local_date == follows.raced.isoformat()
    )
    paces = fitness.history(session, fitness.THRESHOLD_PACE, follows.raced)
    return After(follows.distance, follows.raced, monday, week, skipped, bool(paces))


def _share_of(week: Week, share: float) -> Week:
    """A share of the time of swim, bike and run. Strength is not reduced."""
    return Week(
        week.sessions,
        {sport: one if sport == "strength" else one * share for sport, one in week.minutes.items()},
        {sport: one * share for sport, one in week.longest.items()},
    )


def _back_to_normal(started: date, after: After | None, rules: Rules | None) -> date:
    if after is None or after.skipped or rules is None or rules.after_race is None:
        return started
    return started + timedelta(weeks=len(getattr(rules.after_race.values, after.distance).percent))


def _at_least(logged: Week, first: FirstWeek | None) -> Week:
    """A single logged workout must not make the start easier than the answer about last week (CAL-24)."""
    if first is None:
        return logged
    return Week(
        {sport: max(done, first.sessions.get(sport, 0)) for sport, done in logged.sessions.items()},
        {sport: max(done, first.minutes.get(sport, 0.0)) for sport, done in logged.minutes.items()},
        {sport: max(done, first.longest.get(sport, 0.0)) for sport, done in logged.longest.items()},
    )


def _pool_pace(session: Session, stats: dict[str, UserStat], rules: Rules | None) -> float:
    """The entered pool pace, or that of the first pool swim with a distance, or the careful one of P55. It only turns
    yards into time. The first swim counts and not the last, so the plan doesn't change after every swim."""
    entered = stats.get("pool_pace_s_per_100yd")
    if entered is not None and entered.value:
        return entered.value
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.sport == "swim",
        CompletedWorkout.water.is_distinct_from("open_water"),
        CompletedWorkout.distance_m > 0,
        CompletedWorkout.duration_s > 0,
        CompletedWorkout.duration_estimated.is_not(True),
    )
    swims = sorted(session.scalars(query), key=lambda row: (row.local_date or "", row.id))
    if swims:
        return round((swims[0].duration_s or 0) / ((swims[0].distance_m or 0) / YARD_M / 100), 1)
    return 0 if rules is None or rules.without_values is None else rules.without_values.values.pool_pace_s_per_100yd


def _ftp_tested(session: Session, today: date) -> date | None:
    """An FTP from a review is no test, so the next one stays where it is (FTP-3)."""
    rows = fitness.history(session, fitness.FTP, today, without=fitness.suggested(session))
    return date.fromisoformat(rows[-1].local_date) if rows else None


def _adjustments(session: Session, started: date) -> tuple[Adjustment, ...]:
    """The changes from the weekly reviews of this season that apply, with or without an answer (ADJ-7)."""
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
    """A strength workout takes 30 seconds per set, 2 minutes of rest between sets, and 1 more minute between exercises
    (STR-17)."""
    found = _strength_sets(session).items()
    return {name: sum(sets) * 0.5 + (sum(sets) - 1) * 2 + (len(sets) - 1) for name, sets in found}


def _strength_sets(session: Session) -> dict[str, tuple[int, ...]]:
    result = {}
    query = select(Exercise).where(Exercise.deleted.is_(False)).order_by(Exercise.id)
    exercises = session.scalars(query).all()
    for name in ("lower", "upper_a", "upper_b"):
        sets = tuple(one.sets for one in exercises if getattr(one, f"{name}_position") is not None)
        if sets:
            result[name] = sets
    return result


def _fingerprint(inputs: Inputs) -> str:
    """Leaves out the day: a plan reaches to the race, so a new day needs no new plan."""
    values: dict[str, Any] = asdict(replace(inputs, today=date.min, started=None))
    values["planner"] = PLANNER
    for name in ("adjustments", "rises", "health", "aways"):
        if not values[name]:
            del values[name]
    # A plan from before there were goals must not change because of them.
    if inputs.goal == Goal():
        del values["goal"]
    else:
        for name in ("short_taper", "moved_up"):
            if not values["goal"][name]:
                del values["goal"][name]
    for name in ("after", "metric_pool", "opening", "settling", "strength_sets", "until", "wanted", "trained"):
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
            _follow_time_zone(session)
            _refresh(session, active, today or home_today())
    except (Missing, CannotPlan):
        # Not an error, and what is missing is personal enough to stay out of the log. The command shows it.
        log.info("The plan was not updated: something has to be entered first.")
    except Exception as error:
        log.error("The plan could not be updated: %s", type(error).__name__)


def _follow_time_zone(session: Session) -> None:
    """Uses the time zone the phone sent last (CAL-22)."""
    query = select(UserStat).where(UserStat.deleted.is_(False), UserStat.name == "time_zone")
    last = max(session.scalars(query), key=lambda row: (row.local_date, row.id), default=None)
    set_home(None if last is None else last.text)


def _refresh(session: Session, active: ActiveLibrary, today: date) -> None:
    current = newest(session, "approved")
    started = None if current is None else date.fromisoformat(current.started)
    before = None if current is None else goal_of(current.inputs_json)
    is_race = current is not None and before is not None and before.kind == "race"
    rules = active.content.rules.rules
    if current is not None and is_race and date.fromisoformat(current.a_race_date) < today:
        # The next season starts on the Monday after the race (CAL-16 to CAL-18).
        raced = date.fromisoformat(current.a_race_date)
        made_with = read_stored(session, current.library_version_id) or active.content
        follows = Follows.race_of(current, made_with.rules.rules)
        inputs = read_inputs(
            session, today, rules, next_monday(raced + timedelta(days=1)), carried=True, follows=follows
        )
        _drop_proposals(session)
        _save(session, active, inputs, "approved")
        return
    inputs = read_inputs(session, today, rules, started)
    if current is None or started is None or before is None:
        _save(session, active, inputs, "approved")
        return
    if inputs.goal.key != before.key:
        # Another goal or level starts a new plan on the next Monday, from the newest training (CAL-20). A plan that
        # hasn't begun yet is simply changed. So is one in the weeks after a race, because the training of that time
        # says little about the user's fitness.
        after = inputs.after
        changes = after is not None and (
            inputs.goal.kind == "between" or today < _back_to_normal(started, after, rules) + timedelta(weeks=1)
        )
        if started < today and not changes:
            started = next_monday(today)
            inputs = read_inputs(session, today, rules, started, carried=True)
        _drop_proposals(session)
        _save(session, active, inputs, "approved")
        return

    used = current.library_version_id
    library = active.content if used == active.id else read_stored(session, used)
    if library is not None and current.inputs_json != _fingerprint(inputs):
        current = _save(session, ActiveLibrary(used, library), inputs, "approved")
    if current.library_version_id == active.id:
        _drop_proposals(session)
        return

    # New files change the plan only after the user approved it (LIB-7).
    new = plan_year(active.content, inputs)
    if _same(new.plan.workouts, _from(saved(session, current).workouts, inputs.today)):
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
    session: Session, library: ActiveLibrary, inputs: Inputs, status: str, made: Year | None = None
) -> PlanVersion:
    made = made or plan_year(library.content, inputs)
    started = inputs.started or inputs.today
    version = PlanVersion(
        id=uuid7(),
        created_at=now(),
        status=status,
        first_day=inputs.today.isoformat(),
        started=started.isoformat(),
        a_race_date=made.parts[0].end.isoformat(),
        library_version_id=library.id,
        inputs_json=_fingerprint(inputs),
        notes_json=json.dumps(made.plan.notes),
        later_json=json.dumps([_later(one) for one in made.parts[1:]]) if len(made.parts) > 1 else None,
    )
    session.add(version)
    session.flush()
    session.add_all(
        PlannedWorkout(id=uuid7(), plan_version_id=version.id, position=position, **_row(one))
        for position, one in enumerate(made.plan.workouts)
    )
    session.flush()
    log.info("A new plan was made: %s", status)
    return version


def _later(part: Part) -> dict[str, str]:
    """A season after the current one, as a version of its own would store it."""
    started = part.inputs.started or part.inputs.today
    return {"started": started.isoformat(), "end": part.end.isoformat(), "inputs": _fingerprint(part.inputs)}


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
    """Prints the plan. It only reads, so the server can keep running."""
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
    library = None if current is None else read_stored(session, current.library_version_id)
    if library is None:
        stored = session.scalar(select(LibraryVersion.id).order_by(LibraryVersion.id.desc()).limit(1))
        library = None if stored is None else read_stored(session, stored)
    try:
        started = None if current is None else date.fromisoformat(current.started)
        read_inputs(session, today, None if library is None else library.rules.rules, started)
    except Missing as missing:
        say("Still to enter in the app: " + "; ".join(missing.items) + ".")
    if current is None:
        say("There is no plan yet.")
        return
    plan_now = saved(session, current)
    end = "the A race on " if goal_of(current.inputs_json).kind == "race" else ""
    say(f"Plan of {current.first_day}, up to {end}{current.a_race_date}.")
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
    def monday(one: PlannedWorkout) -> date:
        day = date.fromisoformat(one.local_date)
        return day - timedelta(days=day.weekday())

    # Each season counts its own weeks.
    for first in sorted({monday(one) for one in workouts}):
        here = [one for one in workouts if monday(one) == first]
        say(f"\nWeek {here[0].week}: {sum(one.minutes for one in here) / 60:.1f} hours")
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
