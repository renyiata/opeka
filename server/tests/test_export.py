"""The export command on the NAS (SYS-8)."""

import csv
import io
import subprocess
import sys
import zipfile

from conftest import RIDE, log_in, put, run, samples_of, snapshot
from fastapi.testclient import TestClient

from opeka.config import Config
from opeka.server import open_server


def export(config: Config) -> subprocess.CompletedProcess[bytes]:
    return subprocess.run(
        [sys.executable, "-m", "opeka", "export"],
        env={"OPEKA_DATA_DIR": str(config.data_dir), "OPEKA_BACKUP_DIR": str(config.backup_dir)},
        capture_output=True,
        timeout=60,
    )


def test_the_export_works_beside_the_running_server(client: TestClient, ready: Config) -> None:
    phone = log_in(client, "Test phone")
    ride = put(RIDE)
    phone.apply(ride)
    phone.upload(ride["record_id"], samples_of(ride["record_id"]))
    before = snapshot(ready.data_dir)
    done = export(ready)
    assert done.returncode == 0, done.stderr
    assert b"not encrypted" in done.stderr
    assert snapshot(ready.data_dir) == before
    with zipfile.ZipFile(io.BytesIO(done.stdout)) as archive:
        assert archive.testzip() is None
        [found] = csv.DictReader(io.StringIO(archive.read("workouts.csv").decode(), newline=""))
        assert found["id"] == ride["record_id"]
        assert len(archive.read("samples.csv").splitlines()) == 4
    phone.apply(put(RIDE))


def test_the_export_refuses_without_storage_or_database(config: Config) -> None:
    refused = export(config)
    assert (refused.returncode, refused.stdout) == (1, b"")
    assert b"There is no database" in refused.stderr
    (config.data_dir / ".opeka-storage").unlink()
    assert b"Encrypted storage is not available" in export(config).stderr


def test_the_export_refuses_a_database_of_another_version(ready: Config) -> None:
    with open_server(ready) as server, server.engine.begin() as db:
        db.exec_driver_sql("UPDATE alembic_version SET version_num = '0004'")
    refused = export(ready)
    assert (refused.returncode, refused.stdout) == (1, b"")
    assert b"different version" in refused.stderr


def test_the_help_names_the_command(ready: Config) -> None:
    assert "export" in run(ready, "--help").stdout
