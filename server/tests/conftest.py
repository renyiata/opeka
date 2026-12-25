import os

os.environ["OPEKA_TIMEZONE"] = "America/Chicago"  # Invented, and read when the server is imported

import csv
import gzip
import hashlib
import io
import json
import subprocess
import sys
from collections.abc import Iterator
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from opeka.app import create_app
from opeka.config import Config
from opeka.ids import uuid7
from opeka.samples import COLUMNS
from opeka.server import open_server
from opeka.setup import init
from opeka.storage import MARKER

PASSWORD = "invented test password"


@pytest.fixture
def config(tmp_path: Path) -> Config:
    """Storage that is unlocked and has no database yet."""
    config = Config(data_dir=tmp_path / "data", backup_dir=tmp_path / "backups")
    for folder in (config.data_dir, config.backup_dir):
        folder.mkdir()
        (folder / MARKER).touch()
    return config


@pytest.fixture
def ready(config: Config) -> Config:
    """Storage with a new database."""
    init(config, lambda: PASSWORD)
    return config


def snapshot(folder: Path) -> dict[str, tuple[int, int, str]]:
    """Every file and folder with its times and content, to prove that nothing was written."""
    return {
        str(path.relative_to(folder)): (
            path.stat().st_mtime_ns,
            path.stat().st_ctime_ns,
            hashlib.sha256(path.read_bytes()).hexdigest() if path.is_file() else "",
        )
        for path in [folder, *folder.rglob("*")]
    }


def run(config: Config, *arguments: str, stdin: str = PASSWORD + "\n") -> subprocess.CompletedProcess[str]:
    """Runs a real command, as the container does."""
    return subprocess.run(
        [sys.executable, "-m", "opeka", *arguments],
        env={
            "OPEKA_DATA_DIR": str(config.data_dir),
            "OPEKA_BACKUP_DIR": str(config.backup_dir),
            "OPEKA_TIMEZONE": "America/Chicago",
        },
        input=stdin,
        capture_output=True,
        text=True,
        timeout=60,
    )


@pytest.fixture
def client(ready: Config) -> Iterator[TestClient]:
    with TestClient(create_app(lambda: open_server(ready))) as client:
        yield client


class Phone:
    """A logged-in device, invented for the tests."""

    def __init__(self, client: TestClient, answer: dict[str, str]) -> None:
        self._client = client
        self.device_id = answer["device_id"]
        self.token = answer["token"]
        self.server_id = answer["server_id"]

    def request(self, method: str, path: str, headers: dict[str, str] | None = None, **options: Any) -> Any:
        headers = {"Authorization": f"Bearer {self.token}", **(headers or {})}
        return self._client.request(method, f"/api/v1{path}", headers=headers, **options)

    def get(self, path: str, **options: Any) -> Any:
        return self.request("GET", path, **options)

    def delete(self, path: str) -> Any:
        return self.request("DELETE", path)

    def post(self, path: str, body: object) -> Any:
        return self.request("POST", path, content=json.dumps(body), headers={"Content-Type": "application/json"})

    def push(self, *mutations: dict[str, Any]) -> list[dict[str, Any]]:
        answer = self.post("/sync/push", {"mutations": mutations})
        assert answer.status_code == 200, answer.text
        results: list[dict[str, Any]] = answer.json()["results"]
        return results

    def apply(self, mutation: dict[str, Any]) -> dict[str, Any]:
        [result] = self.push(mutation)
        assert result["status"] == "applied", result
        return result

    def pull(self, cursor: int = 0) -> dict[str, dict[str, Any]]:
        """Every change since the cursor, by record ID."""
        found = {}
        while True:
            page = self.get("/sync/pull", params={"cursor": cursor}).json()
            found.update({change["id"]: change["data"] for change in page["changes"]})
            cursor = page["cursor"]
            if not page["more"]:
                return found

    def upload(self, ride_id: str, content: bytes, sha256: str | None = None) -> Any:
        return self.request(
            "PUT",
            f"/rides/{ride_id}/samples",
            content=gzip.compress(content),
            headers={"X-Content-SHA256": sha256 or hashlib.sha256(content).hexdigest()},
        )


def log_in(client: TestClient, name: str) -> Phone:
    answer = client.post("/api/v1/login", json={"password": PASSWORD, "device_name": name})
    assert answer.status_code == 200, answer.text
    return Phone(client, answer.json())


RIDE = {
    "source": "recorded",
    "sport": "indoor_bike",
    "started_at": "2027-01-10T17:00:00Z",
    "ended_at": "2027-01-10T17:00:03.500Z",
    "status": "partial",
    "end_reason": None,
    "rpe": None,
    "avg_hr": None,
    "notes": None,
    "workout_id": "invented",
    "workout_version": 1,
    "workout_json": '{"name": "Invented, for tests"}',
    "ftp_used": 100,
    "workout_ms": 3000,
    "sample_count": 3,
}
SWIM = {
    "source": "manual",
    "sport": "swim",
    "local_date": "2027-01-11",
    "duration_s": 1800,
    "status": "completed",
    "rpe": 4,
    "notes": None,
    "deleted": False,
}
CUSTOM = {
    "local_date": "2027-01-11",
    "sport": "swim",
    "name": "Invented swim",
    "duration_s": 1800,
    "target_rpe": 7.5,
    "workout_json": None,
    "deleted": False,
}
INJURY = {
    "kind": "injury",
    "start_date": "2027-01-11",
    "end_date": None,
    "location": "other",
    "side": "both",
    "severity": 1,
    "notes": None,
    "workout_id": None,
    "deleted": False,
}


EXERCISE = {
    "name": "Invented lift",
    "kind": "weight",
    "per_side": False,
    "sets": 2,
    "reps": 8,
    "hold_s": None,
    "weight": 100.5,
    "weight_unit": "lb",
    "upper_a_position": 0,
    "upper_b_position": None,
    "lower_position": None,
    "deleted": False,
}
WEIGHT = {"local_date": "2027-01-11", "weight": 100.1, "weight_unit": "lb", "deleted": False}
STAT = {"name": "ftp", "local_date": "2027-01-11", "value": 100.0, "deleted": False}
RACE = {
    "name": "Invented race",
    "local_date": "2027-05-01",
    "priority": "a",
    "swim_m": 1000.0,
    "bike_m": 40000.5,
    "run_m": 10000.0,
    "climb_m": 0.0,
}

WEEK = {
    "local_date": "2027-01-04",
    "normal": True,
    "swim_sessions": 0,
    "swim_s": 0,
    "bike_sessions": 2,
    "bike_s": 3600,
    "run_sessions": 1,
    "run_s": 1200,
}

CHANGE = {"name": "Easy run", "local_date": "2027-01-13", "part": "evening", "removed": False, "deleted": False}
PHASE = {
    "kind": "gain",
    "start_date": "2027-01-11",
    "end_date": "2027-02-11",
    "weekly_change": 0.1,
    "weight_unit": "lb",
    "deleted": False,
}
SLEEP = {"local_date": "2027-01-11", "score": 50, "deleted": False}
DONE = [
    {
        "exercise_id": "019b0000-0000-7000-8000-000000000001",
        "name": "Invented lift",
        "kind": "weight",
        "per_side": False,
        "target_sets": 2,
        "target_reps": 8,
        "target_weight": 100.5,
        "weight_unit": "lb",
        "lower": True,
        "sets": [{"reps": 8, "weight": 100.5, "done": True}, {"reps": 5, "weight": 100.5, "done": False}],
    },
    {
        "exercise_id": "019b0000-0000-7000-8000-000000000002",
        "name": "Invented hold",
        "kind": "timed",
        "per_side": True,
        "target_sets": 1,
        "target_hold_s": 30,
        "skipped": True,
        "sets": [],
    },
]
LIFTING = SWIM | {"sport": "strength", "sets_json": json.dumps(DONE)}


def put(fields: dict[str, Any], record_id: str | None = None, base: str | None = None, **more: Any) -> dict[str, Any]:
    return {
        "mutation_id": uuid7(),
        "type": "completed_workout",
        "record_id": record_id or uuid7(),
        "action": "put",
        "base_revision": base,
        "fields": fields,
        **more,
    }


def edit(record_id: str, base: str | None, **fields: Any) -> dict[str, Any]:
    return {**put(fields, record_id, base), "action": "edit"}


def samples_of(ride_id: str, count: int = 3) -> bytes:
    text = io.StringIO(newline="")
    rows = csv.writer(text)
    rows.writerow(COLUMNS)
    # A missing reading is an empty field.
    rows.writerows((ride_id, n, n * 1000, n * 1000, 50, "", 80.5, 7.25, "riding") for n in range(1, count + 1))
    return text.getvalue().encode()
