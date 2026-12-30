"""The seasons after the one I am in (CAL-28), the order of a day (CAL-4), and workouts that repeat (CAL-31)."""

import sqlalchemy as sa
from alembic import op

revision = "0026"
down_revision = "0025"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("plan_version", sa.Column("later_json", sa.String, nullable=True))
    op.add_column("plan_change", sa.Column("place", sa.Integer, nullable=True))
    op.create_table(
        "series",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("revision_id", sa.String, nullable=False),
        sa.Column("kind", sa.String, nullable=False),
        sa.Column("sport", sa.String, nullable=False),
        sa.Column("local_date", sa.String, nullable=False),
        sa.Column("custom_json", sa.String, nullable=True),
        sa.Column("conflicts", sa.String, nullable=True),
        sa.Column("deleted", sa.Boolean, nullable=False),
    )
