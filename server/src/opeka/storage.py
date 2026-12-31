"""Checks that the storage is the right one and safe for SQLite (SYS-13)."""

import fcntl
import json
import os
import secrets
import sqlite3
import subprocess
import sys
from collections.abc import Iterator
from contextlib import closing, contextmanager
from pathlib import Path

from opeka.config import Config
from opeka.errors import Refused

MARKER = ".opeka-storage"
LOCK_NAME = ".opeka-server.lock"
TEST_NAME = ".opeka-storage-test.db"
PROBE_TIMEOUT_S = 30


def check_markers(config: Config) -> None:
    """The markers live on the encrypted storage, so they are missing while it is locked. Writes nothing."""
    for folder in (config.data_dir, config.backup_dir):
        try:
            found = (folder / MARKER).is_file()
        except OSError:
            found = False
        if not found:
            raise Refused(f"Encrypted storage is not available: {folder / MARKER} is missing. Nothing was written.")


@contextmanager
def server_lock(config: Config) -> Iterator[None]:
    """Held by the one process that may use the database. The system releases it if that process dies."""
    fd = os.open(config.data_dir / LOCK_NAME, os.O_RDWR | os.O_CREAT | os.O_CLOEXEC, 0o600)
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Refused("Another Opeka process is using the database. Stop the server first.") from None
        yield
    finally:
        os.close(fd)


def sync_folder(folder: Path) -> None:
    """Makes sure that a rename in this folder survives a crash."""
    fd = os.open(folder, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def journal_of(database: Path) -> Path:
    return database.with_name(database.name + "-journal")


def remove_temporary(database: Path) -> None:
    """Deletes files this program made under a temporary name. Never call it with a real database."""
    for path in (database, journal_of(database)):
        path.unlink(missing_ok=True)


def try_storage(config: Config) -> None:
    """Proves on the real folder that SQLite can save, read back and lock. Call it while holding the server lock."""
    path = config.data_dir / TEST_NAME
    remove_temporary(path)
    try:
        _run_test(path, config)
    except (OSError, sqlite3.Error, subprocess.SubprocessError, ValueError) as error:
        raise Refused(f"The storage test failed: {error}") from error
    finally:
        remove_temporary(path)


def _run_test(path: Path, config: Config) -> None:
    rows = [(n, secrets.token_bytes(4096)) for n in range(100)]
    with closing(_connect(path)) as db:
        db.execute("BEGIN IMMEDIATE")
        db.execute("CREATE TABLE test (id INTEGER PRIMARY KEY, data BLOB NOT NULL)")
        db.executemany("INSERT INTO test VALUES (?, ?)", rows)
        db.execute("COMMIT")

    with closing(_connect(path)) as db:
        if read_test_rows(db) != rows:
            raise Refused("The storage test failed: what was read back differs from what was written.")
        problem = integrity_problem(db)
        if problem is not None:
            raise Refused(f"The storage test failed: integrity check: {problem}")

        db.execute("BEGIN EXCLUSIVE")
        db.execute("INSERT INTO test VALUES (1000, x'00')")
        during = probe(path, config.data_dir / LOCK_NAME)
        db.execute("ROLLBACK")
        if during != {"read": "locked", "write": "locked", "server_lock": "locked"}:
            raise Refused(f"The storage test failed: a second process was not locked out during a write: {during}")
        if read_test_rows(db) != rows:
            raise Refused("The storage test failed: an undone write was not undone.")

    # The same process must get in now. Otherwise an error kept it out, and not the lock.
    after = probe(path, config.data_dir / LOCK_NAME)
    if after != {"read": "ok", "write": "ok", "server_lock": "locked"}:
        raise Refused(f"The storage test failed: a second process could not use the database afterwards: {after}")


def _connect(path: Path) -> sqlite3.Connection:
    db = sqlite3.connect(path, isolation_level=None)
    mode = db.execute("PRAGMA journal_mode=DELETE").fetchone()[0]
    db.execute("PRAGMA synchronous=FULL")
    if mode != "delete":
        db.close()
        raise Refused(f"The storage test failed: journal mode is {mode}, not delete.")
    return db


def read_test_rows(db: sqlite3.Connection) -> list[tuple[int, bytes]]:
    return db.execute("SELECT id, data FROM test ORDER BY id").fetchall()


def integrity_problem(db: sqlite3.Connection) -> str | None:
    result = [str(row[0]) for row in db.execute("PRAGMA integrity_check").fetchall()]
    return None if result == ["ok"] else "; ".join(result[:3]) or "no result"


def probe(database: Path, lock: Path) -> dict[str, str]:
    """Runs in a separate process: SQLite tracks locks itself within one, so that would not test the storage."""
    done = subprocess.run(
        [sys.executable, "-m", "opeka.storage_probe", str(database), str(lock)],
        capture_output=True,
        text=True,
        timeout=PROBE_TIMEOUT_S,
        check=True,
    )
    result: dict[str, str] = json.loads(done.stdout)
    return result
