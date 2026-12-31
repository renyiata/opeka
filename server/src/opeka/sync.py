"""Push, pull and conflicts (docs/architecture.md section 5)."""

import hashlib
import json
import logging
from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any, Literal, cast

from fastapi import APIRouter, HTTPException, Query
from pydantic import BaseModel, Field, ValidationError
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from opeka.auth import DeviceDep, ServerDep
from opeka.clock import now
from opeka.equipment import erase
from opeka.history import Record, changeable, save_revision, snapshot, type_of
from opeka.ids import uuid7
from opeka.merge import Merge, Revision, merge
from opeka.records import (
    BODY_WEIGHT,
    COMPLETED_WORKOUT,
    CONFLICT,
    CUSTOM_WORKOUT,
    EQUIPMENT,
    EXERCISE,
    INJURY_CHECK,
    INJURY_ILLNESS,
    PLAN_CHANGE,
    RACE,
    SERIES,
    SLEEP_SCORE,
    TRAINING_READINESS,
    TRAINING_WEEK,
    USER_STAT,
    WEIGHT_PHASE,
    BodyWeightFields,
    ChangeFields,
    CheckFields,
    CustomFields,
    EquipmentFields,
    Event,
    ExerciseFields,
    Fields,
    Id,
    InjuryFields,
    PhaseFields,
    RaceFields,
    ScoreFields,
    SeriesFields,
    StatFields,
    TrainingWeekFields,
    WholeBodyWeight,
    WholeChange,
    WholeCheck,
    WholeCustom,
    WholeEquipment,
    WholeExercise,
    WholeInjury,
    WholePhase,
    WholeRace,
    WholeScore,
    WholeSeries,
    WholeStat,
    WholeTrainingWeek,
    WholeWorkout,
    WorkoutFields,
    may_have,
)
from opeka.reviews import FOLLOWS, update
from opeka.tables import (
    AppliedMutation,
    BodyWeight,
    ChangeLog,
    CompletedWorkout,
    Conflict,
    CustomWorkout,
    Equipment,
    Exercise,
    InjuryCheck,
    InjuryIllness,
    PlanChange,
    Race,
    RecordRevision,
    RideSampleBlob,
    Series,
    ServerState,
    SleepScore,
    TrainingReadiness,
    TrainingWeek,
    UserStat,
    WeightPhase,
    WorkoutEvent,
)

log = logging.getLogger("opeka")
router = APIRouter(prefix="/api/v1")

PAGE = 100


@dataclass(frozen=True)
class Kind:
    table: type[Record]
    whole: type[Fields]
    """The fields that are enough to create the record."""
    part: type[Fields]


KINDS = {
    COMPLETED_WORKOUT: Kind(CompletedWorkout, WholeWorkout, WorkoutFields),
    CUSTOM_WORKOUT: Kind(CustomWorkout, WholeCustom, CustomFields),
    INJURY_ILLNESS: Kind(InjuryIllness, WholeInjury, InjuryFields),
    INJURY_CHECK: Kind(InjuryCheck, WholeCheck, CheckFields),
    EXERCISE: Kind(Exercise, WholeExercise, ExerciseFields),
    BODY_WEIGHT: Kind(BodyWeight, WholeBodyWeight, BodyWeightFields),
    SLEEP_SCORE: Kind(SleepScore, WholeScore, ScoreFields),
    TRAINING_READINESS: Kind(TrainingReadiness, WholeScore, ScoreFields),
    PLAN_CHANGE: Kind(PlanChange, WholeChange, ChangeFields),
    SERIES: Kind(Series, WholeSeries, SeriesFields),
    USER_STAT: Kind(UserStat, WholeStat, StatFields),
    WEIGHT_PHASE: Kind(WeightPhase, WholePhase, PhaseFields),
    RACE: Kind(Race, WholeRace, RaceFields),
    EQUIPMENT: Kind(Equipment, WholeEquipment, EquipmentFields),
    TRAINING_WEEK: Kind(TrainingWeek, WholeTrainingWeek, TrainingWeekFields),
}


class Mutation(BaseModel):
    """One outbox entry. `type`, `action` and `fields` are checked per entry, so one bad entry can't hold up others."""

    mutation_id: Id
    type: str
    record_id: Id
    action: str
    """`put`: the whole record as this device has it, new or sent again. `edit`: only the fields that changed."""
    base_revision: str | None
    """The newest revision this device had pulled when the change was made, or null if it never pulled the record."""
    fields: dict[str, Any]
    events: list[dict[str, Any]] = []
    """Only with a `put` of a recorded ride."""


class PushRequest(BaseModel):
    mutations: list[Mutation] = Field(max_length=PAGE)


class Result(BaseModel):
    mutation_id: str
    status: Literal["applied", "rejected"]
    """After `rejected`, nothing was saved and the device must keep its entry."""
    reason: str | None = None
    revision_id: str | None = None
    conflict_ids: list[str] = []


class PushAnswer(BaseModel):
    server_id: str
    results: list[Result]


class Change(BaseModel):
    type: str
    id: str
    data: dict[str, Any]


class PullAnswer(BaseModel):
    server_id: str
    changes: list[Change]
    cursor: int
    more: bool


class ConflictAnswer(BaseModel):
    id: str
    record_type: str
    record_id: str
    field: str
    current: Any
    """The value the record has now."""
    other: Any
    revision_id: str
    created_at: str


class Settlement(BaseModel):
    keep: Literal["current", "other"]
    revision_id: str
    """The revision that was on the screen. If the record changed since, the choice must be made again."""


class Rejected(Exception):
    def __init__(self, reason: str) -> None:
        self.reason = reason


def server_id(session: Session) -> str:
    return session.scalars(select(ServerState.server_id)).one()


@router.post("/sync/push")
def push(body: PushRequest, server: ServerDep, device_id: DeviceDep) -> PushAnswer:
    results = []
    for mutation in body.mutations:
        # Each in its own transaction, so what was saved stays saved if a later one fails.
        try:
            with Session(server.engine) as session, session.begin():
                results.append(_once(session, device_id, mutation))
        except Rejected as refused:
            log.warning("A change was rejected: %s", refused.reason)
            results.append(Result(mutation_id=mutation.mutation_id, status="rejected", reason=refused.reason))
    applied = {result.mutation_id for result in results if result.status == "applied"}
    if any(one.mutation_id in applied and one.type in FOLLOWS for one in body.mutations):
        update(server.engine, server.library.active)
    with Session(server.engine) as session:
        return PushAnswer(server_id=server_id(session), results=results)


def _once(session: Session, device_id: str, mutation: Mutation) -> Result:
    """The change, its answer and the pull entry are saved together or not at all (SYS-4)."""
    digest = hashlib.sha256(json.dumps(mutation.model_dump(), sort_keys=True).encode()).hexdigest()
    done = session.get(AppliedMutation, mutation.mutation_id)
    if done is not None:
        if done.request_sha256 != digest:
            raise Rejected("mutation_id_reused")
        return Result.model_validate_json(done.result_json)
    result = _apply(session, device_id, mutation)
    session.add(
        AppliedMutation(
            mutation_id=mutation.mutation_id,
            request_sha256=digest,
            result_json=result.model_dump_json(),
            applied_at=now(),
        )
    )
    return result


def _apply(session: Session, device_id: str, mutation: Mutation) -> Result:
    kind = KINDS.get(mutation.type)
    if kind is None or mutation.action not in {"put", "edit"}:
        raise Rejected("unknown_type")
    whole = mutation.action == "put"
    try:
        fields = (kind.whole if whole else kind.part).model_validate(mutation.fields).sent()
        events = [Event.model_validate(event) for event in mutation.events]
    except ValidationError:
        raise Rejected("invalid") from None
    if events and mutation.type != COMPLETED_WORKOUT:
        raise Rejected("invalid")

    record = _find(session, mutation.type, mutation.record_id)
    if record is None:
        if not whole:
            raise Rejected("unknown_record")
        record = create(session, kind, mutation.record_id, fields, events)
        save_revision(session, record, device_id, mutation.mutation_id)
        return Result(mutation_id=mutation.mutation_id, status="applied", revision_id=record.revision_id)

    if isinstance(record, Equipment) and record.deleted:
        # A discarded part has no fields left to change (GEAR-6).
        return Result(mutation_id=mutation.mutation_id, status="applied", revision_id=record.revision_id)
    if isinstance(record, CompletedWorkout):
        _check_facts(session, record, fields, events, whole=whole)
    if isinstance(record, UserStat) and not may_have(record.name, fields.get("value")):
        raise Rejected("invalid")
    allowed = changeable(record)
    merged = merge(
        current=snapshot(record),
        incoming={name: value for name, value in fields.items() if name in allowed},
        history=_history(session, record.id),
        base_revision=mutation.base_revision,
        device_id=device_id,
        whole=whole,
    )
    conflict_ids = _save_merge(session, record, merged, device_id, mutation.mutation_id, whole=whole)
    if isinstance(record, Equipment) and record.deleted:
        erase(session, record)
        conflict_ids = []
    return Result(
        mutation_id=mutation.mutation_id,
        status="applied",
        revision_id=record.revision_id,
        conflict_ids=conflict_ids,
    )


def _find(session: Session, record_type: str, record_id: str) -> Record | None:
    return cast(Record | None, session.get(KINDS[record_type].table, record_id))


def _get(session: Session, record_type: str, record_id: str) -> Record:
    return cast(Record, session.get_one(KINDS[record_type].table, record_id))


def create(session: Session, kind: Kind, record_id: str, fields: dict[str, Any], events: Sequence[Event]) -> Record:
    if fields.get("source") != "recorded" and events:
        raise Rejected("invalid")
    if len({event.id for event in events}) != len(events) or any(session.get(WorkoutEvent, e.id) for e in events):
        raise Rejected("invalid")
    blank = {column.name: None for column in kind.table.__table__.columns if column.nullable}
    record = kind.table(id=record_id, **{**blank, "deleted": False, **fields})
    record.revision_id = ""
    session.add(record)
    session.flush()
    session.add_all(WorkoutEvent(workout_id=record_id, **event.model_dump()) for event in events)
    return record


def _check_facts(
    session: Session, workout: CompletedWorkout, fields: dict[str, Any], events: Sequence[Event], *, whole: bool
) -> None:
    """Refuses changes to what a trainer recorded. The same facts may be sent again."""
    allowed = changeable(workout)
    if any(getattr(workout, name) != value for name, value in fields.items() if name not in allowed):
        raise Rejected("recorded_data_differs")
    if whole or events:
        stored = {(e.id, e.t_ms, e.type, e.data_json) for e in events_of(session, workout.id)}
        if stored != {(e.id, e.t_ms, e.type, e.data_json) for e in events}:
            raise Rejected("recorded_data_differs")


def _history(session: Session, record_id: str) -> list[Revision]:
    rows = session.scalars(
        select(RecordRevision).where(RecordRevision.record_id == record_id).order_by(RecordRevision.seq)
    )
    # Revisions from before server 0.4 don't mention `deleted`.
    return [
        Revision(row.id, {"deleted": False} | json.loads(row.fields_json), row.device_id, row.mutation_id is None)
        for row in rows
    ]


def events_of(session: Session, workout_id: str) -> Sequence[WorkoutEvent]:
    query = select(WorkoutEvent).where(WorkoutEvent.workout_id == workout_id)
    return session.scalars(query.order_by(WorkoutEvent.t_ms, WorkoutEvent.id)).all()


def _save_merge(
    session: Session, record: Record, merged: Merge, device_id: str, mutation_id: str, *, whole: bool
) -> list[str]:
    if merged.changes:
        for name, value in merged.changes.items():
            setattr(record, name, value)
        save_revision(session, record, device_id, mutation_id)

    waiting = list(
        session.scalars(select(Conflict).where(Conflict.record_id == record.id, Conflict.settled_at.is_(None)))
    )
    for found in list(waiting):
        if found.field in merged.changes and json.loads(found.other_json) == merged.changes[found.field]:
            _settle(session, found, "same")
            waiting.remove(found)

    ids = []
    for clash in merged.clashes:
        other = json.dumps(clash.value)
        source = clash.device_id or device_id
        same_field = [found for found in waiting if found.field == clash.field]
        already = next((found for found in same_field if found.other_json == other), None)
        if already is not None:
            ids.append(already.id)
            continue
        if not whole:
            # A later answer on the same device replaces the earlier one.
            for found in same_field:
                if found.device_id == source:
                    _settle(session, found, "replaced")
                    waiting.remove(found)
        conflict = Conflict(
            id=uuid7(),
            record_type=type_of(record),
            record_id=record.id,
            field=clash.field,
            other_json=other,
            device_id=source,
            created_at=now(),
        )
        session.add(conflict)
        waiting.append(conflict)
        session.add(ChangeLog(record_type=CONFLICT, record_id=conflict.id))
        ids.append(conflict.id)
    return ids


def _settle(session: Session, conflict: Conflict, outcome: str) -> None:
    conflict.settled_at = now()
    conflict.outcome = outcome
    session.add(ChangeLog(record_type=CONFLICT, record_id=conflict.id))


@router.get("/sync/pull")
def pull(server: ServerDep, device_id: DeviceDep, cursor: int = Query(0, ge=0, lt=2**63)) -> PullAnswer:
    """Each record appears once, as it is now, at the place of its newest change."""
    newest = func.max(ChangeLog.seq)
    with Session(server.engine) as session, session.begin():
        found = session.execute(
            select(ChangeLog.record_type, ChangeLog.record_id, newest)
            .where(ChangeLog.seq > cursor)
            .group_by(ChangeLog.record_type, ChangeLog.record_id)
            .order_by(newest)
            .limit(PAGE + 1)
        ).all()
        page = found[:PAGE]
        return PullAnswer(
            server_id=server_id(session),
            changes=[
                Change(type=kind, id=record_id, data=_data(session, kind, record_id)) for kind, record_id, _ in page
            ],
            cursor=page[-1][2] if page else cursor,
            more=len(found) > PAGE,
        )


def _data(session: Session, record_type: str, record_id: str) -> dict[str, Any]:
    if record_type == CONFLICT:
        conflict = session.get_one(Conflict, record_id)
        return {
            "record_type": conflict.record_type,
            "record_id": conflict.record_id,
            "field": conflict.field,
            "other": json.loads(conflict.other_json),
            "created_at": conflict.created_at,
            "settled_at": conflict.settled_at,
            "outcome": conflict.outcome,
        }
    record = _get(session, record_type, record_id)
    data: dict[str, Any] = {
        column.name: getattr(record, column.name) for column in record.__table__.columns if column.name != "id"
    }
    if record_type != COMPLETED_WORKOUT:
        return data
    data["events"] = [
        {"id": event.id, "t_ms": event.t_ms, "type": event.type, "data_json": event.data_json}
        for event in events_of(session, record_id)
    ]
    data["samples_sha256"] = session.scalar(select(RideSampleBlob.sha256).where(RideSampleBlob.ride_id == record_id))
    return data


@router.get("/conflicts")
def conflicts(server: ServerDep, device_id: DeviceDep) -> list[ConflictAnswer]:
    """The conflicts that still have to be settled, oldest first."""
    with Session(server.engine) as session, session.begin():
        answers = []
        for found in session.scalars(select(Conflict).where(Conflict.settled_at.is_(None)).order_by(Conflict.id)):
            record = _get(session, found.record_type, found.record_id)
            answers.append(
                ConflictAnswer(
                    id=found.id,
                    record_type=found.record_type,
                    record_id=found.record_id,
                    field=found.field,
                    current=getattr(record, found.field),
                    other=json.loads(found.other_json),
                    revision_id=record.revision_id,
                    created_at=found.created_at,
                )
            )
        return answers


@router.post("/conflicts/{conflict_id}/resolve", status_code=204)
def resolve(conflict_id: str, body: Settlement, server: ServerDep, device_id: DeviceDep) -> None:
    with Session(server.engine) as session, session.begin():
        conflict = session.get(Conflict, conflict_id)
        if conflict is None:
            raise HTTPException(404, "There is no such conflict.")
        if conflict.settled_at is not None:
            if conflict.outcome == body.keep:
                return  # This choice was already saved, but the answer to that request was lost.
            raise HTTPException(409, "This was already settled.")
        record = _get(session, conflict.record_type, conflict.record_id)
        if record.revision_id != body.revision_id:
            raise HTTPException(409, "The record changed. Look at it again.")
        if body.keep == "other":
            setattr(record, conflict.field, json.loads(conflict.other_json))
            save_revision(session, record, device_id, None)
        _settle(session, conflict, body.keep)
    update(server.engine, server.library.active)
