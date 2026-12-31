"""Everything a ride-only device can reach (SYS-18, SYS-20): upcoming indoor rides, the FTP, and sending what was
ridden.

No answer here may contain weight, health, notes, results, races or how a workout was meant.
"""

import json
from datetime import date, datetime, timedelta
from typing import Annotated, Any, Self

from fastapi import APIRouter, Header, HTTPException, Request
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel, ConfigDict, Field, model_validator
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import history, plans, samples, sync
from opeka.auth import RIDE, RideDeviceDep, ServerDep
from opeka.backup import list_backups
from opeka.records import (
    COMPLETED_WORKOUT,
    Count,
    Day,
    Event,
    Id,
    Name,
    Rpe,
    Text,
    UtcTime,
    WholeWorkout,
)
from opeka.season import Workout, season
from opeka.server import Server
from opeka.tables import (
    CompletedWorkout,
    CustomWorkout,
    Device,
    PlanChange,
    RecordRevision,
    RideSampleBlob,
    UserStat,
)

router = APIRouter(prefix="/api/v1/ride")

DAYS_AHEAD = 14
CUSTOM_NAME = "Custom ride"
"""Shown instead of the name the user gave it, which is personal text."""


class UpcomingRide(BaseModel):
    id: str
    """The ID of the planned or custom workout that the ride is logged for."""
    local_date: str
    part: str | None
    name: str
    minutes: int
    rpe: float | None
    """Null for a test, and for a custom ride, whose steps give it."""
    test: bool
    test_values: dict[str, float]
    ride: dict[str, Any]
    """The steps in % of FTP."""


class Upcoming(BaseModel):
    server_id: str
    ftp: int | None
    rides: list[UpcomingRide]


class RideUpload(BaseModel):
    """What the trainer recorded, with RPE and heart rate if they were entered. Any other field is refused."""

    model_config = ConfigDict(extra="forbid", strict=True)

    started_at: UtcTime
    ended_at: UtcTime
    local_date: Day
    status: str
    plan_id: Id | None = None
    workout_id: Name
    workout_version: Count
    workout_json: Text
    ftp_used: Annotated[int, Field(ge=1, lt=2**53)]
    workout_ms: Count | None
    sample_count: Count
    rpe: Rpe | None = None
    avg_hr: Annotated[int, Field(ge=1, le=999)] | None = None
    max_hr: Annotated[int, Field(ge=1, le=999)] | None = None
    unusual_rpe: bool = False
    """Whether the RPE is far from what was expected (RPE-5). The tablet doesn't ask why (LOG-7, LOG-8)."""
    events: list[Event] = []

    @model_validator(mode="after")
    def _is_a_whole_ride(self) -> Self:
        WholeWorkout.model_validate(self.facts())
        return self

    def facts(self) -> dict[str, Any]:
        left_out = {"rpe", "avg_hr", "max_hr", "unusual_rpe", "events"}
        return {"source": "recorded", "sport": "indoor_bike", **self.model_dump(exclude=left_out)}

    def answers(self) -> dict[str, Any]:
        found = {"rpe": self.rpe, "avg_hr": self.avg_hr, "max_hr": self.max_hr}
        return {name: value for name, value in found.items() if value is not None}


class Receipt(BaseModel):
    """What the server has of this ride. The device removes its copy only if all of it is there (SYS-20)."""

    server_id: str
    samples_sha256: str | None
    """The checksum of the samples as CSV. Null if they are not here."""
    backed_up: bool
    """A verified backup was made after the last change to this ride and its samples."""
    deleted: bool
    """The ride was deleted on the phone (LOG-9), so its workout can be ridden again."""


@router.get("/upcoming")
def upcoming(server: ServerDep, device_id: RideDeviceDep) -> Upcoming:
    today = plans.home_today()
    with Session(server.engine) as session:
        return Upcoming(server_id=sync.server_id(session), ftp=_ftp(session), rides=_rides(session, today))


def _ftp(session: Session) -> int | None:
    """The newest day applies, and the later entry of a day (UI-9)."""
    query = select(UserStat.value).where(UserStat.name == "ftp", UserStat.deleted.is_(False))
    value = session.scalar(query.order_by(UserStat.local_date.desc(), UserStat.id.desc()).limit(1))
    return None if value is None else int(value)


def _planned(session: Session) -> list[Workout]:
    """The plan with moved workouts on their new day, and without removed ones (CAL-4)."""
    changes = {one.id: one for one in session.scalars(select(PlanChange).where(PlanChange.deleted.is_(False)))}
    found = []
    for workout in season(session).workouts:
        change = changes.get(workout.brick.id if workout.brick else workout.id)
        if change is not None:
            if change.removed:
                continue
            moved = {"local_date": change.local_date or workout.local_date, "part": change.part or workout.part}
            workout = workout.model_copy(update=moved)
        found.append(workout)
    return found


def _rides(session: Session, today: date) -> list[UpcomingRide]:
    first, last = today.isoformat(), (today + timedelta(days=DAYS_AHEAD)).isoformat()
    done = set(
        session.scalars(
            select(CompletedWorkout.plan_id).where(
                CompletedWorkout.deleted.is_(False), CompletedWorkout.plan_id.is_not(None)
            )
        )
    )
    mine = select(CustomWorkout).where(CustomWorkout.deleted.is_(False), CustomWorkout.local_date >= first)
    custom = list(session.scalars(mine.order_by(CustomWorkout.id)))
    # A custom workout takes the place of a planned one, also once it is done.
    taken = done | {one.replaces_id for one in session.scalars(select(CustomWorkout)) if one.id in done}
    taken |= {one.replaces_id for one in custom}
    rides = [
        UpcomingRide(
            id=one.id,
            local_date=one.local_date,
            part=one.part,
            name=one.name,
            minutes=one.minutes,
            rpe=one.rpe,
            test=one.test,
            test_values=one.test_values,
            ride=one.ride,
        )
        for one in _planned(session)
        if one.sport == "indoor_bike" and one.ride is not None and one.id not in taken
    ]
    rides += [
        UpcomingRide(
            id=one.id,
            local_date=one.local_date,
            part=None,
            name=CUSTOM_NAME,
            minutes=round(one.duration_s / 60),
            rpe=None,
            test=bool(template.get("test")),
            test_values=template.get("test_values") or {},
            ride=steps | {"name": CUSTOM_NAME},
        )
        for one in custom
        if one.sport == "indoor_bike" and one.id not in done and (steps := _object(one.workout_json)) is not None
        # A ramp test that the user added also gives a result (TEST-1).
        for template in [_object(one.template_json) or {}]
    ]
    wanted = [one for one in rides if first <= one.local_date <= last]
    return sorted(wanted, key=lambda one: (one.local_date, one.part != "morning"))


def _object(text: str | None) -> dict[str, Any] | None:
    """Null if the text can't be read. One such workout must not hold up the others."""
    try:
        found = json.loads(text or "")
    except ValueError:
        return None
    return found if isinstance(found, dict) else None


@router.put("/rides/{ride_id}")
def upload(ride_id: Id, body: RideUpload, server: ServerDep, device_id: RideDeviceDep) -> Receipt:
    """Saves a ride. The device sends it as often as needed, and the answer says which parts are safe on the server."""
    with Session(server.engine) as session, session.begin():
        ride = session.get(CompletedWorkout, ride_id)
        is_new = ride is None
        if ride is None:
            _add(session, device_id, ride_id, body)
        else:
            _check_same(session, ride, body)
            _fill_in(session, device_id, ride, body)
    if is_new:
        plans.refresh(server.engine, server.library.active)
    with Session(server.engine) as session:
        return _receipt(session, server, ride_id)


def _add(session: Session, device_id: str, ride_id: str, body: RideUpload) -> None:
    needed = body.status == "partial" or body.unusual_rpe
    fields = body.facts() | body.answers() | {"reason_needed": needed, "plan_json": _plan_json(session, body.plan_id)}
    try:
        record = sync.create(session, sync.KINDS[COMPLETED_WORKOUT], ride_id, fields, body.events)
    except sync.Rejected:
        raise HTTPException(422, "This ride can't be saved.") from None
    history.save_revision(session, record, device_id, None)


def _plan_json(session: Session, plan_id: str | None) -> str | None:
    """The copy of what was planned (SYS-5), which the device never had in full."""
    if plan_id is None:
        return None
    custom = session.get(CustomWorkout, plan_id)
    if custom is not None:
        return json.dumps(history.snapshot(custom))
    planned = next((one for one in _planned(session) if one.id == plan_id), None)
    return None if planned is None else planned.model_dump_json(exclude_defaults=True)


def _is_from_ride_device(session: Session, ride_id: str) -> bool:
    """By the role and not the ID, because the tablet gets a new ID when it is enrolled again."""
    first = select(Device.role).join(RecordRevision, RecordRevision.device_id == Device.id)
    return session.scalar(first.where(RecordRevision.record_id == ride_id).order_by(RecordRevision.seq)) == RIDE


def _check_same(session: Session, ride: CompletedWorkout, body: RideUpload) -> None:
    """The same answer for a ride of another device and for different facts, so it reveals nothing."""
    stored = {(e.id, e.t_ms, e.type, e.data_json) for e in sync.events_of(session, ride.id)}
    same = stored == {(e.id, e.t_ms, e.type, e.data_json) for e in body.events} and all(
        getattr(ride, name) == value for name, value in body.facts().items()
    )
    if not same or not _is_from_ride_device(session, ride.id):
        raise HTTPException(409, "This ride differs from the one on the server.")


def _fill_in(session: Session, device_id: str, ride: CompletedWorkout, body: RideUpload) -> None:
    """Fills in only what is still empty: an answer from the phone is never replaced."""
    changes = {name: value for name, value in body.answers().items() if getattr(ride, name) is None}
    if "rpe" in changes and body.unusual_rpe:
        changes["reason_needed"] = True
    if ride.deleted or not changes:
        return
    for name, value in changes.items():
        setattr(ride, name, value)
    history.save_revision(session, ride, device_id, None)


def _receipt(session: Session, server: Server, ride_id: str) -> Receipt:
    ride = session.get_one(CompletedWorkout, ride_id)
    stored = session.get(RideSampleBlob, ride_id)
    changed = list(session.scalars(select(RecordRevision.created_at).where(RecordRevision.record_id == ride_id)))
    if stored is not None:
        changed.append(stored.received_at)
    newest = max(datetime.fromisoformat(one) for one in changed)
    try:
        backups = list_backups(server.config)
    except OSError:
        backups = []
    return Receipt(
        server_id=sync.server_id(session),
        samples_sha256=None if stored is None else stored.sha256,
        # The time of a backup is when it began, rounded down.
        backed_up=bool(backups) and backups[0].made_at > newest,
        deleted=ride.deleted,
    )


@router.put("/rides/{ride_id}/samples", status_code=204)
async def upload_samples(
    ride_id: Id,
    request: Request,
    server: ServerDep,
    device_id: RideDeviceDep,
    x_content_sha256: Annotated[str, Header(pattern="^[0-9a-f]{64}$")],
) -> None:
    data = await request.body()
    await run_in_threadpool(_store_samples, server, ride_id, data, x_content_sha256)


def _store_samples(server: Server, ride_id: str, data: bytes, sha256: str) -> None:
    with Session(server.engine) as session:
        if not _is_from_ride_device(session, ride_id):
            raise HTTPException(404, "There is no such recorded ride. Send the ride first.")
    samples.store(server, ride_id, data, sha256)
