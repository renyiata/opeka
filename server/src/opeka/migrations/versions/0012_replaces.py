"""The planned workout that a custom one takes the place of (CUST-1)."""

import sqlalchemy as sa
from alembic import op

revision = "0012"
down_revision = "0011"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("custom_workout", sa.Column("replaces_id", sa.String, nullable=True))
