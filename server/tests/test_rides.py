"""What a ride-only device can and can't do (SYS-18 to SYS-21)."""

import gzip
import hashlib
import json
import sqlite3
from collections.abc import Iterator
from contextlib import closing
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from conftest import CUSTOM, INJURY, RACE, RIDE, WEIGHT, Phone, edit, log_in, put, samples_of
from fastapi.testclient import TestClient
from test_plans import TODAY, everything, planning, stat

from opeka import plans, rides
from opeka.app import create_app
from opeka.auth import CODE_TRIES, CODE_VALID_S, Enrollment
from opeka.backup import list_backups, make_backup
from opeka.config import Config
from opeka.ids import uuid7
from opeka.server import open_server

__all__ = ["planning"]

LEFT_OUT = {"source", "sport", "end_reason", "notes", "rpe", "avg_hr"}
BODY = {key: value for key, value in RIDE.items() if key not in LEFT_OUT} | {"local_date": "2027-01-10", "events": []}
STEPS = {"schema": 1, "id": "x", "version": 1, "name": "My private name", "sport": "bike", "steps": []}
PUBLIC = {
    ("get", "/api/v1/health"),
    ("get", "/api/v1/certificate"),
    ("post", "/api/v1/login"),
    ("post", "/api/v1/enroll"),
}


@pytest.fixture
def phone(client: TestClient) -> Phone:
    return log_in(client, "Test phone")


def enroll(client: TestClient, phone: Phone, headers: dict[str, str] | None = None) -> Phone:
    code = phone.post("/devices/code", {}).json()["code"]
    answer = client.post("/api/v1/enroll", json={"code": code, "device_name": "Test tablet"}, headers=headers)
    assert answer.status_code == 200, answer.text
    return Phone(client, answer.json())


@pytest.fixture
def tablet(client: TestClient, phone: Phone) -> Phone:
    return enroll(client, phone)


def send(tablet: Phone, ride_id: str, **more: Any) -> Any:
    return tablet.request("PUT", f"/ride/rides/{ride_id}", json=BODY | more)


def send_samples(tablet: Phone, ride_id: str, content: bytes) -> Any:
    headers = {"X-Content-SHA256": hashlib.sha256(content).hexdigest()}
    return tablet.request("PUT", f"/ride/rides/{ride_id}/samples", content=gzip.compress(content), headers=headers)


def routes(client: TestClient) -> set[tuple[str, str]]:
    """From the application itself, so that a new route is in here without anyone remembering it."""
    paths = client.app.openapi()["paths"]  # type: ignore[attr-defined]
    return {(method, path) for path, item in paths.items() for method in item}


# SYS-18: a new route fails here until it belongs to one role.
def test_every_route_is_open_to_one_role_only(client: TestClient, phone: Phone, tablet: Phone) -> None:
    for_ride = {(method, path) for method, path in routes(client) if path.startswith("/api/v1/ride/")}
    assert for_ride == {
        ("get", "/api/v1/ride/upcoming"),
        ("put", "/api/v1/ride/rides/{ride_id}"),
        ("put", "/api/v1/ride/rides/{ride_id}/samples"),
    }
    # Each device may end its own login.
    logout = ("post", "/api/v1/logout")
    for one in (enroll(client, phone), log_in(client, "Other phone")):
        assert one.post("/logout", {}).status_code == 204
        assert one.post("/logout", {}).status_code == 401
    private = routes(client) - PUBLIC - {logout}
    assert len(private) > 12
    for method, path in private:
        allowed, refused = (tablet, phone) if (method, path) in for_ride else (phone, tablet)
        plain = path.removeprefix("/api/v1").replace("{", "").replace("}", "")
        assert refused.request(method, plain).status_code == 403, (method, path)
        assert allowed.request(method, plain).status_code not in (401, 403), (method, path)


# SYS-18
@pytest.mark.parametrize("role", [None, "", "FULL", "admin"])
def test_a_missing_or_unknown_role_is_refused(ready: Config, client: TestClient, phone: Phone, role: str) -> None:
    with closing(sqlite3.connect(ready.database)) as db, db:
        db.execute("UPDATE device SET role = ?", (role,))
    for method, path in routes(client) - PUBLIC:
        plain = path.removeprefix("/api/v1").replace("{", "").replace("}", "")
        assert phone.request(method, plain).status_code == 401, (method, path)


# SYS-19
def test_a_code_works_once_and_never_gives_more(client: TestClient, phone: Phone) -> None:
    code = phone.post("/devices/code", {}).json()["code"]
    assert len(code) == 8
    body = {"code": code, "device_name": "Test tablet"}
    assert client.post("/api/v1/enroll", json=body | {"role": "full"}).status_code == 200
    assert client.post("/api/v1/enroll", json=body).status_code == 401
    assert [one["role"] for one in phone.get("/devices").json()] == ["full", "ride"]


# SYS-19
def test_a_code_ends_after_five_minutes_or_five_wrong_tries() -> None:
    time = [0.0]
    enrollment = Enrollment(lambda: time[0])
    assert not enrollment.use("00000000")
    code = enrollment.new_code()
    time[0] = CODE_VALID_S
    assert not enrollment.use(code)

    code = enrollment.new_code()
    wrong = f"{(int(code) + 1) % 10**8:08}"
    for _ in range(CODE_TRIES - 1):
        assert not enrollment.use(wrong)
    assert enrollment.use(code)

    code = enrollment.new_code()
    wrong = f"{(int(code) + 1) % 10**8:08}"
    for _ in range(CODE_TRIES):
        assert not enrollment.use(wrong)
    assert not enrollment.use(code)

    replaced = enrollment.new_code()
    code = enrollment.new_code()
    assert replaced == code or not enrollment.use(replaced)


# SYS-19: only a used code ends the earlier token.
def test_enrolling_ends_the_earlier_token_of_the_device(client: TestClient, phone: Phone) -> None:
    old = log_in(client, "Test tablet")
    header = {"Authorization": f"Bearer {old.token}"}
    wrong = {"code": "00000000", "device_name": "Test tablet"}
    assert client.post("/api/v1/enroll", json=wrong, headers=header).status_code == 401
    assert old.get("/devices").status_code == 200
    tablet = enroll(client, phone, header)
    assert old.get("/devices").status_code == 401
    assert tablet.get("/ride/upcoming").status_code == 200
    assert phone.get("/devices").status_code == 200


# SYS-15
def test_codes_are_not_logged(client: TestClient, phone: Phone, caplog: pytest.LogCaptureFixture) -> None:
    code = phone.post("/devices/code", {}).json()["code"]
    client.post("/api/v1/enroll", json={"code": "x" + code, "device_name": "Test"})
    client.post("/api/v1/enroll", json={"code": code, "device_name": "Test"})
    client.post("/api/v1/enroll", json={"code": code, "device_name": "Test"})
    assert code not in caplog.text


# SYS-20
def test_a_ride_is_confirmed_only_when_all_of_it_is_safe(
    ready: Config, phone: Phone, tablet: Phone, monkeypatch: pytest.MonkeyPatch
) -> None:
    ride_id = uuid7()
    content = samples_of(ride_id)
    assert send_samples(tablet, ride_id, content).status_code == 404
    first = send(tablet, ride_id, rpe=6).json()
    assert (first["samples_sha256"], first["backed_up"]) == (None, False)
    assert send_samples(tablet, ride_id, content).status_code == 204
    assert send_samples(tablet, ride_id, content.replace(b"80.5", b"81.5")).status_code == 409
    second = send(tablet, ride_id, rpe=6).json()
    assert (second["samples_sha256"], second["backed_up"]) == (hashlib.sha256(content).hexdigest(), False)

    made = make_backup(ready, soon(5)).made_at
    assert send(tablet, ride_id, rpe=6).json()["backed_up"]
    stored = phone.pull()[ride_id]
    assert (stored["rpe"], stored["reason_needed"], stored["end_reason"]) == (6, True, None)
    # A later answer isn't in that backup.
    monkeypatch.setattr("opeka.history.now", lambda: (made + timedelta(seconds=5)).isoformat())
    assert not send(tablet, ride_id, rpe=6, avg_hr=140).json()["backed_up"]
    assert phone.pull()[ride_id]["avg_hr"] == 140


def soon(seconds: int) -> datetime:
    return datetime.now(UTC) + timedelta(seconds=seconds)


# SYS-6, SYS-18
def test_the_tablet_never_replaces_what_i_answered(phone: Phone, tablet: Phone) -> None:
    ride_id = uuid7()
    send(tablet, ride_id)
    base = phone.pull()[ride_id]["revision_id"]
    phone.apply(edit(ride_id, base, rpe=5, end_reason="time", reason_needed=False))
    assert send(tablet, ride_id, rpe=9, unusual_rpe=True).status_code == 200
    stored = phone.pull()[ride_id]
    assert (stored["rpe"], stored["end_reason"], stored["reason_needed"]) == (5, "time", False)
    assert phone.get("/conflicts").json() == []


# LOG-7, LOG-8, SYS-21
def test_the_phone_is_told_when_a_reason_is_needed(phone: Phone, tablet: Phone) -> None:
    normal, unusual, later = uuid7(), uuid7(), uuid7()
    send(tablet, normal, status="completed", rpe=5)
    send(tablet, unusual, status="completed", rpe=10, unusual_rpe=True)
    send(tablet, later, status="completed")
    send(tablet, later, status="completed", rpe=10, unusual_rpe=True)
    found = phone.pull()
    assert [found[one]["reason_needed"] for one in (normal, unusual, later)] == [False, True, True]


# SYS-18
def test_recorded_facts_and_rides_of_the_phone_are_out_of_reach(phone: Phone, tablet: Phone) -> None:
    ride_id = uuid7()
    send(tablet, ride_id)
    assert send(tablet, ride_id, ftp_used=101).status_code == 409
    event = {"id": uuid7(), "t_ms": 1, "type": "pause", "data_json": "{}"}
    assert send(tablet, ride_id, events=[event]).status_code == 409

    fields = {key: value for key, value in BODY.items() if key != "events"}
    mine = put(RIDE | fields)
    phone.apply(mine)
    assert send(tablet, mine["record_id"], rpe=1).status_code == 409
    assert send_samples(tablet, mine["record_id"], samples_of(mine["record_id"])).status_code == 404
    for name in ("notes", "end_reason", "deleted", "plan_json", "carbs_g", "sport"):
        assert send(tablet, uuid7(), **{name: "pain"}).status_code == 422


# SYS-20: the tablet gets a new ID, and a ride whose answer was lost must still be confirmed.
def test_a_ride_can_be_confirmed_after_a_new_enrollment(client: TestClient, phone: Phone, tablet: Phone) -> None:
    ride_id = uuid7()
    send(tablet, ride_id)
    again = enroll(client, phone)
    assert send(again, ride_id, rpe=4).status_code == 200
    assert send_samples(again, ride_id, samples_of(ride_id)).status_code == 204
    assert phone.pull()[ride_id]["rpe"] == 4


# SYS-20
def test_a_backup_can_be_asked_for(ready: Config, phone: Phone, monkeypatch: pytest.MonkeyPatch) -> None:
    before = len(list_backups(ready))
    monkeypatch.setattr("opeka.auth.make_backup", lambda config: make_backup(config, soon(5)))
    answer = phone.post("/backup", {})
    assert answer.status_code == 200
    assert len(list_backups(ready)) >= before
    assert list_backups(ready)[0].made_at.isoformat() == answer.json()["made_at"]


@pytest.fixture
def planned(planning: Config) -> Iterator[tuple[TestClient, Phone, Phone]]:
    with TestClient(create_app(lambda: open_server(planning))) as client:
        phone = log_in(client, "Test phone")
        phone.push(*everything())
        yield client, phone, enroll(client, phone)


def upcoming(tablet: Phone) -> list[dict[str, Any]]:
    found: list[dict[str, Any]] = tablet.get("/ride/upcoming").json()["rides"]
    return found


# SYS-18, SYS-2
def test_upcoming_rides_have_only_what_a_ride_needs(
    planned: tuple[TestClient, Phone, Phone], monkeypatch: pytest.MonkeyPatch
) -> None:
    _, phone, tablet = planned
    phone.push(put(WEIGHT, type="body_weight"), put(INJURY | {"notes": "private words"}, type="injury_illness"))
    phone.push(put(RACE | {"name": "Private race", "priority": "b", "deleted": False}, type="race"))
    custom = put(
        CUSTOM
        | {"sport": "indoor_bike", "local_date": "2027-02-05", "name": "My private name"}
        | {"target_rpe": None, "workout_json": json.dumps(STEPS)},
        type="custom_workout",
    )
    phone.apply(custom)
    answer = tablet.get("/ride/upcoming")
    body = answer.json()
    assert body.keys() == {"server_id", "ftp", "rides"}
    assert body["ftp"] == 100
    assert body["rides"][0]["id"] == custom["record_id"]
    assert body["rides"][0]["ride"]["name"] == body["rides"][0]["name"] == "Custom ride"
    last = (TODAY + timedelta(days=rides.DAYS_AHEAD)).isoformat()
    assert len(body["rides"]) > 1
    for one in body["rides"]:
        assert one.keys() == rides.UpcomingRide.model_fields.keys()
        assert TODAY.isoformat() <= one["local_date"] <= last
    for private in ("rivate", "purpose", "how", "100.1", "race", "run", "swim"):
        assert private not in answer.text, private

    monkeypatch.setattr(plans, "home_today", lambda: TODAY + timedelta(days=60))
    assert custom["record_id"] not in {one["id"] for one in upcoming(tablet)}


# CAL-4, CUST-6, SYS-5
def test_upcoming_rides_follow_what_i_change_and_do(
    planned: tuple[TestClient, Phone, Phone], monkeypatch: pytest.MonkeyPatch
) -> None:
    _, phone, tablet = planned
    # From this day, two planned rides are within reach.
    monkeypatch.setattr(plans, "home_today", lambda: TODAY + timedelta(days=1))
    first, second, *_ = upcoming(tablet)
    moved = {"name": "x", "local_date": "2027-02-06", "part": "morning", "removed": False, "deleted": False}
    phone.apply(put(moved, first["id"], type="plan_change"))
    assert (upcoming(tablet)[0]["id"], upcoming(tablet)[0]["local_date"]) == (first["id"], "2027-02-06")

    phone.apply(put(moved | {"local_date": None, "part": None, "removed": True}, second["id"], type="plan_change"))
    assert second["id"] not in {one["id"] for one in upcoming(tablet)}

    ride_id = uuid7()
    send(tablet, ride_id, plan_id=first["id"], workout_json=json.dumps(first["ride"]))
    assert first["id"] not in {one["id"] for one in upcoming(tablet)}
    # The phone gets the whole copy, which the tablet never had.
    copy = json.loads(phone.pull()[ride_id]["plan_json"])
    assert (copy["id"], copy["local_date"], copy["sport"]) == (first["id"], "2027-02-06", "indoor_bike")
    assert copy["purpose"]

    # LOG-9: deleted on the phone, so the tablet offers it again and learns that its own copy no longer counts.
    again = {"plan_id": first["id"], "workout_json": json.dumps(first["ride"])}
    assert send(tablet, ride_id, **again).json()["deleted"] is False
    phone.apply(edit(ride_id, phone.pull()[ride_id]["revision_id"], deleted=True))
    assert first["id"] in {one["id"] for one in upcoming(tablet)}
    assert send(tablet, ride_id, **again).json()["deleted"] is True


# CUST-4
def test_a_custom_ride_keeps_its_name_on_the_phone(phone: Phone, tablet: Phone) -> None:
    far = (plans.home_today() + timedelta(days=1)).isoformat()
    fields = CUSTOM | {"sport": "indoor_bike", "local_date": far, "name": "My private name", "target_rpe": None}
    custom = put(fields | {"workout_json": json.dumps(STEPS)}, type="custom_workout")
    broken = put(fields | {"workout_json": "not json"}, type="custom_workout")
    phone.push(custom, broken)
    assert [one["id"] for one in upcoming(tablet)] == [custom["record_id"]]
    ride_id = uuid7()
    send(tablet, ride_id, plan_id=custom["record_id"])
    assert upcoming(tablet) == []
    assert json.loads(phone.pull()[ride_id]["plan_json"])["name"] == "My private name"


# TEST-1, CUST-2
def test_a_ramp_test_from_a_template_gives_a_result_on_the_tablet(phone: Phone, tablet: Phone) -> None:
    far = (plans.home_today() + timedelta(days=1)).isoformat()
    template = json.dumps({"test": True, "test_values": {"ftp_percent": 75}, "purpose": "Private purpose."})
    fields = CUSTOM | {"sport": "indoor_bike", "local_date": far, "target_rpe": None}
    phone.push(put(fields | {"workout_json": json.dumps(STEPS), "template_json": template}, type="custom_workout"))
    (ride,) = upcoming(tablet)
    assert (ride["test"], ride["test_values"]) == (True, {"ftp_percent": 75})
    assert "rivate" not in json.dumps(ride)


def test_the_newest_ftp_counts(phone: Phone, tablet: Phone) -> None:
    assert tablet.get("/ride/upcoming").json()["ftp"] is None
    phone.push(stat("ftp", 110, "2027-01-20"), stat("ftp", 100, "2027-01-10"))
    assert tablet.get("/ride/upcoming").json()["ftp"] == 110
