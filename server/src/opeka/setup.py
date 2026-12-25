"""The init command, the only code that creates a database (SYS-13), and the command to change the password."""

from collections.abc import Callable
from contextlib import closing
from datetime import UTC, datetime

from argon2 import PasswordHasher
from sqlalchemy.orm import Session

from opeka.config import Config
from opeka.database import connect, migrate, open_engine
from opeka.errors import Refused
from opeka.ids import uuid7
from opeka.storage import (
    check_markers,
    integrity_problem,
    journal_of,
    remove_temporary,
    server_lock,
    sync_folder,
    try_storage,
)
from opeka.tables import ServerState

MIN_PASSWORD_LENGTH = 12


def init(config: Config, ask_password: Callable[[], str]) -> None:
    check_markers(config)
    with server_lock(config):
        for path in (config.database, journal_of(config.database)):
            if path.exists():
                raise Refused(f"{path} already exists. init never replaces a database.")
        try_storage(config)

        password_hash = _hash_new_password(ask_password)

        new = config.database.with_name(config.database.name + ".new")
        remove_temporary(new)
        engine = open_engine(new, create=True)
        migrate(engine)
        with Session(engine) as session, session.begin():
            session.add(
                ServerState(
                    id=1,
                    server_id=uuid7(),
                    password_hash=password_hash,
                    created_at=datetime.now(UTC).isoformat(),
                )
            )
        engine.dispose()
        with closing(connect(new)) as db:
            problem = integrity_problem(db)
        if problem is not None:
            raise Refused(f"The new database is damaged: {problem}")
        new.rename(config.database)
        sync_folder(config.data_dir)


def set_password(config: Config, ask_password: Callable[[], str]) -> None:
    """For a lost password. Whoever can run this already controls the server, so the old one is not asked for."""
    check_markers(config)
    with server_lock(config):
        if not config.database.is_file():
            raise Refused(f"There is no database at {config.database}.")
        password_hash = _hash_new_password(ask_password)
        with closing(connect(config.database)) as db:
            db.execute("UPDATE server_state SET password_hash = ?", (password_hash,))


def _hash_new_password(ask_password: Callable[[], str]) -> str:
    password = ask_password()
    if len(password) < MIN_PASSWORD_LENGTH:
        raise Refused(f"The password needs at least {MIN_PASSWORD_LENGTH} characters.")
    return PasswordHasher().hash(password)
