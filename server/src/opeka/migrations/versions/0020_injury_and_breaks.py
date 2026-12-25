"""Injury check-ins, being cleared to train, breaks and the time split (PAIN-1 to PAIN-5, STR-9, TIME-3)."""

import sqlalchemy as sa
from alembic import op

revision = "0020"
down_revision = "0019"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "injury_check",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("injury_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("severity", sa.Integer, nullable=False),
        sa.Column("walking", sa.Boolean, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
    op.create_table(
        "strength_break",
        sa.Column("missed_on", sa.String, primary_key=True),
        sa.Column("percent", sa.Double, nullable=False),
        sa.Column("weights_json", sa.String, nullable=False),
    )
    op.add_column("injury_illness", sa.Column("fever", sa.Boolean, nullable=True))
    op.add_column("injury_illness", sa.Column("cleared_on", sa.String, nullable=True))
    op.add_column("injury_illness", sa.Column("not_cleared_on", sa.String, nullable=True))
    op.add_column("planned_workout", sa.Column("note", sa.String, nullable=True))
    op.add_column("planned_workout", sa.Column("slower_percent", sa.Double, nullable=True))
    op.add_column("planned_workout", sa.Column("fewer_sets", sa.Integer, nullable=True))
    op.add_column("weekly_adjustment", sa.Column("detail_json", sa.String, nullable=True))
