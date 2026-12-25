"""Run by Alembic. The connection and its transaction come from opeka.database.migrate."""

from alembic import context

from opeka.tables import Base

context.configure(
    connection=context.config.attributes["connection"],
    target_metadata=Base.metadata,
    transactional_ddl=False,
)
context.run_migrations()
