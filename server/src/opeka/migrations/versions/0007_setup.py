"""Races, and the training before the plan starts (CAL-12)."""

import sqlalchemy as sa
from alembic import op

revision = "0007"
down_revision = "0006"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "race",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("priority", sa.String, nullable=False),
        sa.Column("swim_m", sa.Double, nullable=True),
        sa.Column("bike_m", sa.Double, nullable=True),
        sa.Column("run_m", sa.Double, nullable=True),
        sa.Column("climb_m", sa.Double, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "training_week",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("normal", sa.Boolean, nullable=False),
        sa.Column("swim_sessions", sa.Integer, nullable=True),
        sa.Column("swim_s", sa.Integer, nullable=True),
        sa.Column("bike_sessions", sa.Integer, nullable=True),
        sa.Column("bike_s", sa.Integer, nullable=True),
        sa.Column("run_sessions", sa.Integer, nullable=True),
        sa.Column("run_s", sa.Integer, nullable=True),
        sa.Column("strength_sessions", sa.Integer, nullable=True),
        sa.Column("strength_s", sa.Integer, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
