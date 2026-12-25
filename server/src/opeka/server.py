"""What has to be true before the server may answer requests (SYS-13)."""

from collections.abc import Iterator
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path

from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka.backup import make_backup
from opeka.config import Config
from opeka.database import MIGRATIONS, current_revision, knows_revision, migrate, newest_revision, open_engine
from opeka.errors import Refused
from opeka.library import LibraryState, bring_library_up_to_date
from opeka.plans import refresh
from opeka.storage import check_markers, server_lock
from opeka.tables import ServerState


@dataclass(frozen=True)
class Server:
    config: Config
    engine: Engine
    library: LibraryState

    def database_ok(self) -> bool:
        with Session(self.engine) as session:
            return session.scalar(select(ServerState.server_id)) is not None


@contextmanager
def open_server(config: Config, migrations: Path = MIGRATIONS) -> Iterator[Server]:
    check_markers(config)
    with server_lock(config):
        if not config.database.is_file():
            raise Refused(
                f"There is no database at {config.database}. If a restore was interrupted, run restore again. "
                "Run init only for a new installation."
            )
        engine = open_engine(config.database)
        try:
            _bring_up_to_date(config, engine, migrations)
            library = bring_library_up_to_date(config, engine)
            refresh(engine, library.active)
            yield Server(config, engine, library)
        finally:
            engine.dispose()


def _bring_up_to_date(config: Config, engine: Engine, migrations: Path) -> None:
    revision = current_revision(engine)
    if revision is None or not knows_revision(revision, migrations):
        raise Refused(f"This version of the server can't read database version {revision}. Update the server.")
    if revision != newest_revision(migrations):
        make_backup(config)
        migrate(engine, migrations)
