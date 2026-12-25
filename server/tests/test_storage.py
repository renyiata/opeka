import subprocess
from pathlib import Path

import pytest
from conftest import PASSWORD, run, snapshot

from opeka import storage
from opeka.config import Config
from opeka.errors import Refused
from opeka.setup import init
from opeka.storage import LOCK_NAME, MARKER, check_markers, probe, server_lock, try_storage


def lock_storage(config: Config, missing: str) -> None:
    for folder in (config.data_dir, config.backup_dir):
        if missing in (folder.name, "both"):
            (folder / MARKER).unlink()


# SYS-13
@pytest.mark.parametrize("missing", ["data", "backups", "both"])
@pytest.mark.parametrize("command", ["serve", "init"])
def test_locked_storage_refuses_and_writes_nothing(config: Config, command: str, missing: str) -> None:
    lock_storage(config, missing)
    before = snapshot(config.data_dir.parent)
    done = run(config, command)
    assert done.returncode == 1
    assert "Encrypted storage is not available" in done.stderr
    assert snapshot(config.data_dir.parent) == before


# SYS-13
@pytest.mark.parametrize("missing", ["data", "backups"])
def test_storage_locked_after_setup_leaves_the_database_alone(ready: Config, missing: str) -> None:
    lock_storage(ready, missing)
    before = snapshot(ready.data_dir.parent)
    assert run(ready, "serve").returncode == 1
    assert snapshot(ready.data_dir.parent) == before


# SYS-13
def test_missing_folders_are_never_created(tmp_path: Path) -> None:
    config = Config(tmp_path / "data", tmp_path / "backups")
    assert run(config, "serve").returncode == 1
    assert run(config, "init").returncode == 1
    assert list(tmp_path.iterdir()) == []


def test_a_folder_named_like_the_marker_is_not_a_marker(config: Config) -> None:
    (config.data_dir / MARKER).unlink()
    (config.data_dir / MARKER).mkdir()
    with pytest.raises(Refused):
        check_markers(config)


def test_good_storage_passes_and_the_test_leaves_nothing(config: Config) -> None:
    with server_lock(config):
        try_storage(config)
    assert {path.name for path in config.data_dir.iterdir()} == {MARKER, LOCK_NAME}


FREE = {"read": "ok", "write": "ok", "server_lock": "locked"}
LOCKED = {"read": "locked", "write": "locked", "server_lock": "locked"}


# SYS-13: init refuses whichever part of the storage test fails.
@pytest.mark.parametrize(
    ("name", "replacement", "message"),
    [
        ("read_test_rows", lambda db: [], "differs"),
        ("integrity_problem", lambda db: "page 3 is damaged", "page 3 is damaged"),
        ("probe", lambda *a: LOCKED | {"write": "ok"}, "not locked out"),
        ("probe", lambda *a: LOCKED | {"read": "ok"}, "not locked out"),
        ("probe", lambda *a: LOCKED | {"server_lock": "ok"}, "not locked out"),
        ("probe", lambda *a: LOCKED | {"write": "disk I/O error"}, "not locked out"),
        ("probe", lambda *a: LOCKED, "could not use the database afterwards"),
    ],
)
def test_init_refuses_when_a_storage_check_fails(
    config: Config, monkeypatch: pytest.MonkeyPatch, name: str, replacement: object, message: str
) -> None:
    monkeypatch.setattr(storage, name, replacement)
    with pytest.raises(Refused, match=message):
        init(config, lambda: PASSWORD)
    assert {path.name for path in config.data_dir.iterdir()} == {MARKER, LOCK_NAME}


def test_init_refuses_when_the_second_process_fails(config: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    def broken(*_: object) -> None:
        raise subprocess.TimeoutExpired("probe", 30)

    monkeypatch.setattr(storage, "probe", broken)
    with pytest.raises(Refused, match="storage test failed"):
        init(config, lambda: PASSWORD)
    assert not config.database.exists()


def test_the_probe_notices_storage_without_working_locks(config: Config) -> None:
    """Without a write in progress nothing is locked, which is what storage that ignores locks looks like."""
    path = config.data_dir / "probe.db"
    with storage._connect(path) as db:
        db.execute("CREATE TABLE test (id INTEGER PRIMARY KEY, data BLOB NOT NULL)")
    db.close()
    (config.data_dir / LOCK_NAME).touch()
    assert probe(path, config.data_dir / LOCK_NAME) == {"read": "ok", "write": "ok", "server_lock": "ok"}


def test_only_one_process_can_hold_the_server_lock(ready: Config) -> None:
    with server_lock(ready):
        for command in ("serve", "init"):
            done = run(ready, command)
            assert done.returncode == 1
            assert "Another Opeka process" in done.stderr
    with server_lock(ready):
        pass
