"""Monthly reviews, and the user's answers about a stall (REV-9, PROG-6)."""

import sqlalchemy as sa
from alembic import op

revision = "0021"
down_revision = "0020"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "monthly_review",
        sa.Column("month", sa.String, primary_key=True),
        sa.Column("library_version_id", sa.String, sa.ForeignKey("library_version.id"), nullable=False),
        sa.Column("facts_json", sa.String, nullable=False),
        sa.Column("created_at", sa.String, nullable=False),
        sa.Column("updated_at", sa.String, nullable=False),
    )
    op.add_column("weekly_review", sa.Column("stall_json", sa.String, nullable=True))
