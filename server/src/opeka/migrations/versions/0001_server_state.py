"""The identity of this database and the login password."""

import sqlalchemy as sa
from alembic import op

revision = "0001"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "server_state",
        sa.Column("id", sa.Integer, sa.CheckConstraint("id = 1", name="only_one_row"), primary_key=True),
        sa.Column("server_id", sa.String, nullable=False),
        sa.Column("password_hash", sa.String, nullable=False),
        sa.Column("created_at", sa.String, nullable=False),
    )
