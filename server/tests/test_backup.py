import sqlite3
import threading
from contextlib import closing
from datetime import UTC, datetime, timedelta
from pathlib import Path

import pytest
from conftest import run, snapshot
from fastapi.testclient import TestClient

from opeka import backup, server
from opeka.app import create_app
from opeka.backup import (
    PARTIAL_NAME,
    Backup,
    backups_to_keep,
    list_backups,
    make_backup,
    verify,
)
from opeka.clock import home
from opeka.config import Config
from opeka.database import connect, newest_revision
from opeka.errors import Refused
from opeka.server import open_server
from opeka.storage import MARKER

NOON = datetime(2027, 1, 10, 17, 0, tzinfo=UTC)


def damage(path: Path) -> None:
    """Overwrites the middle of the file, as a bad disk or a torn copy would."""
    content = bytearray(path.read_bytes())
    content[4096:] = b"\xa5" * (len(content) - 4096)
    path.write_bytes(content)


# SYS-11
def test_a_backup_is_complete_and_leaves_no_other_files(ready: Config) -> None:
    made = make_backup(ready, NOON)
    assert made.path.name == "opeka-20270110T170000Z.db"
    assert verify(made.path) == verify(ready.database)
    assert {path.name for path in ready.backup_dir.iterdir()} == {MARKER, made.path.name}


def test_verifying_does_not_change_a_backup(ready: Config) -> None:
    made = make_backup(ready, NOON)
    before = snapshot(ready.backup_dir)
    verify(made.path)
    assert snapshot(ready.backup_dir) == before


# SYS-11: only a copy that passed its check counts.
def test_a_damaged_copy_never_counts(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    good = make_backup(ready, NOON)
    copy = backup.copy_database

    def copy_badly(source: Path, target: Path) -> None:
        copy(source, target)
        damage(target)

    monkeypatch.setattr(backup, "copy_database", copy_badly)
    with pytest.raises(Refused):
        make_backup(ready, NOON + timedelta(days=1))
    assert [found.path for found in list_backups(ready)] == [good.path]
    assert not (ready.backup_dir / PARTIAL_NAME).exists()


def test_a_copy_cut_short_never_counts(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    def fail(source: Path, target: Path) -> None:
        target.write_bytes(source.read_bytes()[:5000])
        raise OSError("No space left on device")

    monkeypatch.setattr(backup, "copy_database", fail)
    with pytest.raises(OSError, match="No space"):
        make_backup(ready, NOON)
    assert list_backups(ready) == []


def test_a_leftover_from_a_power_cut_is_replaced(ready: Config) -> None:
    (ready.backup_dir / PARTIAL_NAME).write_bytes(b"half a file")
    assert list_backups(ready) == []
    make_backup(ready, NOON)
    assert len(list_backups(ready)) == 1


@pytest.mark.parametrize("missing", ["data_dir", "backup_dir"])
def test_no_backup_while_storage_is_locked(ready: Config, missing: str) -> None:
    (getattr(ready, missing) / MARKER).unlink()
    before = snapshot(ready.data_dir.parent)
    with pytest.raises(Refused, match="Encrypted storage"):
        make_backup(ready, NOON)
    assert snapshot(ready.data_dir.parent) == before


def test_a_backup_during_writes_is_consistent(ready: Config) -> None:
    with closing(connect(ready.database)) as db:
        db.execute("CREATE TABLE pairs (a INTEGER, b INTEGER)")
    stop = threading.Event()
    failures: list[Exception] = []

    def write() -> None:
        try:
            with closing(connect(ready.database)) as db:
                n = 0
                while not stop.is_set():
                    n += 1
                    db.execute("BEGIN IMMEDIATE")
                    db.execute("INSERT INTO pairs (a) VALUES (?)", (n,))
                    db.execute("UPDATE pairs SET b = a WHERE a = ?", (n,))
                    db.execute("COMMIT")
                    # Between two requests, others get their turn. Without a pause, a slow disk is locked all the time.
                    stop.wait(0.01)
        except Exception as error:
            failures.append(error)

    writer = threading.Thread(target=write)
    writer.start()
    try:
        made = [make_backup(ready, NOON + timedelta(seconds=n)) for n in range(5)]
    finally:
        stop.set()
        writer.join()
    assert failures == []
    newest = made[-1].path
    with closing(sqlite3.connect(newest)) as db:
        assert db.execute("SELECT count(*) FROM pairs WHERE b IS NULL").fetchone() == (0,)


def daily(count: int, first: datetime) -> list[Backup]:
    return [Backup(Path(str(n)), first + timedelta(days=n)) for n in range(count)]


def test_retention_keeps_14_days_8_weeks_and_12_months() -> None:
    backups = daily(730, datetime(2027, 1, 1, 7, 0, tzinfo=UTC))
    kept = sorted(backup.made_at.astimezone(home()).date() for backup in backups_to_keep(backups))
    days = [backup.made_at.astimezone(home()).date() for backup in backups]
    assert kept[-14:] == days[-14:]
    assert len({day.isocalendar()[:2] for day in kept if day >= days[-50]}) == 8
    assert len({(day.year, day.month) for day in kept}) == 12
    assert len(kept) <= 14 + 8 + 12


def test_retention_counts_days_that_have_a_backup() -> None:
    """After months without the server, the old backups are still there."""
    old = daily(14, datetime(2027, 1, 1, 7, 0, tzinfo=UTC))
    new = Backup(Path("new"), datetime(2027, 12, 1, 7, 0, tzinfo=UTC))
    assert backups_to_keep([*old, new]) == {*old[1:], new}


def test_only_backups_are_ever_deleted(ready: Config) -> None:
    others = [
        "notes.txt",
        "opeka.db",
        "opeka-20200101T000000Z.db.partial",
        "copy-opeka-20200101T000000Z.db",
    ]
    for name in others:
        (ready.backup_dir / name).write_text("keep me")
    for n in range(20):
        make_backup(ready, NOON + timedelta(days=n))
    names = {path.name for path in ready.backup_dir.iterdir()}
    assert names.issuperset(others)
    assert "opeka-20270129T170000Z.db" in names
    assert len(list_backups(ready)) < 20


def add_migration(folder: Path, statement: str) -> Path:
    from test_server import copy_migrations

    migrations = copy_migrations(folder)
    (migrations / "versions" / "9999_test.py").write_text(
        f"from alembic import op\nrevision = '9999'\ndown_revision = '{newest_revision()}'\n"
        f"def upgrade():\n    op.execute({statement!r})\n"
    )
    return migrations


# SYS-11
def test_a_migration_starts_with_a_verified_backup(ready: Config, tmp_path: Path) -> None:
    with open_server(ready, add_migration(tmp_path, "CREATE TABLE added (id INTEGER)")):
        pass
    assert verify(ready.database).revision == "9999"
    assert [verify(found.path).revision for found in list_backups(ready)] == [newest_revision()]


def test_no_migration_without_a_backup(ready: Config, tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    def fail(config: Config) -> None:
        raise Refused("The backup is damaged")

    monkeypatch.setattr(server, "make_backup", fail)
    migrations = add_migration(tmp_path, "CREATE TABLE added (id INTEGER)")
    with pytest.raises(Refused, match="damaged"), open_server(ready, migrations):
        pass
    assert verify(ready.database).revision == newest_revision()


def test_the_server_does_not_start_after_a_failed_migration(ready: Config, tmp_path: Path) -> None:
    migrations = add_migration(tmp_path, "INSERT INTO missing_table VALUES (1)")
    with pytest.raises(Exception, match="missing_table"), open_server(ready, migrations):
        pytest.fail("The server started")
    assert verify(ready.database).revision == newest_revision()
    assert len(list_backups(ready)) == 1


@pytest.mark.parametrize(("hours", "expected"), [(1, "ok"), (25, "ok"), (27, "late")])
def test_health_shows_a_late_backup(ready: Config, monkeypatch: pytest.MonkeyPatch, hours: int, expected: str) -> None:
    make_backup(ready, datetime.now(UTC) - timedelta(hours=hours))
    monkeypatch.setattr("opeka.app.keep_backed_up", _do_nothing)
    with TestClient(create_app(lambda: open_server(ready))) as client:
        response = client.get("/api/v1/health")
    assert response.status_code == 200
    assert response.json()["backup"] == expected
    # An uptime monitor looks for this exact text.
    assert ('"backup":"ok"' in response.text) == (expected == "ok")


async def _do_nothing(config: Config) -> None:
    pass


def test_the_first_start_makes_a_backup(ready: Config) -> None:
    with TestClient(create_app(lambda: open_server(ready))) as client:
        for _ in range(200):
            if client.get("/api/v1/health").json()["backup"] == "ok":
                break
            threading.Event().wait(0.05)
    assert len(list_backups(ready)) == 1


def test_the_list_shows_local_times(ready: Config) -> None:
    make_backup(ready, NOON)
    done = run(ready, "restore")
    assert done.stdout == "opeka-20270110T170000Z.db  Sun 2027-01-10 11:00 CST\n"
