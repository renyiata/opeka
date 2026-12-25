"""Workouts logged by hand, custom workouts, and injury, illness and travel (LOG-1 to LOG-9, CUST-1 to CUST-7)."""

import sqlalchemy as sa
from alembic import op

revision = "0003"
down_revision = "0002"
branch_labels = None
depends_on = None

TEXT = ("local_date", "heat", "water", "fuel_notes", "rpe_reason", "plan_id", "plan_json")
WHOLE = ("duration_s", "carbs_g", "fluids_ml", "sodium_mg")


def upgrade() -> None:
    # Never rebuild this table: samples and events refer to it, and foreign keys can't be switched off in a
    # transaction. So its columns are changed in place.
    op.execute("ALTER TABLE completed_workout RENAME COLUMN hidden TO deleted")
    for name in ("started_at", "ended_at"):
        # A workout logged by hand has no time of day, so these may now be null.
        op.execute(f"ALTER TABLE completed_workout ADD COLUMN {name}_new VARCHAR")
        op.execute(f"UPDATE completed_workout SET {name}_new = {name}")
        op.execute(f"ALTER TABLE completed_workout DROP COLUMN {name}")
        op.execute(f"ALTER TABLE completed_workout RENAME COLUMN {name}_new TO {name}")
    for name in TEXT:
        op.add_column("completed_workout", sa.Column(name, sa.String, nullable=True))
    for name in WHOLE:
        op.add_column("completed_workout", sa.Column(name, sa.Integer, nullable=True))
    for name in ("distance_m", "elevation_m"):
        op.add_column("completed_workout", sa.Column(name, sa.Double, nullable=True))
    op.add_column("completed_workout", sa.Column("rpe_confirmed", sa.Boolean, nullable=True))

    op.create_table(
        "custom_workout",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("sport", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("duration_s", sa.Integer, nullable=False),
        sa.Column("target_rpe", sa.Double, nullable=True),
        sa.Column("workout_json", sa.String, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "injury_illness",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("kind", sa.String, nullable=False),
        sa.Column("start_date", sa.String, nullable=False),
        sa.Column("end_date", sa.String, nullable=True),
        sa.Column("location", sa.String, nullable=True),
        sa.Column("side", sa.String, nullable=True),
        sa.Column("severity", sa.Integer, nullable=True),
        sa.Column("notes", sa.String, nullable=True),
        sa.Column("workout_id", sa.String, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
