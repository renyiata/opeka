"""How a race went (RACE-1)."""

import sqlalchemy as sa
from alembic import op

revision = "0011"
down_revision = "0010"
branch_labels = None
depends_on = None


def upgrade() -> None:
    for name in ("swim_s", "t1_s", "bike_s", "t2_s", "run_s"):
        op.add_column("race", sa.Column(name, sa.Integer, nullable=True))
