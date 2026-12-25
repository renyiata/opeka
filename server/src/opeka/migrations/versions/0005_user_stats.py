"""User stats with their history, and weight phases (UI-9, WT-3)."""

import sqlalchemy as sa
from alembic import op

revision = "0005"
down_revision = "0004"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "user_stat",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("value", sa.Double, nullable=True),
        sa.Column("weight_unit", sa.String, nullable=True),
        sa.Column("text", sa.String, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "weight_phase",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("kind", sa.String, nullable=False),
        sa.Column("start_date", sa.String, nullable=False),
        sa.Column("end_date", sa.String, nullable=False),
        sa.Column("weekly_change", sa.Double, nullable=True),
        sa.Column("weight_unit", sa.String, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
