"""Shoes, chain, tires and brakes (GEAR-1 to GEAR-6)."""

import sqlalchemy as sa
from alembic import op

revision = "0022"
down_revision = "0021"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "equipment",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("kind", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("lifespan_m", sa.Double, nullable=True),
        sa.Column("start_m", sa.Double, nullable=False),
        sa.Column("start_date", sa.String, nullable=True),
        sa.Column("brake_type", sa.String, nullable=True),
        sa.Column("checked_m", sa.Double, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.add_column("completed_workout", sa.Column("shoe_id", sa.String, nullable=True))
    op.add_column("weekly_review", sa.Column("equipment_json", sa.String, nullable=True))
