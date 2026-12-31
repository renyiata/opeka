"""The restore command. It never deletes anything: the database it replaces is moved aside."""

from contextlib import closing
from datetime import UTC, datetime
from pathlib import Path

from opeka.backup import NAME, copy_database, verify
from opeka.config import Config
from opeka.database import connect, knows_revision
from opeka.errors import Refused
from opeka.ids import uuid7
from opeka.storage import check_markers, journal_of, remove_temporary, server_lock, sync_folder

ASIDE_PREFIX = "before-restore-"


def restore(config: Config, name: str) -> Path | None:
    """Returns the folder that holds the previous database, or None if there was none."""
    check_markers(config)
    with server_lock(config):
        backup = _find(config, name)
        identity = verify(backup)
        if not knows_revision(identity.revision):
            raise Refused(f"{backup.name} was made by a newer version of the server. Update the server first.")

        new = config.database.with_name(config.database.name + ".restore")
        remove_temporary(new)
        copy_database(backup, new, source_read_only=True)
        _give_new_id(new)
        verify(new)

        aside = _move_aside(config)
        new.rename(config.database)
        sync_folder(config.data_dir)
        return aside


def _find(config: Config, name: str) -> Path:
    path = config.backup_dir / name
    if path.parent.resolve() != config.backup_dir.resolve() or not NAME.fullmatch(path.name):
        raise Refused(f"Only a backup in {config.backup_dir} can be restored. Run restore without a file to list them.")
    if path.is_symlink() or not path.is_file():
        raise Refused(f"There is no backup named {path.name}.")
    return path


def _give_new_id(database: Path) -> None:
    """Tells the devices that this database may lack records they already sent (SYS-4)."""
    with closing(connect(database)) as db:
        db.execute("UPDATE server_state SET server_id = ?", (uuid7(),))


def _move_aside(config: Config) -> Path | None:
    """Keeps the database and its journal together, under their own names, so SQLite can still repair it.

    The database moves first. If the journal moved first and the power failed, the server could open a database
    whose unfinished write can no longer be undone.
    """
    database, journal = config.database, journal_of(config.database)
    if not database.exists() and not journal.exists():
        return _newest_aside(config)

    if database.exists():
        # A second restore within the same second must not reuse the folder, so this fails if it exists.
        aside = config.data_dir / f"{ASIDE_PREFIX}{datetime.now(UTC):%Y%m%dT%H%M%S%fZ}"
        aside.mkdir()
        sync_folder(config.data_dir)
        database.rename(aside / database.name)
        sync_folder(aside)
        sync_folder(config.data_dir)
    else:
        # An earlier restore stopped between the two moves. The journal belongs to the database it moved.
        found = _newest_aside(config)
        if found is None or (found / journal.name).exists():
            raise Refused(f"{journal} has no database it belongs to. Move it somewhere safe, then try again.")
        aside = found

    if journal.exists():
        journal.rename(aside / journal.name)
        sync_folder(aside)
        sync_folder(config.data_dir)
    return aside


def _newest_aside(config: Config) -> Path | None:
    folders = sorted(
        path for path in config.data_dir.glob(f"{ASIDE_PREFIX}*") if (path / config.database.name).exists()
    )
    return folders[-1] if folders else None
