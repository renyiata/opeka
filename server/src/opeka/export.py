"""Exports everything as CSV files in a zip (SYS-8). The file is not encrypted, and every place that makes it has to say
so (SYS-15)."""

import csv
import io
import json
import zipfile
from collections.abc import Iterable, Iterator, Sequence
from datetime import UTC, datetime
from typing import Any, BinaryIO

from fastapi import APIRouter
from fastapi.responses import StreamingResponse
from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka.auth import DeviceDep, ServerDep
from opeka.config import Config
from opeka.database import current_revision, newest_revision, open_engine
from opeka.errors import Refused
from opeka.samples import COLUMNS, unpack
from opeka.storage import check_markers
from opeka.tables import (
    Base,
    BodyWeight,
    CompletedWorkout,
    Conflict,
    CustomWorkout,
    Equipment,
    Exercise,
    InjuryCheck,
    InjuryIllness,
    MonthlyReview,
    PlanChange,
    PlannedWorkout,
    PlanVersion,
    Race,
    RecordRevision,
    RideSampleBlob,
    Series,
    SleepScore,
    StrengthBreak,
    TrainingReadiness,
    TrainingWeek,
    UserStat,
    WeeklyAdjustment,
    WeeklyReview,
    WeightPhase,
    WorkoutEvent,
)

router = APIRouter(prefix="/api/v1")

# Samples are added separately. The other tables hold no training data, and tokens must never be exported.
FILES: dict[str, type[Base]] = {
    "workouts.csv": CompletedWorkout,
    "custom_workouts.csv": CustomWorkout,
    "injury_illness.csv": InjuryIllness,
    "injury_checks.csv": InjuryCheck,
    "strength_breaks.csv": StrengthBreak,
    "exercises.csv": Exercise,
    "body_weight.csv": BodyWeight,
    "sleep_scores.csv": SleepScore,
    "training_readiness.csv": TrainingReadiness,
    "plan_change.csv": PlanChange,
    "series.csv": Series,
    "user_stats.csv": UserStat,
    "weight_phases.csv": WeightPhase,
    "races.csv": Race,
    "training_weeks.csv": TrainingWeek,
    "plan_versions.csv": PlanVersion,
    "planned_workouts.csv": PlannedWorkout,
    "equipment.csv": Equipment,
    "weekly_reviews.csv": WeeklyReview,
    "weekly_adjustments.csv": WeeklyAdjustment,
    "monthly_reviews.csv": MonthlyReview,
    "events.csv": WorkoutEvent,
    "revisions.csv": RecordRevision,
    "conflicts.csv": Conflict,
}


SET_COLUMNS = (
    "workout_id",
    "exercise_number",
    "exercise_id",
    "name",
    "kind",
    "per_side",
    "instead_of",
    "skipped",
    "target_sets",
    "target_reps",
    "target_hold_s",
    "target_weight",
    "weight_unit",
    "set_number",
    "reps",
    "hold_s",
    "weight",
    "done",
)


def set_rows(workout_id: str, sets_json: str) -> Iterator[tuple[Any, ...]]:
    """One row for each set. A skipped exercise without sets still has a row, because skipping matters (STR-6)."""
    for number, exercise in enumerate(json.loads(sets_json), 1):
        about = tuple(exercise.get(name) for name in SET_COLUMNS[2:13])
        for count, one in enumerate(exercise["sets"], 1):
            values = tuple(one.get(name) for name in SET_COLUMNS[14:])
            yield (workout_id, number, *about, count, *values)
        if not exercise["sets"]:
            yield (workout_id, number, *about, None, None, None, None, None)


class _Pipe(io.RawIOBase):
    """Passes on what the zip writes, so the export never has to fit in memory or on a disk."""

    def __init__(self) -> None:
        self._parts: list[bytes] = []

    def writable(self) -> bool:
        return True

    def write(self, data: Any) -> int:
        self._parts.append(bytes(data))
        return len(data)

    def take(self) -> bytes:
        content = b"".join(self._parts)
        self._parts.clear()
        return content


def write_csv(rows: Iterable[Sequence[Any]]) -> bytes:
    """RFC 4180. A missing value is an empty field."""
    text = io.StringIO(newline="")
    csv.writer(text).writerows(rows)
    return text.getvalue().encode()


def export(engine: Engine) -> Iterator[bytes]:
    # One transaction, so the files agree with each other. The samples follow later, because they never change.
    with Session(engine) as session, session.begin():
        tables = {}
        for name, table in FILES.items():
            columns = table.__table__.columns
            rows = session.execute(
                select(*columns).order_by(*(column for column in columns if column.primary_key))
            ).all()
            tables[name] = write_csv([[column.name for column in columns], *rows])
        lifted = session.execute(
            select(CompletedWorkout.id, CompletedWorkout.sets_json)
            .where(CompletedWorkout.sets_json.is_not(None))
            .order_by(CompletedWorkout.id)
        ).all()
        tables["strength_sets.csv"] = write_csv(
            [SET_COLUMNS, *(row for workout_id, sets in lifted for row in set_rows(workout_id, sets or "[]"))]
        )
        rides = session.scalars(select(RideSampleBlob.ride_id).order_by(RideSampleBlob.ride_id)).all()

    pipe = _Pipe()
    with zipfile.ZipFile(pipe, "w", zipfile.ZIP_DEFLATED) as archive:
        for name, content in tables.items():
            archive.writestr(name, content)
            yield pipe.take()
        header = write_csv([COLUMNS])
        with archive.open("samples.csv", "w", force_zip64=True) as samples:
            samples.write(header)
            for ride_id in rides:
                with Session(engine) as session:
                    data = session.get_one(RideSampleBlob, ride_id).data
                samples.write(unpack(data).split(b"\n", 1)[1])
                yield pipe.take()
    yield pipe.take()


def export_beside_the_server(config: Config, to: BinaryIO) -> None:
    """For the command on the server. It only reads, so the server can keep running and no lock is needed."""
    check_markers(config)
    if not config.database.is_file():
        raise Refused(f"There is no database at {config.database}.")
    engine = open_engine(config.database, read_only=True)
    try:
        if current_revision(engine) != newest_revision():
            raise Refused("The database has a different version than this command. Start the updated server first.")
        for part in export(engine):
            to.write(part)
        to.flush()
    finally:
        engine.dispose()


@router.get("/export")
def download_export(server: ServerDep, device_id: DeviceDep) -> StreamingResponse:
    name = f"opeka-{datetime.now(UTC):%Y-%m-%d}.zip"
    return StreamingResponse(
        export(server.engine),
        media_type="application/zip",
        headers={"Content-Disposition": f'attachment; filename="{name}"', "Cache-Control": "no-store"},
    )
