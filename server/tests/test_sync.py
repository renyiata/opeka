import json
from datetime import UTC, datetime, timedelta
from typing import Any

import pytest
from conftest import (
    CHANGE,
    CUSTOM,
    DONE,
    EXERCISE,
    INJURY,
    LIFTING,
    PHASE,
    RACE,
    RIDE,
    SLEEP,
    STAT,
    SWIM,
    WEEK,
    WEIGHT,
    Phone,
    edit,
    log_in,
    put,
    run,
)
from fastapi.testclient import TestClient
from sqlalchemy import text

from opeka import sync
from opeka.app import create_app
from opeka.backup import make_backup
from opeka.config import Config
from opeka.ids import uuid7
from opeka.server import open_server

TRAVEL = {"kind": "travel", "start_date": "2027-01-11", "end_date": "2027-01-13"}


@pytest.fixture
def phone(client: TestClient) -> Phone:
    return log_in(client, "Test phone")


@pytest.fixture
def tablet(client: TestClient) -> Phone:
    return log_in(client, "Test tablet")


def add(phone: Phone, fields: dict[str, Any]) -> tuple[str, str]:
    """Returns the ID and first revision of a new record."""
    mutation = put(fields)
    return mutation["record_id"], phone.apply(mutation)["revision_id"]


def rows(client: TestClient, table: str) -> int:
    with client.app.state.server.engine.connect() as db:  # type: ignore[attr-defined]
        return int(db.scalar(text(f"SELECT count(*) FROM {table}")))


def test_a_ride_reaches_the_other_device(phone: Phone, tablet: Phone) -> None:
    event = {"id": uuid7(), "t_ms": 1500, "type": "pause", "data_json": "{}"}
    mutation = put(RIDE, events=[event])
    phone.apply(mutation)
    data = tablet.pull()[mutation["record_id"]]
    assert {name: data[name] for name in RIDE} == RIDE
    assert data["events"] == [event]
    assert data["samples_sha256"] is None


# SYS-4: also a lost response, where the device sends the same outbox entry again.
def test_repeated_pushes_change_nothing(client: TestClient, phone: Phone) -> None:
    created = put(RIDE, events=[{"id": uuid7(), "t_ms": 1, "type": "skip", "data_json": "{}"}])
    first = phone.push(created)
    changed = edit(created["record_id"], first[0]["revision_id"], rpe=5)
    second = phone.push(changed)
    tables = ("completed_workout", "workout_event", "record_revision", "change_log", "applied_mutation", "conflict")
    before = [rows(client, table) for table in tables]
    for _ in range(3):
        assert phone.push(created, changed) == first + second
    assert [rows(client, table) for table in tables] == before


# SYS-4: a crash after the change but before the answer was stored must undo both.
def test_a_change_and_its_answer_are_saved_together(
    client: TestClient, phone: Phone, monkeypatch: pytest.MonkeyPatch
) -> None:
    mutation = put(RIDE)
    with monkeypatch.context() as broken:
        broken.setattr(sync.Result, "model_dump_json", lambda self: 1 / 0)
        with pytest.raises(ZeroDivisionError):
            phone.push(mutation)
    assert rows(client, "completed_workout") == rows(client, "change_log") == 0
    phone.apply(mutation)
    assert rows(client, "completed_workout") == 1


def test_a_reused_mutation_id_is_rejected(phone: Phone) -> None:
    first, second = put(RIDE), put(SWIM)
    second["mutation_id"] = first["mutation_id"]
    phone.apply(first)
    assert phone.push(second)[0]["reason"] == "mutation_id_reused"


def test_one_bad_entry_does_not_hold_up_the_others(phone: Phone) -> None:
    bad = [
        ("unknown_type", put(RIDE) | {"type": "from_a_newer_app"}),
        ("unknown_type", put(RIDE) | {"action": "delete"}),
        ("unknown_record", edit(uuid7(), None, rpe=5)),
        ("invalid", put(RIDE | {"rpe": 11})),
        ("invalid", put(RIDE | {"rpe": True})),
        ("invalid", put(RIDE | {"status": "active"})),
        ("invalid", put(RIDE | {"started_at": "2027-01-10T17:00:00"})),
        ("invalid", put(RIDE | {"started_at": "2027-01-10T17:00:00-05:00"})),
        ("invalid", put(RIDE | {"duration_s": 60})),
        ("invalid", put(RIDE | {"rpe_reason": "surprise"})),
        ("invalid", put(SWIM | {"local_date": "2027-1-11"})),
        ("invalid", put(SWIM | {"local_date": None})),
        ("invalid", put(SWIM | {"duration_s": 0})),
        ("invalid", put(SWIM | {"started_at": "2027-01-11T12:00:00Z"})),
        ("invalid", put(CUSTOM | {"target_rpe": None}, type="custom_workout")),
        ("invalid", put(CUSTOM | {"sport": "indoor_bike"}, type="custom_workout")),
        ("invalid", put(INJURY | {"severity": 11}, type="injury_illness")),
        ("invalid", put(INJURY | {"kind": "illness"}, type="injury_illness")),
        ("invalid", put({"kind": "travel", "start_date": "2027-01-11"}, type="injury_illness")),
        ("invalid", put(TRAVEL | {"end_date": "2027-01-10"}, type="injury_illness")),
        ("unknown_record", edit(uuid7(), None, severity=1) | {"type": "injury_illness"}),
        ("invalid", put(SWIM | {"sets_json": json.dumps(DONE)})),
        ("invalid", put(LIFTING | {"sets_json": "{}"})),
        ("invalid", put(LIFTING | {"sets_json": json.dumps([DONE[0] | {"sets": [{"reps": 8}]}])})),
        ("invalid", put(EXERCISE | {"weight": None}, type="exercise")),
        ("invalid", put(EXERCISE | {"step": -5}, type="exercise")),
        ("invalid", put(EXERCISE | {"kind": "timed"}, type="exercise")),
        ("invalid", put(WEIGHT | {"weight": 0.0}, type="body_weight")),
        ("invalid", put(WEIGHT | {"weight_unit": None}, type="body_weight")),
        ("invalid", put(SLEEP | {"score": 101}, type="sleep_score")),
        ("invalid", put(SLEEP | {"score": 50.5}, type="sleep_score")),
        ("invalid", put(SLEEP | {"score": 101}, type="training_readiness")),
        ("invalid", put(STAT | {"name": "surprise"}, type="user_stat")),
        ("invalid", put(STAT | {"value": 100.5}, type="user_stat")),
        ("invalid", put(STAT | {"value": 0.0}, type="user_stat")),
        ("invalid", put(STAT | {"text": "invented"}, type="user_stat")),
        ("invalid", put(STAT | {"name": "target_weight"}, type="user_stat")),
        ("invalid", put(STAT | {"name": "gender"}, type="user_stat")),
        ("invalid", put(STAT | {"name": "birth_date", "value": None, "text": "long ago"}, type="user_stat")),
        ("invalid", put(PHASE | {"end_date": "2027-01-10"}, type="weight_phase")),
        ("invalid", put(PHASE | {"kind": "hold"}, type="weight_phase")),
        ("invalid", put(PHASE | {"weight_unit": None}, type="weight_phase")),
        ("invalid", put(RACE | {"priority": "d"}, type="race")),
        ("invalid", put(RACE | {"swim_m": 0.0}, type="race")),
        ("invalid", put(RACE | {"name": None}, type="race")),
        ("invalid", put(WEEK | {"local_date": "2027-01-05"}, type="training_week")),
        ("invalid", put(WEEK | {"swim_s": 60}, type="training_week")),
        ("invalid", put(WEEK | {"bike_s": None}, type="training_week")),
        ("invalid", put(WEEK | {"normal": None}, type="training_week")),
        ("invalid", put(RIDE | {"notes": "\ud800"})),
        ("invalid", put(RIDE | {"sample_count": 2**70})),
        ("invalid", put(RIDE | {"surprise": 1})),
        ("invalid", put({name: value for name, value in RIDE.items() if name != "ftp_used"})),
        ("invalid", put(SWIM | {"ftp_used": 100})),
        ("invalid", put(SWIM, events=[{"id": uuid7(), "t_ms": 1, "type": "skip", "data_json": "{}"}])),
    ]
    good = put(SWIM)
    results = phone.push(*(mutation for _, mutation in bad), good)
    assert [result["reason"] for result in results] == [reason for reason, _ in bad] + [None]
    assert list(phone.pull()) == [good["record_id"]]


# SYS-6: same base, different fields
def test_different_fields_merge(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE)
    assert phone.apply(edit(ride, base, rpe=5))["conflict_ids"] == []
    assert tablet.apply(edit(ride, base, notes="invented"))["conflict_ids"] == []
    data = phone.pull()[ride]
    assert (data["rpe"], data["notes"]) == (5, "invented")


# SYS-6: same field, different values
@pytest.mark.parametrize(("keep", "expected"), [("current", 5), ("other", 7)])
def test_the_same_field_keeps_both_until_i_decide(phone: Phone, tablet: Phone, keep: str, expected: int) -> None:
    ride, base = add(phone, RIDE)
    phone.apply(edit(ride, base, rpe=5))
    [conflict_id] = tablet.apply(edit(ride, base, rpe=7, notes="invented"))["conflict_ids"]

    data = tablet.pull()
    assert (data[ride]["rpe"], data[ride]["notes"]) == (5, "invented")
    assert (data[conflict_id]["other"], data[conflict_id]["settled_at"]) == (7, None)
    [conflict] = phone.get("/conflicts").json()
    assert (conflict["field"], conflict["current"], conflict["other"]) == ("rpe", 5, 7)

    path = f"/conflicts/{conflict_id}/resolve"
    choice = {"keep": keep, "revision_id": conflict["revision_id"]}
    assert phone.post(path, choice | {"revision_id": base}).status_code == 409
    for _ in range(2):  # SYS-4: the first answer may get lost.
        assert phone.post(path, choice).status_code == 204
    opposite = "other" if keep == "current" else "current"
    assert phone.post(path, choice | {"keep": opposite}).status_code == 409
    assert phone.get("/conflicts").json() == []
    data = tablet.pull()
    assert data[ride]["rpe"] == expected
    assert data[conflict_id]["outcome"] == keep


def test_the_same_value_twice_is_no_conflict(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE)
    phone.apply(edit(ride, base, rpe=5))
    assert tablet.apply(edit(ride, base, rpe=5))["conflict_ids"] == []


def test_several_offline_edits_on_one_device_are_no_conflict(phone: Phone) -> None:
    created = put(SWIM)
    ride = created["record_id"]
    results = phone.push(created, edit(ride, None, rpe=6), edit(ride, None, rpe=4), edit(ride, None, rpe=None))
    assert [result["conflict_ids"] for result in results] == [[]] * 4
    assert phone.pull()[ride]["rpe"] is None


# The second offline edit was made without knowing that the first one led to a conflict.
def test_a_later_offline_edit_replaces_only_its_own_conflict(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE)
    phone.apply(edit(ride, base, rpe=5))
    [first] = tablet.apply(edit(ride, base, rpe=7))["conflict_ids"]
    [second] = tablet.apply(edit(ride, base, rpe=8))["conflict_ids"]
    data = phone.pull()
    assert (data[ride]["rpe"], data[first]["outcome"], data[second]["other"]) == (5, "replaced", 8)


# The first edit merged with one from the other device, which the second edit did not know about.
def test_a_merge_does_not_hide_a_change_from_a_later_offline_edit(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE)
    phone.apply(edit(ride, base, notes="from the phone"))
    tablet.apply(edit(ride, base, rpe=7))
    assert len(tablet.apply(edit(ride, base, notes="from the tablet"))["conflict_ids"]) == 1
    assert phone.pull()[ride]["notes"] == "from the phone"


def test_an_edit_queued_before_settling_does_not_undo_it(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE)
    phone.apply(edit(ride, base, rpe=5))
    [conflict_id] = tablet.apply(edit(ride, base, rpe=7))["conflict_ids"]
    revision = tablet.pull()[ride]["revision_id"]
    tablet.post(f"/conflicts/{conflict_id}/resolve", {"keep": "other", "revision_id": revision})
    assert len(tablet.apply(edit(ride, base, rpe=9))["conflict_ids"]) == 1
    assert phone.pull()[ride]["rpe"] == 7


# SYS-6: one device deletes, the other edits. The record stays, whichever comes first.
@pytest.mark.parametrize("deleted_first", [True, False])
@pytest.mark.parametrize("fields", [SWIM, RIDE])
def test_deleting_what_the_other_device_edited_is_a_conflict(
    phone: Phone, tablet: Phone, fields: dict[str, Any], deleted_first: bool
) -> None:
    record, base = add(phone, fields)
    delete, change = edit(record, base, deleted=True), edit(record, base, rpe=8)
    order = [(phone, delete), (tablet, change)]
    results = [device.apply(mutation) for device, mutation in (order if deleted_first else reversed(order))]
    assert [len(result["conflict_ids"]) for result in results] == [0, 1]
    data = phone.pull()
    assert (data[record]["deleted"], data[record]["rpe"]) == (False, 8)
    [conflict] = phone.get("/conflicts").json()
    assert (conflict["field"], conflict["other"]) == ("deleted", True)
    choice = {"keep": "other", "revision_id": conflict["revision_id"]}
    assert phone.post(f"/conflicts/{conflict['id']}/resolve", choice).status_code == 204
    data = tablet.pull()
    assert (data[record]["deleted"], data[record]["rpe"]) == (True, 8)


# LOG-9: the data stays here, and an old copy on the other device does not bring the workout back.
def test_a_deleted_workout_keeps_its_data_and_does_not_return(phone: Phone, tablet: Phone) -> None:
    ride, base = add(phone, RIDE | {"rpe": 5})
    phone.apply(edit(ride, base, deleted=True))
    seen = tablet.pull()[ride]
    assert (seen["deleted"], seen["rpe"], seen["ftp_used"]) == (True, 5, 100)
    whole = put(RIDE | {"rpe": 5, "deleted": False}, ride, base)
    assert tablet.apply(whole)["conflict_ids"] == []
    assert tablet.apply(edit(ride, seen["revision_id"], deleted=False))["conflict_ids"] == []
    assert phone.pull()[ride]["deleted"] is True


# LOG-9, SYS-4: the restored server has forgotten the deletion and an answer.
@pytest.mark.parametrize("deleter_first", [True, False])
def test_a_deleted_workout_does_not_return_after_a_restore(ready: Config, deleter_first: bool) -> None:
    with TestClient(create_app(lambda: open_server(ready))) as client:
        phone, tablet = log_in(client, "Test phone"), log_in(client, "Test tablet")
        ride, base = add(phone, RIDE)
        backup = make_backup(ready, datetime.now(UTC) + timedelta(minutes=1))
        answered = phone.apply(edit(ride, base, rpe=5))["revision_id"]
        tablet.apply(edit(ride, answered, deleted=True))
        known = phone.pull()[ride]
    assert run(ready, "restore", backup.path.name).returncode == 0
    with TestClient(create_app(lambda: open_server(ready))) as client:
        phone._client = tablet._client = client
        whole = {name: known[name] for name in (*RIDE, "deleted")}
        for device in (tablet, phone) if deleter_first else (phone, tablet):
            assert device.apply(put(whole, ride, known["revision_id"]))["conflict_ids"] == []
        data = phone.pull()[ride]
        assert (data["deleted"], data["rpe"]) == (True, 5)
        assert phone.get("/conflicts").json() == []


# LOG-1, LOG-4, LOG-7, LOG-8, FUEL-1, CUST-1
def test_everything_i_can_log_reaches_the_other_device(phone: Phone, tablet: Phone) -> None:
    custom = put(CUSTOM | {"replaces_id": put(CUSTOM)["record_id"], "distance_m": 4828.03}, type="custom_workout")
    run_fields = SWIM | {
        "sport": "run",
        "max_hr": 180,
        "distance_m": 5000.5,
        "elevation_m": 12.0,
        "heat": "hot",
        "carbs_g": 40,
        "fluids_ml": 500,
        "sodium_mg": 300,
        "fuel_notes": "invented",
        "rpe_reason": "weather",
        "plan_id": custom["record_id"],
        "plan_json": "{}",
    }
    swim = SWIM | {"water": "pool", "distance_m": 914.4, "rpe_confirmed": True}
    sent = [custom, put(run_fields), put(swim), put(RIDE | {"local_date": "2027-01-10", "carbs_g": 30})]
    sent.append(put(INJURY | {"workout_id": sent[1]["record_id"]}, type="injury_illness"))
    sent.append(put({"kind": "illness", "start_date": "2027-01-11", "notes": "invented"}, type="injury_illness"))
    sent.append(put(TRAVEL, type="injury_illness"))
    # STR-1, STR-15, WT-1, SLEEP-1
    sent.append(put(LIFTING))
    sent.append(put(EXERCISE, type="exercise"))
    hold = {"kind": "timed", "reps": None, "hold_s": 30, "weight": None, "weight_unit": None}
    sent.append(put(EXERCISE | hold, type="exercise"))
    sent.append(put(WEIGHT, type="body_weight"))
    sent.append(put(SLEEP, type="sleep_score"))
    sent.append(put(SLEEP | {"score": 60}, type="training_readiness"))  # SLEEP-3
    # CAL-4
    sent.append(put(CHANGE, type="plan_change"))
    # UI-9, WT-3
    sent.append(put(STAT, type="user_stat"))
    sent.append(put(STAT | {"name": "threshold_run_pace_s_per_mi", "value": 600.0}, type="user_stat"))
    sent.append(put(STAT | {"name": "target_weight", "value": 100.5, "weight_unit": "lb"}, type="user_stat"))
    sent.append(put(STAT | {"name": "birth_date", "value": None, "text": "2000-01-31"}, type="user_stat"))
    sent.append(put(PHASE, type="weight_phase"))
    sent.append(put(PHASE | {"kind": "hold", "weekly_change": None, "weight_unit": None}, type="weight_phase"))
    # CAL-3, CAL-8, CAL-12
    sent.append(put(STAT | {"name": "available_weekday_evening_s", "value": 0.0}, type="user_stat"))
    sent.append(put(RACE, type="race"))
    sent.append(put(RACE | {"swim_m": None, "bike_m": None, "run_m": None, "climb_m": None}, type="race"))
    sent.append(put(WEEK, type="training_week"))
    assert [result["status"] for result in phone.push(*sent)] == ["applied"] * len(sent)
    data = tablet.pull()
    for mutation in sent:
        found = data[mutation["record_id"]]
        assert {name: found[name] for name in mutation["fields"]} == mutation["fields"]


# CAL-3: no time at all is a valid limit, but an FTP of zero is not.
def test_only_availability_can_be_corrected_to_zero(phone: Phone) -> None:
    ftp = put(STAT, type="user_stat")
    limit = put(STAT | {"name": "available_weekend_evening_s", "value": 3600.0}, type="user_stat")
    for created in (ftp, limit):
        phone.apply(created)
    [refused] = phone.push(edit(ftp["record_id"], None, value=0.0) | {"type": "user_stat"})
    assert refused["reason"] == "invalid"
    phone.apply(edit(limit["record_id"], None, value=0.0) | {"type": "user_stat"})
    data = phone.pull()
    assert (data[ftp["record_id"]]["value"], data[limit["record_id"]]["value"]) == (STAT["value"], 0)


# LOG-3, SYS-6: the same rules hold for every type of record.
@pytest.mark.parametrize(
    ("kind", "fields", "name", "values"),
    [
        ("custom_workout", CUSTOM, "duration_s", (600, 900)),
        ("injury_illness", INJURY, "severity", (2, 3)),
        ("exercise", EXERCISE, "weight", (105, 110)),
        ("exercise", EXERCISE | {"step": 5}, "step", (0, 10)),
        ("body_weight", WEIGHT, "weight", (101, 102)),
        ("sleep_score", SLEEP, "score", (51, 52)),
        ("training_readiness", SLEEP, "score", (51, 52)),
        ("user_stat", STAT, "value", (101, 102)),
        ("plan_change", CHANGE, "local_date", ("2027-01-14", "2027-01-15")),
        ("weight_phase", PHASE, "weekly_change", (0.2, 0.3)),
        ("race", RACE, "climb_m", (100, 200)),
        ("training_week", WEEK, "bike_s", (4200, 4800)),
    ],
)
def test_other_records_merge_like_workouts(
    phone: Phone, tablet: Phone, kind: str, fields: dict[str, Any], name: str, values: tuple[Any, Any]
) -> None:
    created = put(fields, type=kind)
    record, base = created["record_id"], phone.apply(created)["revision_id"]
    phone.apply(edit(record, base, **{name: values[0]}) | {"type": kind})
    [conflict_id] = tablet.apply(edit(record, base, **{name: values[1]}) | {"type": kind})["conflict_ids"]
    [conflict] = phone.get("/conflicts").json()
    assert (conflict["record_type"], conflict["current"], conflict["other"]) == (kind, *values)
    choice = {"keep": "other", "revision_id": conflict["revision_id"]}
    assert phone.post(f"/conflicts/{conflict_id}/resolve", choice).status_code == 204
    seen = tablet.pull()[record]
    assert seen[name] == values[1]
    phone.apply(edit(record, seen["revision_id"], deleted=True) | {"type": kind})
    assert tablet.pull()[record]["deleted"] is True


# SYS-5
def test_what_a_trainer_recorded_never_changes(phone: Phone) -> None:
    ride, base = add(phone, RIDE)
    for change in ({"ftp_used": 200}, {"local_date": "2027-01-09"}, {"status": "completed"}, {"workout_json": "{}"}):
        assert phone.push(edit(ride, base, **change))[0]["reason"] == "recorded_data_differs"
    other_events = put(RIDE, ride, base, events=[{"id": uuid7(), "t_ms": 1, "type": "skip", "data_json": "{}"}])
    assert phone.push(other_events)[0]["reason"] == "recorded_data_differs"
    data = phone.pull()[ride]
    assert {name: data[name] for name in RIDE} == RIDE


# LOG-3
def test_every_version_of_an_answer_is_kept(client: TestClient, phone: Phone) -> None:
    ride, revision = add(phone, RIDE)
    for rpe in (5, 6, None):
        revision = phone.apply(edit(ride, revision, rpe=rpe))["revision_id"]
    with client.app.state.server.engine.connect() as db:  # type: ignore[attr-defined]
        found = db.scalars(text("SELECT fields_json FROM record_revision ORDER BY seq")).all()
    assert [json.loads(fields)["rpe"] for fields in found] == [None, 5, 6, None]


def test_pulling_page_by_page_misses_nothing(phone: Phone, tablet: Phone) -> None:
    swims = [put(SWIM) for _ in range(150)]
    phone.push(*swims[:100])
    phone.push(*swims[100:])
    first = tablet.get("/sync/pull", params={"cursor": 0}).json()
    assert (len(first["changes"]), first["more"]) == (100, True)
    # A record that changes between two pages comes again later.
    changed = swims[0]["record_id"]
    phone.apply(edit(changed, first["changes"][0]["data"]["revision_id"], rpe=9))
    rest = tablet.pull(first["cursor"])
    assert rest[changed]["rpe"] == 9
    assert {change["id"] for change in first["changes"]} | set(rest) == {swim["record_id"] for swim in swims}
    last = tablet.get("/sync/pull", params={"cursor": 0}).json()["cursor"]
    assert last > 0


def test_nothing_new_keeps_the_cursor(phone: Phone) -> None:
    add(phone, SWIM)
    cursor = phone.get("/sync/pull").json()["cursor"]
    again = phone.get("/sync/pull", params={"cursor": cursor}).json()
    assert (again["changes"], again["cursor"], again["more"]) == ([], cursor, False)


# Section 13: the database is restored from backup. SYS-4
def test_devices_bring_a_restored_server_up_to_date(ready: Config) -> None:
    with TestClient(create_app(lambda: open_server(ready))) as client:
        phone, tablet = log_in(client, "Test phone"), log_in(client, "Test tablet")
        old, base = add(phone, RIDE)
        swim, swim_base = add(phone, SWIM)
        backup = make_backup(ready, datetime.now(UTC) + timedelta(minutes=1))

        # All of this is lost by the restore.
        new = put(SWIM)
        phone.apply(new)
        phone.apply(edit(old, base, rpe=5))
        tablet.apply(edit(old, base, notes="invented"))
        tablet.apply(edit(swim, swim_base, rpe=8))
        known = phone.pull()
        old_id = phone.server_id

    assert run(ready, "restore", backup.path.name).returncode == 0

    with TestClient(create_app(lambda: open_server(ready))) as client:
        phone._client = tablet._client = client
        assert phone.get("/sync/pull").json()["server_id"] != old_id

        def resend(device: Phone, fields: dict[str, Any], record_id: str) -> list[str]:
            data = known[record_id]
            whole = {name: data[name] for name in fields}
            ids: list[str] = device.apply(put(whole, record_id, data["revision_id"]))["conflict_ids"]
            return ids

        for device in (phone, tablet):
            assert resend(device, RIDE, old) == []
            assert resend(device, SWIM, new["record_id"]) == []
        # Blank answers are filled in. A corrected one can't be told from an old one here, so I decide once.
        conflicts = resend(tablet, SWIM, swim)
        assert len(conflicts) == 1

        data = phone.pull()
        assert len([found for found in data.values() if "sport" in found]) == 3
        assert (data[old]["rpe"], data[old]["notes"]) == (5, "invented")
        assert (data[swim]["rpe"], data[conflicts[0]]["other"]) == (4, 8)


# An old copy on one device must not undo, or argue with, what the other device changed after a restore.
def test_sending_an_unchanged_old_copy_again_is_harmless(phone: Phone, tablet: Phone) -> None:
    swim, base = add(phone, SWIM)
    phone.apply(edit(swim, base, rpe=9))
    assert tablet.apply(put(SWIM, swim, base))["conflict_ids"] == []
    assert tablet.apply(put(SWIM | {"notes": "invented"}, swim, base))["conflict_ids"] == []
    data = phone.pull()[swim]
    assert (data["rpe"], data["notes"]) == (9, "invented")


# SYS-15
def test_health_details_are_never_logged(phone: Phone, caplog: pytest.LogCaptureFixture) -> None:
    caplog.set_level("DEBUG")
    phone.push(put(SWIM | {"notes": "a private detail"}), put(SWIM | {"notes": "a private detail", "rpe": 99}))
    answer = phone.post("/sync/push", {"mutations": "a private detail"})
    assert answer.status_code == 422
    assert "private detail" not in answer.text + caplog.text
