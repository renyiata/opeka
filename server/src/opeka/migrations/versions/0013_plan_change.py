"""What the user changed in the plan: moved or removed workouts (CAL-4)."""

import sqlalchemy as sa
from alembic import op

revision = "0013"
down_revision = "0012"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "plan_change",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("name", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=True),
        sa.Column("part", sa.String, nullable=True),
        sa.Column("removed", sa.Boolean, nullable=False),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
