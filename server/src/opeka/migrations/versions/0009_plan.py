"""The season plan (CAL-1, LIB-7)."""

import sqlalchemy as sa
from alembic import op

revision = "0009"
down_revision = "0008"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "plan_version",
        sa.Column("seq", sa.Integer, primary_key=True),
        sa.Column("id", sa.String, nullable=False, unique=True),
        sa.Column("created_at", sa.String, nullable=False),
        sa.Column("status", sa.String, nullable=False),
        sa.Column("first_day", sa.String, nullable=False),
        sa.Column("started", sa.String, nullable=False),
        sa.Column("a_race_date", sa.String, nullable=False),
        sa.Column("library_version_id", sa.String, sa.ForeignKey("library_version.id"), nullable=False),
        sa.Column("inputs_json", sa.String, nullable=False),
        sa.Column("notes_json", sa.String, nullable=False),
        sqlite_autoincrement=True,
    )
    op.create_table(
        "planned_workout",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("plan_version_id", sa.String, sa.ForeignKey("plan_version.id"), nullable=False),
        sa.Column("position", sa.Integer, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("week", sa.Integer, nullable=False),
        sa.Column("part", sa.String, nullable=False),
        sa.Column("sport", sa.String, nullable=False),
        sa.Column("workout", sa.String, nullable=False),
        sa.Column("minutes", sa.Integer, nullable=False),
        sa.Column("hard", sa.Boolean, nullable=False),
        sa.Column("test", sa.Boolean, nullable=False),
        sa.Column("place", sa.String, nullable=True),
        sa.Column("half_sets", sa.Boolean, nullable=False),
        sa.Column("steps_json", sa.String, nullable=False),
    )
    op.create_index("ix_planned_workout_plan_version_id", "planned_workout", ["plan_version_id"])
