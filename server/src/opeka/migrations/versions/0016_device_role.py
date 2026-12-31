"""What a device may do, and rides that still need a reason (SYS-18, SYS-21)."""

import sqlalchemy as sa
from alembic import op

revision = "0016"
down_revision = "0015"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("device", sa.Column("role", sa.String, nullable=True))
    # Until now every device logged in with the user's password. A role is never assumed anywhere else.
    op.execute("UPDATE device SET role = 'full'")
    op.add_column("completed_workout", sa.Column("reason_needed", sa.Boolean, nullable=True))
