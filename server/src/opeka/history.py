"""Every change to a record is kept as a revision, and tells the devices to pull it (LOG-3, SYS-4)."""

import json
from typing import Any

from sqlalchemy.orm import Session

from opeka.clock import now
from opeka.ids import uuid7
from opeka.records import ANSWERS, ENTERED
from opeka.tables import (
    BodyWeight,
    ChangeLog,
    CompletedWorkout,
    CustomWorkout,
    Equipment,
    Exercise,
    InjuryCheck,
    InjuryIllness,
    PlanChange,
    Race,
    RecordRevision,
    Series,
    SleepScore,
    TrainingReadiness,
    TrainingWeek,
    UserStat,
    WeightPhase,
)

type Record = (
    CompletedWorkout
    | CustomWorkout
    | InjuryIllness
    | InjuryCheck
    | Exercise
    | BodyWeight
    | SleepScore
    | TrainingReadiness
    | PlanChange
    | Series
    | UserStat
    | WeightPhase
    | Race
    | TrainingWeek
    | Equipment
)


def changeable(record: Record) -> frozenset[str]:
    if isinstance(record, CompletedWorkout):
        return ANSWERS if record.source == "recorded" else ENTERED
    return frozenset(column.name for column in record.__table__.columns) - {"id", "revision_id"}


def type_of(record: Record) -> str:
    return str(record.__tablename__)


def snapshot(record: Record) -> dict[str, Any]:
    return {name: getattr(record, name) for name in sorted(changeable(record))}


def save_revision(session: Session, record: Record, device_id: str, mutation_id: str | None) -> None:
    record.revision_id = uuid7()
    session.add(
        RecordRevision(
            id=record.revision_id,
            record_type=type_of(record),
            record_id=record.id,
            fields_json=json.dumps(snapshot(record)),
            device_id=device_id,
            mutation_id=mutation_id,
            created_at=now(),
        )
    )
    session.add(ChangeLog(record_type=type_of(record), record_id=record.id))
