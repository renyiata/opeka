import os
import shutil
import signal
import sqlite3
import stat
import subprocess
import sys
from contextlib import closing
from pathlib import Path

import pytest
from alembic.autogenerate import compare_metadata
from alembic.runtime.migration import MigrationContext
from argon2 import PasswordHasher
from conftest import PASSWORD, RIDE, run, snapshot
from fastapi.testclient import TestClient
from sqlalchemy import text

from opeka.app import create_app
from opeka.config import Config
from opeka.database import (
    MIGRATIONS,
    check_settings,
    connect,
    current_revision,
    migrate,
    newest_revision,
    open_engine,
)
from opeka.errors import Refused
from opeka.server import open_server
from opeka.setup import init, set_password
from opeka.storage import MARKER, journal_of
from opeka.tables import Base


# SYS-13
def test_a_missing_database_is_never_created_by_the_server(config: Config) -> None:
    done = run(config, "serve")
    assert done.returncode == 1
    assert "There is no database" in done.stderr
    assert not config.database.exists()


def test_connecting_to_a_missing_file_fails(tmp_path: Path) -> None:
    with pytest.raises(sqlite3.OperationalError):
        connect(tmp_path / "missing.db")
    assert list(tmp_path.iterdir()) == []


def test_init_creates_a_private_database_without_the_password(config: Config) -> None:
    done = run(config, "init")
    assert done.returncode == 0, done.stderr
    assert PASSWORD not in done.stdout + done.stderr
    assert PASSWORD.encode() not in config.database.read_bytes()
    assert stat.S_IMODE(config.database.stat().st_mode) == 0o600
    with closing(connect(config.database)) as db:
        password_hash, server_id = db.execute("SELECT password_hash, server_id FROM server_state").fetchone()
    assert password_hash.startswith("$argon2id$")
    assert PasswordHasher().verify(password_hash, PASSWORD)
    assert server_id[14] == "7"


# SYS-13
def test_init_never_replaces_a_database(ready: Config) -> None:
    before = snapshot(ready.data_dir)
    done = run(ready, "init")
    assert done.returncode == 1
    assert "already exists" in done.stderr
    after = snapshot(ready.data_dir)
    assert after["opeka.db"] == before["opeka.db"]
    assert after.keys() == before.keys()


def test_init_refuses_beside_a_leftover_journal(config: Config) -> None:
    journal_of(config.database).write_bytes(b"left over")
    with pytest.raises(Refused, match="already exists"):
        init(config, lambda: PASSWORD)
    assert journal_of(config.database).read_bytes() == b"left over"


def test_init_refuses_a_short_password(config: Config) -> None:
    with pytest.raises(Refused, match="at least 12"):
        init(config, lambda: "short")
    assert not config.database.exists()


def saved_hash(config: Config) -> str:
    with closing(connect(config.database, read_only=True)) as db:
        found: str = db.execute("SELECT password_hash FROM server_state").fetchone()[0]
    return found


# SYS-7
def test_a_lost_password_can_be_replaced(ready: Config) -> None:
    done = run(ready, "set-password", stdin="another invented password\n")
    assert done.returncode == 0, done.stderr
    assert PasswordHasher().verify(saved_hash(ready), "another invented password")


# SYS-7
def test_a_password_that_is_too_short_changes_nothing(ready: Config) -> None:
    before = saved_hash(ready)
    with pytest.raises(Refused, match="at least 12"):
        set_password(ready, lambda: "short")
    assert saved_hash(ready) == before


# SYS-13
def test_changing_the_password_needs_a_database_and_a_stopped_server(config: Config) -> None:
    with pytest.raises(Refused, match="no database"):
        set_password(config, lambda: PASSWORD)
    assert not config.database.exists()
    init(config, lambda: PASSWORD)
    with open_server(config):
        done = run(config, "set-password")
    assert done.returncode == 1
    assert "Another Opeka process" in done.stderr


def test_a_test_alert_that_was_not_sent_is_an_error(config: Config) -> None:
    done = run(config, "test-alert")
    assert done.returncode == 1
    assert "was not sent" in done.stderr


def test_the_settings_are_used_and_checked(ready: Config) -> None:
    with closing(connect(ready.database)) as db:
        assert db.execute("PRAGMA journal_mode").fetchone() == ("delete",)
        assert db.execute("PRAGMA synchronous").fetchone() == (2,)
        assert db.execute("PRAGMA temp_store").fetchone() == (2,)
        db.execute("PRAGMA synchronous=NORMAL")
        with pytest.raises(Refused, match="synchronous=1"):
            check_settings(db)


def test_a_wal_database_is_changed_back(ready: Config) -> None:
    with closing(sqlite3.connect(ready.database)) as db:
        db.execute("PRAGMA journal_mode=WAL")
    with open_server(ready):
        pass
    with closing(sqlite3.connect(ready.database)) as db:
        assert db.execute("PRAGMA journal_mode").fetchone() == ("delete",)


def test_the_server_refuses_a_database_from_a_newer_version(ready: Config) -> None:
    with closing(connect(ready.database)) as db:
        db.execute("UPDATE alembic_version SET version_num = '9999'")
    with pytest.raises(Refused, match="Update the server"), open_server(ready):
        pass


def test_a_failed_migration_changes_nothing(ready: Config, tmp_path: Path) -> None:
    migrations = copy_migrations(tmp_path)
    (migrations / "versions" / "0002_broken.py").write_text(
        "from alembic import op\n"
        f"revision = '9999'\ndown_revision = '{newest_revision()}'\n"
        "def upgrade():\n"
        "    op.execute('CREATE TABLE half_done (id INTEGER)')\n"
        "    op.execute('INSERT INTO missing_table VALUES (1)')\n"
    )
    engine = open_engine(ready.database)
    with pytest.raises(Exception, match="missing_table"):
        migrate(engine, migrations)
    assert current_revision(engine) == newest_revision()
    with engine.connect() as connection:
        assert not connection.scalar(text("SELECT count(*) FROM sqlite_master WHERE name = 'half_done'"))


def copy_migrations(tmp_path: Path) -> Path:
    return Path(shutil.copytree(MIGRATIONS, tmp_path / "migrations", ignore=shutil.ignore_patterns("__pycache__")))


def keep_until(migrations: Path, last: str) -> None:
    """Takes the newer ones out of a copy, for a database as an earlier version left it."""
    for file in (migrations / "versions").glob("0*.py"):
        if file.name[:4] > last:
            file.unlink()


def test_health(ready: Config) -> None:
    with TestClient(create_app(lambda: open_server(ready))) as client:
        response = client.get("/api/v1/health")
        assert response.status_code == 200
        body = response.json()
        # The first backup is being made in the background, so it may or may not be there yet.
        assert body.pop("backup") in {"none", "ok"}
        assert body == {"version": "0.26.0", "database": "ok", "library": "none"}
        assert client.get("/docs").status_code == client.get("/openapi.json").status_code == 404

        # SYS-13: storage that disappears while the server runs
        (ready.data_dir / MARKER).unlink()
        response = client.get("/api/v1/health")
        assert response.status_code == 503
        assert response.json()["database"] == "unavailable"


# SYS-14
def test_requests_are_never_reported_elsewhere(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("FASTAPI_OTEL_AUTO_CONFIGURE", "true")
    app = create_app(lambda: open_server(ready))
    assert not app._native_telemetry.enabled()
    assert app._telemetry["auto_configure"] is False


def test_the_real_server_starts_and_stops(ready: Config) -> None:
    process = subprocess.Popen(
        [sys.executable, "-m", "opeka", "serve"],
        env={"OPEKA_DATA_DIR": str(ready.data_dir), "OPEKA_BACKUP_DIR": str(ready.backup_dir)},
        stderr=subprocess.PIPE,
        text=True,
    )
    assert process.stderr is not None
    try:
        for line in process.stderr:
            if "Uvicorn running" in line:
                break
        else:
            pytest.fail("The server did not start")
        assert "Another Opeka process" in run(ready, "serve").stderr
        os.kill(process.pid, signal.SIGTERM)
        process.wait(timeout=20)
    finally:
        process.kill()
        process.stderr.close()
        process.wait()
    with open_server(ready) as server:
        assert server.database_ok()


def test_the_migrations_and_the_table_classes_agree(ready: Config) -> None:
    with open_engine(ready.database).connect() as connection:
        assert compare_metadata(MigrationContext.configure(connection), Base.metadata) == []


# SYS-13: the version installed on the NAS has only the first migration.
def test_the_first_released_database_is_upgraded(ready: Config, tmp_path: Path) -> None:
    migrations = copy_migrations(tmp_path)
    keep_until(migrations, "0001")
    ready.database.unlink()
    engine = open_engine(ready.database, create=True)
    migrate(engine, migrations)
    with engine.begin() as connection:
        connection.execute(text("INSERT INTO server_state VALUES (1, 'an id', 'a hash', 'a time')"))
    with open_server(ready) as server:
        assert current_revision(server.engine) == newest_revision()
        assert server.database_ok()


# SYS-5: the NAS holds rides made with server 0.3.0. Nothing about them may change or lose its link.
def test_rides_from_before_logging_are_upgraded(ready: Config, tmp_path: Path) -> None:
    migrations = copy_migrations(tmp_path)
    keep_until(migrations, "0002")
    ready.database.unlink()
    engine = open_engine(ready.database, create=True)
    migrate(engine, migrations)
    ride = {name: value for name, value in RIDE.items()} | {"id": "ride", "revision_id": "r1", "hidden": False}
    with engine.begin() as db:
        db.execute(text("INSERT INTO server_state VALUES (1, 'an id', 'a hash', 'a time')"))
        db.execute(text("INSERT INTO device VALUES ('d', 'Test', 'hash', 'a time', 'a time', NULL)"))
        db.execute(
            text(f"INSERT INTO completed_workout ({', '.join(ride)}) VALUES (:{', :'.join(ride)})"),
            ride,
        )
        db.execute(text("INSERT INTO workout_event VALUES ('e', 'ride', 1, 'skip', '{}')"))
        db.execute(text("INSERT INTO ride_sample_blob VALUES ('ride', 'sum', x'00', 'a time')"))
    engine.dispose()
    with open_server(ready) as server, server.engine.connect() as db:
        found = dict(db.execute(text("SELECT * FROM completed_workout")).mappings().one())
        assert {name: found[name] for name in RIDE} == RIDE
        assert (found["deleted"], found["local_date"], found["duration_s"]) == (0, None, None)
        assert db.scalar(text("SELECT count(*) FROM workout_event JOIN ride_sample_blob ON ride_id = workout_id")) == 1
        assert db.execute(text("PRAGMA foreign_key_check")).all() == []
        assert db.scalar(text("PRAGMA integrity_check")) == "ok"


# SYS-4: the same test as force-stop.sh, on an ordinary disk.
def test_a_killed_server_loses_nothing_it_confirmed(ready: Config) -> None:
    script = str(Path(__file__).with_name("force_stop.py"))
    environment = {"OPEKA_DATA_DIR": str(ready.data_dir), "OPEKA_BACKUP_DIR": str(ready.backup_dir)}
    confirmed = ""
    for _ in range(3):
        server = subprocess.Popen(
            [sys.executable, "-m", "opeka", "serve"], env=environment, stderr=subprocess.PIPE, text=True
        )
        writer = None
        try:
            assert server.stderr is not None
            assert any("Uvicorn running" in line for line in server.stderr)
            writer = subprocess.Popen(
                [sys.executable, script, "write", PASSWORD],
                stdout=subprocess.PIPE,
                stderr=subprocess.DEVNULL,
                text=True,
            )
            assert writer.stdout is not None
            for _ in range(5):
                confirmed += writer.stdout.readline()
            server.kill()
            confirmed += writer.communicate(timeout=30)[0]
        finally:
            for process in (server, writer):
                if process is not None:
                    process.kill()
                    process.communicate()
        done = subprocess.run(
            [sys.executable, script, "check", str(ready.database)], input=confirmed, capture_output=True, text=True
        )
        assert done.returncode == 0, done.stderr
        assert done.stdout.startswith("ok")
    assert len(confirmed.split()) >= 15
