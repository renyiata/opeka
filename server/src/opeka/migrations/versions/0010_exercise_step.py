"""How much a strength exercise changes at a time (STR-10)."""

import sqlalchemy as sa
from alembic import op

revision = "0010"
down_revision = "0009"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("exercise", sa.Column("step", sa.Double, nullable=True))
