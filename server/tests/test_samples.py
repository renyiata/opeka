import csv
import gzip
import io
import zipfile

import pytest
from conftest import LIFTING, PASSWORD, RIDE, SWIM, WEIGHT, Phone, edit, log_in, put, samples_of
from fastapi.testclient import TestClient

from opeka import samples
from opeka.ids import uuid7


@pytest.fixture
def phone(client: TestClient) -> Phone:
    return log_in(client, "Test phone")


@pytest.fixture
def ride(phone: Phone) -> str:
    mutation = put(RIDE, events=[{"id": uuid7(), "t_ms": 2000, "type": "pause", "data_json": '{"a": "b, c"}'}])
    phone.apply(mutation)
    return str(mutation["record_id"])


def test_samples_reach_the_other_device_unchanged(client: TestClient, phone: Phone, ride: str) -> None:
    content = samples_of(ride)
    cursor = phone.get("/sync/pull").json()["cursor"]
    assert phone.upload(ride, content).status_code == 204
    tablet = log_in(client, "Test tablet")
    sha256 = tablet.pull(cursor)[ride]["samples_sha256"]
    answer = tablet.get(f"/rides/{ride}/samples")
    assert gzip.decompress(answer.content) == content
    assert answer.headers["X-Content-SHA256"] == sha256


# SYS-4: stored samples are never replaced.
def test_samples_are_stored_once(phone: Phone, ride: str) -> None:
    content = samples_of(ride)
    assert phone.upload(ride, content).status_code == 204
    cursor = phone.get("/sync/pull").json()["cursor"]
    assert phone.upload(ride, content).status_code == 204
    assert phone.pull(cursor) == {}
    assert phone.upload(ride, content.replace(b"80.5", b"81.5")).status_code == 409
    assert gzip.decompress(phone.get(f"/rides/{ride}/samples").content) == content


def test_damaged_or_incomplete_samples_are_refused(phone: Phone, ride: str, monkeypatch: pytest.MonkeyPatch) -> None:
    content = samples_of(ride)
    wrong = [
        samples_of(ride, 2),
        samples_of(uuid7()),
        content.replace(b"80.5", b"fast"),
        content.replace(b"cadence_rpm", b"cadence"),
        content + content.splitlines(keepends=True)[1],
        b"",
        b"\xff",
    ]
    for bad in wrong:
        assert phone.upload(ride, bad).status_code == 422
    assert phone.upload(ride, content, sha256="0" * 64).status_code == 422
    header = {"X-Content-SHA256": "0" * 64}
    for body in (b"not gzip", gzip.compress(content)[:-9], gzip.compress(content) + b"more"):
        assert phone.request("PUT", f"/rides/{ride}/samples", content=body, headers=header).status_code == 422
    with monkeypatch.context() as small:
        small.setattr(samples, "MAX_CSV", 100)
        assert phone.upload(ride, content).status_code == 422
    assert phone.get(f"/rides/{ride}/samples").status_code == 404
    assert phone.upload(ride, content).status_code == 204


def test_samples_need_a_recorded_ride(phone: Phone) -> None:
    swim = put(SWIM)
    phone.apply(swim)
    for record_id in (uuid7(), swim["record_id"]):
        assert phone.upload(record_id, samples_of(record_id)).status_code == 404


# SYS-8
def test_the_export_has_everything_but_secrets(phone: Phone, ride: str) -> None:
    other = put(RIDE)
    phone.apply(other)
    for ride_id in (ride, other["record_id"]):
        phone.upload(ride_id, samples_of(ride_id))
    lifting = put(LIFTING)
    phone.apply(lifting)
    phone.apply(put(WEIGHT, type="body_weight"))
    note = 'invented, "quoted"\nand on two lines: é'
    phone.apply(edit(ride, None, notes=note))
    answer = phone.get("/export")
    assert answer.headers["Content-Type"] == "application/zip"

    with zipfile.ZipFile(io.BytesIO(answer.content)) as archive:
        assert archive.testzip() is None
        contents = {name: archive.read(name) for name in archive.namelist()}
    found = {
        name: list(csv.DictReader(io.StringIO(content.decode(), newline=""), strict=True))
        for name, content in contents.items()
    }
    assert {name: len(rows) for name, rows in found.items()} == {
        "workouts.csv": 3,
        "custom_workouts.csv": 0,
        "injury_illness.csv": 0,
        "injury_checks.csv": 0,
        "strength_breaks.csv": 0,
        "exercises.csv": 0,
        "body_weight.csv": 1,
        "sleep_scores.csv": 0,
        "training_readiness.csv": 0,
        "plan_change.csv": 0,
        "series.csv": 0,
        "user_stats.csv": 0,
        "weight_phases.csv": 0,
        "races.csv": 0,
        "training_weeks.csv": 0,
        "plan_versions.csv": 0,
        "planned_workouts.csv": 0,
        "weekly_reviews.csv": 0,
        "equipment.csv": 0,
        "monthly_reviews.csv": 0,
        "weekly_adjustments.csv": 0,
        "strength_sets.csv": 3,
        "events.csv": 1,
        "samples.csv": 6,
        "revisions.csv": 5,
        "conflicts.csv": 0,
    }
    workout = next(row for row in found["workouts.csv"] if row["id"] == ride)
    assert (workout["notes"], workout["rpe"]) == (note, "")
    assert {row["ride_id"] for row in found["samples.csv"]} == {ride, other["record_id"]}
    assert (found["samples.csv"][0]["power_w"], found["samples.csv"][0]["cadence_rpm"]) == ("", "80.5")
    # STR-15: a set without a tick and a skipped exercise are both there.
    sets = found["strength_sets.csv"]
    assert {row["workout_id"] for row in sets} == {lifting["record_id"]}
    assert [(row["set_number"], row["reps"], row["done"]) for row in sets] == [
        ("1", "8", "True"),
        ("2", "5", "False"),
        ("", "", ""),
    ]
    assert (sets[0]["weight"], sets[0]["weight_unit"], sets[2]["skipped"]) == ("100.5", "lb", "True")
    everything = b"".join(contents.values())
    assert phone.token.encode() not in everything
    assert PASSWORD.encode() not in everything
    assert b"argon2" not in everything
