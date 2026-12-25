"""What a custom workout took from its template (CUST-2)."""

import sqlalchemy as sa
from alembic import op

revision = "0017"
down_revision = "0016"
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.add_column("custom_workout", sa.Column("template_json", sa.String, nullable=True))
