"""Verified backups in /backups (SYS-11). A file gets its final name only after it passed every check."""

import logging
import os
import re
import sqlite3
import threading
from collections.abc import Callable, Hashable
from contextlib import closing
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

from opeka.config import Config
from opeka.database import connect
from opeka.errors import Refused
from opeka.storage import check_markers, integrity_problem, remove_temporary, sync_folder

log = logging.getLogger("opeka")

HOME = ZoneInfo(os.environ.get("OPEKA_TIMEZONE") or "UTC")
NAME = re.compile(r"opeka-(\d{8}T\d{6}Z)\.db")
TIME_FORMAT = "%Y%m%dT%H%M%SZ"
PARTIAL_NAME = "opeka.db.partial"

KEEP_DAILY = 14
KEEP_WEEKLY = 8
KEEP_MONTHLY = 12

DUE_AFTER = timedelta(hours=24)
# Two backups are up to 25 hours apart when clocks go back. The extra hour covers the retries.
LATE_AFTER = timedelta(hours=26)


@dataclass(frozen=True)
class Backup:
    path: Path
    made_at: datetime


@dataclass(frozen=True)
class DatabaseIdentity:
    server_id: str
    revision: str


def verify(path: Path) -> DatabaseIdentity:
    """Reads the whole database without changing it. Raises Refused if anything is wrong with it."""
    try:
        with closing(connect(path, read_only=True)) as db:
            problem = integrity_problem(db)
            if problem is None and db.execute("PRAGMA foreign_key_check").fetchone() is not None:
                problem = "records are missing that others refer to"
            if problem is not None:
                raise Refused(f"{path.name} is damaged: {problem}")
            server_id = db.execute("SELECT server_id FROM server_state").fetchone()
            revision = db.execute("SELECT version_num FROM alembic_version").fetchone()
    except sqlite3.Error as error:
        raise Refused(f"{path.name} is not a usable Opeka database: {error}") from error
    if server_id is None or revision is None:
        raise Refused(f"{path.name} is not a complete Opeka database.")
    return DatabaseIdentity(server_id[0], revision[0])


def copy_database(source: Path, target: Path, *, source_read_only: bool = False) -> None:
    """SQLite's online backup: a consistent copy, even while the server is writing."""
    with closing(connect(source, read_only=source_read_only)) as old, closing(connect(target, create=True)) as new:
        old.backup(new)
    fd = os.open(target, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def list_backups(config: Config) -> list[Backup]:
    """Newest first. Unfinished files and anything else in the folder are left out."""
    found = [
        Backup(path, datetime.strptime(match[1], TIME_FORMAT).replace(tzinfo=UTC))
        for path in config.backup_dir.iterdir()
        if (match := NAME.fullmatch(path.name)) and path.is_file() and not path.is_symlink()
    ]
    return sorted(found, key=lambda backup: backup.made_at, reverse=True)


_one_at_a_time = threading.Lock()


def make_backup(config: Config, now: datetime | None = None) -> Backup:
    """The nightly one and one that a device asks for use the same temporary file, so they wait for each other."""
    with _one_at_a_time:
        return _make_backup(config, now)


def _make_backup(config: Config, now: datetime | None) -> Backup:
    check_markers(config)
    made_at = (now or datetime.now(UTC)).astimezone(UTC).replace(microsecond=0)
    final = config.backup_dir / f"opeka-{made_at.strftime(TIME_FORMAT)}.db"
    if final.exists():
        raise Refused(f"{final.name} already exists.")

    partial = config.backup_dir / PARTIAL_NAME
    remove_temporary(partial)
    try:
        copy_database(config.database, partial)
        verify(partial)
        partial.rename(final)
    finally:
        remove_temporary(partial)
    sync_folder(config.backup_dir)
    log.info("Backup %s passed its checks.", final.name)
    delete_old_backups(config)
    return Backup(final, made_at)


def delete_old_backups(config: Config) -> None:
    backups = list_backups(config)
    keep = backups_to_keep(backups)
    for backup in backups:
        if backup not in keep:
            backup.path.unlink()
            log.info("Deleted old backup %s.", backup.path.name)


def backups_to_keep(backups: list[Backup]) -> set[Backup]:
    """The newest backup of each of the latest days, weeks and months that have one, so a gap costs nothing."""

    def newest_of_each(period: Callable[[datetime], Hashable], count: int) -> list[Backup]:
        newest: dict[Hashable, Backup] = {}
        for backup in sorted(backups, key=lambda backup: backup.made_at, reverse=True):
            newest.setdefault(period(backup.made_at.astimezone(HOME)), backup)
        return list(newest.values())[:count]

    return {
        *newest_of_each(lambda time: time.date(), KEEP_DAILY),
        *newest_of_each(lambda time: time.isocalendar()[:2], KEEP_WEEKLY),
        *newest_of_each(lambda time: (time.year, time.month), KEEP_MONTHLY),
    }


def backup_age(config: Config, now: datetime | None = None) -> timedelta | None:
    """How old the newest verified backup is, or None if there is none."""
    backups = list_backups(config)
    return (now or datetime.now(UTC)) - backups[0].made_at if backups else None
