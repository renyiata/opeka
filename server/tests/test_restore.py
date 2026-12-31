import subprocess
import sys
from contextlib import closing
from datetime import UTC, datetime, timedelta
from pathlib import Path

import pytest
from conftest import run, snapshot
from test_backup import damage

from opeka import restore as restore_module
from opeka.backup import copy_database, list_backups, make_backup, verify
from opeka.config import Config
from opeka.database import connect
from opeka.errors import Refused
from opeka.restore import restore
from opeka.server import open_server
from opeka.storage import MARKER, journal_of, server_lock

NOON = datetime(2027, 1, 10, 17, 0, tzinfo=UTC)


def write_note(path: Path, note: str) -> None:
    with closing(connect(path)) as db:
        db.execute("CREATE TABLE IF NOT EXISTS note (text TEXT)")
        db.execute("DELETE FROM note")
        db.execute("INSERT INTO note VALUES (?)", (note,))


def read_note(path: Path) -> str:
    with closing(connect(path)) as db:
        return str(db.execute("SELECT text FROM note").fetchone()[0])


def crash_while_writing(path: Path) -> None:
    """Leaves a real half-finished write: changed pages in the database and the journal needed to undo them."""
    script = """
import os, sqlite3, sys
db = sqlite3.connect(sys.argv[1], isolation_level=None)
db.execute("PRAGMA cache_size=5")
db.execute("PRAGMA cache_spill=5")
db.execute("BEGIN IMMEDIATE")
db.execute("UPDATE note SET text = 'half written'")
db.execute("CREATE TABLE junk (data BLOB)")
for _ in range(200):
    db.execute("INSERT INTO junk VALUES (randomblob(4000))")
os._exit(0)
"""
    subprocess.run([sys.executable, "-c", script, str(path)], check=True)
    assert journal_of(path).stat().st_size > 512


# Section 13: the database is restored from backup.
def test_back_up_change_and_restore(ready: Config) -> None:
    write_note(ready.database, "before")
    old_id = verify(ready.database).server_id
    made = make_backup(ready, NOON)
    write_note(ready.database, "after")

    done = run(ready, "restore", made.path.name)
    assert done.returncode == 0, done.stderr

    assert read_note(ready.database) == "before"
    # SYS-4: a new ID makes the devices send their records again.
    assert verify(ready.database).server_id != old_id
    [aside] = ready.data_dir.glob("before-restore-*")
    assert str(aside) in done.stdout
    assert read_note(aside / "opeka.db") == "after"
    assert verify(made.path).server_id == old_id
    with open_server(ready) as server:
        assert server.database_ok()


def test_restore_onto_storage_without_a_database(ready: Config) -> None:
    """After losing the server: only the backup folder was fetched."""
    made = make_backup(ready, NOON)
    ready.database.unlink()
    assert restore(ready, made.path.name) is None
    assert verify(ready.database)


def test_a_damaged_backup_is_refused_and_changes_nothing(ready: Config) -> None:
    write_note(ready.database, "current")
    made = make_backup(ready, NOON)
    damage(made.path)
    before = ready.database.read_bytes()
    with pytest.raises(Refused):
        restore(ready, made.path.name)
    assert ready.database.read_bytes() == before
    assert list(ready.data_dir.glob("before-restore-*")) == []


def test_only_a_verified_backup_in_the_backup_folder_is_accepted(ready: Config) -> None:
    made = make_backup(ready, NOON)
    partial = ready.backup_dir / (made.path.name + ".partial")
    partial.write_bytes(made.path.read_bytes())
    outside = ready.data_dir / made.path.name
    outside.write_bytes(made.path.read_bytes())
    link = ready.backup_dir / "opeka-20270111T170000Z.db"
    link.symlink_to(outside)
    missing = "opeka-20260101T000000Z.db"
    for name in (partial.name, str(outside), f"../data/{outside.name}", link.name, missing, "opeka.db", ""):
        with pytest.raises(Refused):
            restore(ready, name)
    restore(ready, str(made.path))


# SYS-13
@pytest.mark.parametrize("missing", ["data_dir", "backup_dir"])
def test_no_restore_while_storage_is_locked(ready: Config, missing: str) -> None:
    made = make_backup(ready, NOON)
    (getattr(ready, missing) / MARKER).unlink()
    before = snapshot(ready.data_dir.parent)
    for arguments in (["restore"], ["restore", made.path.name]):
        done = run(ready, *arguments)
        assert done.returncode == 1
        assert "Encrypted storage is not available" in done.stderr
    assert snapshot(ready.data_dir.parent) == before


def test_no_restore_while_the_server_runs(ready: Config) -> None:
    made = make_backup(ready, NOON)
    with server_lock(ready):
        done = run(ready, "restore", made.path.name)
    assert done.returncode == 1
    assert "Stop the server first" in done.stderr


def test_a_backup_from_a_newer_version_is_refused(ready: Config) -> None:
    made = make_backup(ready, NOON)
    with closing(connect(made.path)) as db:
        db.execute("UPDATE alembic_version SET version_num = '9999'")
    with pytest.raises(Refused, match="newer version"):
        restore(ready, made.path.name)


def test_an_unfinished_write_moves_aside_with_its_journal(ready: Config) -> None:
    write_note(ready.database, "restored")
    made = make_backup(ready, NOON)
    write_note(ready.database, "latest")
    crash_while_writing(ready.database)

    aside = restore(ready, made.path.name)
    assert aside is not None
    assert read_note(ready.database) == "restored"
    assert journal_of(aside / "opeka.db").exists()
    # Opening it lets SQLite undo the unfinished write.
    assert read_note(aside / "opeka.db") == "latest"
    verify(aside / "opeka.db")


class PowerCut(BaseException):
    pass


# The three moves: the database, its journal, and the restored copy.
@pytest.mark.parametrize("stop_before", [1, 2, 3])
def test_an_interrupted_restore_can_be_repeated(
    ready: Config, monkeypatch: pytest.MonkeyPatch, stop_before: int
) -> None:
    write_note(ready.database, "restored")
    made = make_backup(ready, NOON)
    write_note(ready.database, "latest")
    crash_while_writing(ready.database)

    moves = 0
    rename = Path.rename

    def cut(self: Path, target: Path) -> Path:
        nonlocal moves
        moves += 1
        if moves == stop_before:
            raise PowerCut
        return rename(self, target)

    with monkeypatch.context() as patch:
        patch.setattr(Path, "rename", cut)
        with pytest.raises(PowerCut):
            restore(ready, made.path.name)
    if stop_before > 1:
        # The server must not start with half a restore.
        assert "run restore again" in run(ready, "serve").stderr

    aside = restore(ready, made.path.name)
    assert aside is not None
    assert read_note(ready.database) == "restored"
    assert not journal_of(ready.database).exists()
    assert read_note(aside / "opeka.db") == "latest"
    verify(aside / "opeka.db")


def test_a_restore_cut_off_while_copying_leaves_the_database(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    write_note(ready.database, "current")
    made = make_backup(ready, NOON)

    def cut(source: Path, target: Path, *, source_read_only: bool = False) -> None:
        target.write_bytes(source.read_bytes()[:5000])
        raise PowerCut

    with monkeypatch.context() as patch:
        patch.setattr(restore_module, "copy_database", cut)
        with pytest.raises(PowerCut):
            restore(ready, made.path.name)
    with open_server(ready):
        pass
    assert read_note(ready.database) == "current"
    restore(ready, made.path.name)
    assert not (ready.data_dir / "opeka.db.restore").exists()


def test_a_journal_without_its_database_stops_the_restore(ready: Config) -> None:
    """Beside the restored database, it could damage it."""
    made = make_backup(ready, NOON)
    ready.database.unlink()
    journal_of(ready.database).write_bytes(b"unknown")
    with pytest.raises(Refused, match="no database it belongs to"):
        restore(ready, made.path.name)
    assert journal_of(ready.database).read_bytes() == b"unknown"


def test_restoring_twice_keeps_both_databases(ready: Config) -> None:
    first = make_backup(ready, NOON)
    restore(ready, first.path.name)
    restore(ready, first.path.name)
    assert len(list(ready.data_dir.glob("before-restore-*"))) == 2


def test_a_backup_of_a_restored_database_can_be_restored(ready: Config) -> None:
    write_note(ready.database, "kept")
    restore(ready, make_backup(ready, NOON).path.name)
    make_backup(ready, NOON + timedelta(days=1))
    restore(ready, list_backups(ready)[0].path.name)
    assert read_note(ready.database) == "kept"


def test_copying_keeps_the_original(ready: Config, tmp_path: Path) -> None:
    before = ready.database.read_bytes()
    copy_database(ready.database, tmp_path / "copy.db")
    assert ready.database.read_bytes() == before
