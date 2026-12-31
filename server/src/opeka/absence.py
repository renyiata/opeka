"""Reads injuries, illnesses and breaks from the logs (LOG-4, LOG-6, RPE-7)."""

from collections.abc import Iterable
from datetime import date, timedelta
from itertools import pairwise

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka.health import Away, Health, Illness, Injury, Stop
from opeka.planned import by_id, rows
from opeka.tables import CompletedWorkout, InjuryCheck, InjuryIllness, PlanChange

SPORTS = ("swim", "bike", "run", "strength")
FEW_DAYS = 5
"""One missed workout within these days is no break (ADJ-7). P42 has the same limit for the volume."""
OPEN_WEEKS = 2


def sport_of(name: str) -> str:
    return "bike" if name in ("indoor_bike", "outdoor_bike") else name


def health(session: Session, started: date, today: date) -> Health | None:
    """Null if there was none. What began before the season counts as over."""
    marks = sorted(
        session.scalars(
            select(InjuryIllness).where(
                InjuryIllness.deleted.is_(False),
                InjuryIllness.kind != "travel",
                InjuryIllness.start_date >= started.isoformat(),
                InjuryIllness.start_date <= today.isoformat(),
            )
        ),
        key=lambda row: (row.start_date, row.id),
    )
    stops = _stops(session, started)
    belongs: dict[str, list[tuple[str, date]]] = {}
    open_stops = []
    for kind, sport, day in stops:
        mark = _mark_for(marks, kind, day)
        if mark is None:
            reason = "your illness" if kind == "illness" else "your injury"
            open_stops.append(Stop(sport, day, reason))
        else:
            belongs.setdefault(mark.id, []).append((sport, day))
    if not marks and not open_stops:
        return None
    checks = _checks(session)
    injuries, illnesses = [], []
    for mark in marks:
        start = date.fromisoformat(mark.start_date)
        cleared = _day(mark.cleared_on)
        if mark.kind == "illness":
            illnesses.append(Illness(start, _day(mark.end_date), bool(mark.fever), cleared))
            continue
        rated = _ratings(mark, checks)
        injuries.append(Injury(_name(mark), mark.location, tuple(rated), tuple(belongs.get(mark.id, [])), cleared))
    monday = today - timedelta(days=today.weekday())
    return Health(tuple(injuries), tuple(illnesses), tuple(open_stops), monday + timedelta(weeks=OPEN_WEEKS))


def ratings(session: Session, mark: InjuryIllness) -> list[tuple[date, int]]:
    """The ratings of an injury, oldest first. The later one of a day counts."""
    return _ratings(mark, _checks(session))


def _ratings(mark: InjuryIllness, checks: dict[str, dict[date, int]]) -> list[tuple[date, int]]:
    first = {} if mark.severity is None else {date.fromisoformat(mark.start_date): mark.severity}
    return sorted((first | checks.get(mark.id, {})).items())


def _checks(session: Session) -> dict[str, dict[date, int]]:
    """The ratings by injury and day."""
    checks: dict[str, dict[date, int]] = {}
    for row in sorted(
        session.scalars(select(InjuryCheck).where(InjuryCheck.deleted.is_(False))),
        key=lambda row: (row.local_date, row.id),
    ):
        checks.setdefault(row.injury_id, {})[date.fromisoformat(row.local_date)] = row.severity
    return checks


def _day(text: str | None) -> date | None:
    return None if text is None else date.fromisoformat(text)


def _name(mark: InjuryIllness) -> str:
    if mark.location in (None, "other"):
        return "your injury"
    side = f"{mark.side} " if mark.side in ("left", "right") else ""
    return f"your {side}{mark.location}"


def _stops(session: Session, started: date) -> list[tuple[str, str, date]]:
    """The kind, sport and day of every workout that was cut short, or rated far too hard, for an injury or illness."""
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False), CompletedWorkout.local_date >= started.isoformat()
    )
    found = []
    for row in session.scalars(query):
        reasons = {row.end_reason, row.rpe_reason}
        kind = "injury" if reasons & {"pain", "injury"} else "illness" if "illness" in reasons else None
        if kind is not None and row.local_date is not None and row.sport != "strength":
            found.append((kind, sport_of(row.sport), date.fromisoformat(row.local_date)))
    return sorted(found, key=lambda one: (one[2], one[1], one[0]))


def _mark_for(marks: list[InjuryIllness], kind: str, day: date) -> InjuryIllness | None:
    """The newest one that had begun by then, or else the first one logged after it."""
    mine = [mark for mark in marks if mark.kind == kind]
    before = [mark for mark in mine if mark.start_date <= day.isoformat()]
    after = [mark for mark in mine if mark.start_date > day.isoformat()]
    return before[-1] if before else after[0] if after else None


# --- Breaks ---


def aways(session: Session, started: date, today: date) -> tuple[Away, ...]:
    """Every break of the season, by sport. An open break is counted as if training restarted today."""
    planned = _planned_days(session, started, today)
    done: dict[str, set[date]] = {sport: set() for sport in SPORTS}
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.local_date.is_not(None),
        CompletedWorkout.local_date <= today.isoformat(),
    )
    for row in session.scalars(query):
        done[sport_of(row.sport)].add(date.fromisoformat(row.local_date or ""))
    found = []
    for sport in SPORTS:
        # Without a workout before it, there is no training to return to.
        for before, after in pairwise(sorted(done[sport] | {today})):
            missed = [day for day in planned[sport] if before < day < after]
            if missed and ((after - missed[0]).days > FEW_DAYS or len(missed) > 1):
                found.append(Away(sport, missed[0], after))
    return tuple(found)


def _planned_days(session: Session, started: date, today: date) -> dict[str, list[date]]:
    """A removed workout was not missed, and a moved one was due on its new day. A replaced one was missed."""
    changes = {row.id: row for row in session.scalars(select(PlanChange).where(PlanChange.deleted.is_(False)))}
    every = sorted(
        (row for _, planned in rows(session) for row in planned), key=lambda row: (row.local_date, row.position)
    )
    days: dict[str, set[date]] = {sport: set() for sport in SPORTS}
    ids: dict[int, list[str]] = {}
    kept = {}
    for key, row in by_id(every).items():
        ids.setdefault(id(row), []).append(key)
        kept[id(row)] = row
    for number, row in kept.items():
        mine = [changes[key] for key in ids[number] if key in changes]
        if any(one.removed for one in mine):
            continue
        day = date.fromisoformat(next((one.local_date for one in mine if one.local_date), row.local_date))
        if started <= day < today:
            for sport in _sports(row.sport):
                days[sport].add(day)
    return {sport: sorted(found) for sport, found in days.items()}


def _sports(sport: str) -> Iterable[str]:
    return ("bike", "run") if sport == "brick" else (sport,)
