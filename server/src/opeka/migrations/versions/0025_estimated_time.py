"""Whether the time of a logged workout is only the planned one (LOG-2)."""

import sqlalchemy as sa
from alembic import op

revision = "0025"
down_revision = "0024"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("completed_workout", sa.Column("duration_estimated", sa.Boolean, nullable=True))
