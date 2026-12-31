"""The planned workouts of every day, and the IDs the app knows them by (SYS-5)."""

from collections.abc import Iterable
from uuid import UUID, uuid5

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka.tables import PlannedWorkout, PlanVersion

SLOTS = UUID("6f1f0c0a-52a3-5d0e-9b57-0d3c5c1b7a10")


def rows(session: Session) -> list[tuple[PlanVersion, list[PlannedWorkout]]]:
    """Every day comes from the plan of its time: a newer plan replaces only its first day and later (SYS-5)."""
    found = []
    until: str | None = None
    versions = select(PlanVersion).where(PlanVersion.status == "approved").order_by(PlanVersion.seq.desc())
    for version in session.scalars(versions):
        if until is not None and version.first_day >= until:
            continue
        query = select(PlannedWorkout).where(PlannedWorkout.plan_version_id == version.id)
        if until is not None:
            query = query.where(PlannedWorkout.local_date < until)
        found.append((version, list(session.scalars(query.order_by(PlannedWorkout.position)))))
        until = version.first_day
    return found[::-1]


def slot_id(slot: str) -> str:
    return str(uuid5(SLOTS, slot))


def slot_of(row: PlannedWorkout, seen: dict[tuple[str, str], int]) -> str:
    number = seen[row.local_date, row.sport] = seen.get((row.local_date, row.sport), 0) + 1
    return f"{row.local_date}:{row.sport}:{number}"


def by_id(planned: Iterable[PlannedWorkout]) -> dict[str, PlannedWorkout]:
    """The planned workouts by the ID the app logs them with. A brick is included as a whole and with both parts."""
    found = {}
    seen: dict[tuple[str, str], int] = {}
    for row in planned:
        if row.sport == "race":
            continue
        slot = slot_of(row, seen)
        found[slot_id(slot)] = row
        if row.sport == "brick":
            found |= {slot_id(f"{slot}:{sport}"): row for sport in ("bike", "run")}
    return found
