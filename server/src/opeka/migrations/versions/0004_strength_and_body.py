"""Strength exercises and sets, body weight and sleep scores (STR-1, STR-15, WT-1, SLEEP-1)."""

import sqlalchemy as sa
from alembic import op

revision = "0004"
down_revision = "0003"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("completed_workout", sa.Column("sets_json", sa.String, nullable=True))
    op.create_table(
        "exercise",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("kind", sa.String, nullable=False),
        sa.Column("per_side", sa.Boolean, nullable=False),
        sa.Column("sets", sa.Integer, nullable=False),
        sa.Column("reps", sa.Integer, nullable=True),
        sa.Column("hold_s", sa.Integer, nullable=True),
        sa.Column("weight", sa.Double, nullable=True),
        sa.Column("weight_unit", sa.String, nullable=True),
        sa.Column("upper_a_position", sa.Integer, nullable=True),
        sa.Column("upper_b_position", sa.Integer, nullable=True),
        sa.Column("lower_position", sa.Integer, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "body_weight",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("weight", sa.Double, nullable=False),
        sa.Column("weight_unit", sa.String, nullable=False),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "sleep_score",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("score", sa.Integer, nullable=False),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
