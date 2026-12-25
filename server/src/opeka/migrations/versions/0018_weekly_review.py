"""The weekly review and its adjustments (REV-1, ADJ-6)."""

import sqlalchemy as sa
from alembic import op

revision = "0018"
down_revision = "0017"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "weekly_review",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("monday", sa.String, nullable=False, unique=True),
        sa.Column("library_version_id", sa.String, sa.ForeignKey("library_version.id"), nullable=False),
        sa.Column("facts_json", sa.String, nullable=False),
        sa.Column("created_at", sa.String, nullable=False),
        sa.Column("updated_at", sa.String, nullable=False),
    )
    op.create_table(
        "weekly_adjustment",
        sa.Column("id", sa.String, primary_key=True),
        sa.Column("review_id", sa.String, sa.ForeignKey("weekly_review.id"), nullable=False, index=True),
        sa.Column("subject", sa.String, nullable=False),
        sa.Column("sport", sa.String, nullable=False),
        sa.Column("zone", sa.String, nullable=False),
        sa.Column("change", sa.String, nullable=False),
        sa.Column("status", sa.String, nullable=False),
        sa.Column("title", sa.String, nullable=False),
        sa.Column("before", sa.String, nullable=False),
        sa.Column("after", sa.String, nullable=False),
        sa.Column("reason", sa.String, nullable=False),
        sa.Column("exercise_id", sa.String, nullable=True),
        sa.Column("old_value", sa.Double, nullable=True),
        sa.Column("new_value", sa.Double, nullable=True),
        sa.Column("answered_at", sa.String, nullable=True),
        sa.UniqueConstraint("review_id", "subject"),
    )
