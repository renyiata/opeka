"""Whether the user started a race (CAL-17)."""

import sqlalchemy as sa
from alembic import op

revision = "0023"
down_revision = "0022"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("race", sa.Column("not_started", sa.Boolean, nullable=True))
