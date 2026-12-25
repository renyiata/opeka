"""Every library that was in use (LIB-4, LIB-6)."""

import sqlalchemy as sa
from alembic import op

revision = "0006"
down_revision = "0005"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "library_version",
        sa.Column("seq", sa.Integer, primary_key=True),
        sa.Column("id", sa.String, nullable=False, unique=True),
        sa.Column("rules_version", sa.String, nullable=False),
        sa.Column("sha256", sa.String, nullable=False),
        sa.Column("content_json", sa.String, nullable=False),
        sa.Column("loaded_at", sa.String, nullable=False),
        sqlite_autoincrement=True,
    )
