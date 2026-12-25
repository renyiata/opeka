"""Devices, completed workouts and everything sync needs."""

import sqlalchemy as sa
from alembic import op

revision = "0002"
down_revision = "0001"
branch_labels = None
depends_on = None


def text(name: str, *, nullable: bool = False, unique: bool = False) -> sa.Column[str]:
    return sa.Column(name, sa.String, nullable=nullable, unique=unique or None)


def number(name: str, *, nullable: bool = False) -> sa.Column[int]:
    return sa.Column(name, sa.Integer, nullable=nullable)


def upgrade() -> None:
    op.create_table(
        "device",
        sa.Column("id", sa.String, primary_key=True),
        text("name"),
        text("token_hash", unique=True),
        text("created_at"),
        text("last_seen_at"),
        text("revoked_at", nullable=True),
    )
    op.create_table(
        "completed_workout",
        sa.Column("id", sa.String, primary_key=True),
        text("revision_id"),
        text("source"),
        text("sport"),
        text("started_at"),
        text("ended_at"),
        text("status"),
        text("end_reason", nullable=True),
        number("rpe", nullable=True),
        number("avg_hr", nullable=True),
        text("notes", nullable=True),
        sa.Column("hidden", sa.Boolean, nullable=False),
        text("workout_id", nullable=True),
        number("workout_version", nullable=True),
        text("workout_json", nullable=True),
        number("ftp_used", nullable=True),
        number("workout_ms", nullable=True),
        number("sample_count", nullable=True),
    )
    op.create_table(
        "workout_event",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("workout_id", sa.String, sa.ForeignKey("completed_workout.id"), nullable=False, index=True),
        number("t_ms"),
        text("type"),
        text("data_json"),
    )
    op.create_table(
        "ride_sample_blob",
        sa.Column("ride_id", sa.String, sa.ForeignKey("completed_workout.id"), primary_key=True),
        text("sha256"),
        sa.Column("data", sa.LargeBinary, nullable=False),
        text("received_at"),
    )
    op.create_table(
        "record_revision",
        sa.Column("seq", sa.Integer, primary_key=True),
        text("id", unique=True),
        text("record_type"),
        sa.Column("record_id", sa.String, nullable=False, index=True),
        text("fields_json"),
        sa.Column("device_id", sa.String, sa.ForeignKey("device.id"), nullable=False),
        text("mutation_id", nullable=True),
        text("created_at"),
        sqlite_autoincrement=True,
    )
    op.create_table(
        "conflict",
        sa.Column("id", sa.String, primary_key=True),
        text("record_type"),
        sa.Column("record_id", sa.String, nullable=False, index=True),
        text("field"),
        text("other_json"),
        sa.Column("device_id", sa.String, sa.ForeignKey("device.id"), nullable=False),
        text("created_at"),
        text("settled_at", nullable=True),
        text("outcome", nullable=True),
    )
    op.create_table(
        "applied_mutation",
        sa.Column("mutation_id", sa.String, primary_key=True),
        text("request_sha256"),
        text("result_json"),
        text("applied_at"),
    )
    op.create_table(
        "change_log",
        sa.Column("seq", sa.Integer, primary_key=True),
        text("record_type"),
        text("record_id"),
        sqlite_autoincrement=True,
    )
