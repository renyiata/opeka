"""The highest heart rate of a workout, and that of its threshold blocks (LOG-10)."""

import sqlalchemy as sa
from alembic import op

revision = "0014"
down_revision = "0013"
branch_labels = None
depends_on = None


def upgrade() -> None:
    for name in ("max_hr", "threshold_hr"):
        op.add_column("completed_workout", sa.Column(name, sa.Integer, nullable=True))
