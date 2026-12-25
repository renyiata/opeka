"""Removes a field that no released app ever sent (LOG-10)."""

from alembic import op

revision = "0015"
down_revision = "0014"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.drop_column("completed_workout", "threshold_hr")
