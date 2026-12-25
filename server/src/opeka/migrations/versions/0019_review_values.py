"""A review can offer a new FTP or easy run pace (FTP-1, FTP-2, TEST-6)."""

import sqlalchemy as sa
from alembic import op

revision = "0019"
down_revision = "0018"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("weekly_adjustment", sa.Column("stat", sa.String, nullable=True))
    op.add_column("weekly_adjustment", sa.Column("stat_id", sa.String, nullable=True))
