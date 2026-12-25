"""Training Readiness, the third reading of the morning (SLEEP-3)."""

import sqlalchemy as sa
from alembic import op

revision = "0008"
down_revision = "0007"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "training_readiness",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("score", sa.Integer, nullable=False),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
