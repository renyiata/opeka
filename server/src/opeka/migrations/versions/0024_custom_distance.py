"""The distance of a custom swim or run (CUST-7)."""

import sqlalchemy as sa
from alembic import op

revision = "0024"
down_revision = "0023"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("custom_workout", sa.Column("distance_m", sa.Double, nullable=True))
