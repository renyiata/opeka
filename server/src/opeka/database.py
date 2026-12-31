"""The connection to SQLite. The settings follow docs/architecture.md section 7."""

import sqlite3
from pathlib import Path

from alembic import command
from alembic.config import Config as AlembicConfig
from alembic.runtime.migration import MigrationContext
from alembic.script import ScriptDirectory
from sqlalchemy import Engine, create_engine, event
from sqlalchemy.pool import NullPool

from opeka.errors import Refused

MIGRATIONS = Path(__file__).parent / "migrations"
BUSY_TIMEOUT_S = 5
FULL = 2


def connect(path: Path, *, create: bool = False, read_only: bool = False) -> sqlite3.Connection:
    """Opens an existing database. Without `create`, a missing file is an error and never a new, empty database."""
    mode = "ro" if read_only else "rwc" if create else "rw"
    db = sqlite3.connect(
        f"{path.absolute().as_uri()}?mode={mode}",
        uri=True,
        timeout=BUSY_TIMEOUT_S,
        isolation_level=None,
        check_same_thread=False,
    )
    try:
        db.execute("PRAGMA temp_store=MEMORY")
        db.execute("PRAGMA foreign_keys=ON")
        if not read_only:
            db.execute("PRAGMA journal_mode=DELETE")
            db.execute("PRAGMA synchronous=FULL")
            check_settings(db)
    except BaseException:
        db.close()
        raise
    return db


def check_settings(db: sqlite3.Connection) -> None:
    journal = db.execute("PRAGMA journal_mode").fetchone()[0]
    synchronous = db.execute("PRAGMA synchronous").fetchone()[0]
    if journal != "delete" or synchronous != FULL:
        raise Refused(f"Unsafe database settings: journal_mode={journal}, synchronous={synchronous}")


def open_engine(path: Path, *, create: bool = False, read_only: bool = False) -> Engine:
    engine = create_engine(
        "sqlite://", creator=lambda: connect(path, create=create, read_only=read_only), poolclass=NullPool
    )

    # sqlite3 doesn't start transactions automatically here, so table changes roll back too. IMMEDIATE takes the write
    # lock at the start, so a transaction can't fail halfway because another one got in first. Reading alone neither
    # needs nor may take it.
    @event.listens_for(engine, "begin")
    def _begin(connection: object) -> None:
        connection.exec_driver_sql("BEGIN" if read_only else "BEGIN IMMEDIATE")  # type: ignore[attr-defined]

    return engine


def _alembic(migrations: Path) -> AlembicConfig:
    config = AlembicConfig()
    config.set_main_option("script_location", str(migrations).replace("%", "%%"))
    config.set_main_option("path_separator", "os")
    return config


def newest_revision(migrations: Path = MIGRATIONS) -> str | None:
    return ScriptDirectory.from_config(_alembic(migrations)).get_current_head()


def knows_revision(revision: str, migrations: Path = MIGRATIONS) -> bool:
    return any(
        known.revision == revision for known in ScriptDirectory.from_config(_alembic(migrations)).walk_revisions()
    )


def current_revision(engine: Engine) -> str | None:
    with engine.connect() as connection:
        return MigrationContext.configure(connection).get_current_revision()


def migrate(engine: Engine, migrations: Path = MIGRATIONS) -> None:
    """Applies every missing migration in one transaction: all of them or none."""
    config = _alembic(migrations)
    with engine.begin() as connection:
        config.attributes["connection"] = connection
        command.upgrade(config, "head")
