"""The first days of someone new (CAL-25, CAL-26, P59)."""

import json
from collections.abc import Iterator
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest
from conftest import RIDE, SWIM, Phone, log_in, put
from fastapi.testclient import TestClient
from test_plans import REAL, stat
from test_reviews import Season

from opeka import plans
from opeka.app import create_app
from opeka.config import Config
from opeka.samples import COLUMNS
from opeka.server import open_server

WEEK = timedelta(weeks=1)
DAY = timedelta(days=1)
MONDAY = date(2027, 2, 8)
"""The first Monday after the start."""
WEDNESDAY = date(2027, 2, 3)


def said(name: str, text: str, day: date) -> dict[str, Any]:
    return put({"name": name, "local_date": day.isoformat(), "text": text, "deleted": False}, type="user_stat")


def begin(
    season: Season, day: date = WEDNESDAY, level: str = "intermediate", unknown: str = "swim bike run", **more: float
) -> None:
    """What the first start of the app saves."""
    season.go(day)
    time = {"weekday_morning": 0, "weekday_evening": 5400, "weekend_morning": 7200, "weekend_evening": 0} | more
    season.phone.push(
        *(stat(f"available_{name}_s", value, day.isoformat()) for name, value in time.items()),
        said("level", level, day),
        said("training_for", "olympic", day),
        said("first_week", "level", day),
        said("settling_in", unknown, day),
    )


@pytest.fixture
def newcomer(ready: Config, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture) -> Iterator[Season]:
    monkeypatch.setattr(plans, "home_today", lambda: WEDNESDAY)
    config = replace(ready, library_dir=Path(REAL))
    with TestClient(create_app(lambda: open_server(config))) as client:
        yield Season(log_in(client, "phone"), monkeypatch)
    assert [one.getMessage() for one in caplog.records if "could not be updated" in one.getMessage()] == []


def between(season: Season, first: date, end: date, sport: str = "") -> list[dict[str, Any]]:
    found = season.phone.get("/plan").json()["workouts"]
    return [
        one
        for one in found
        if first.isoformat() <= one["local_date"] < end.isoformat() and one["sport"].endswith(sport)
    ]


def do(season: Season, one: dict[str, Any], off: float | None, **more: Any) -> str:
    """Logs the workout, with this difference from the expected RPE."""
    season.go(date.fromisoformat(one["local_date"]))
    values = {
        "plan_id": one["id"],
        "plan_json": json.dumps(one),
        "sport": one["sport"],
        "duration_s": one["minutes"] * 60,
    }
    values |= {
        "rpe": None if off is None else max(1, min(10, round((one.get("rpe") or 5) + off))),
        "local_date": one["local_date"],
    }
    record = put(SWIM | values | more)
    season.phone.apply(record)
    return str(record["record_id"])


def ride(phone: Phone, one: dict[str, Any], watts: int, off: float) -> None:
    """By feel (RIDE-12), with a constant power."""
    content = {"schema": 1, "id": one["id"], "name": one["name"], "reference_watts": 100, "steps": one["ride"]["steps"]}
    done = RIDE | {"plan_id": one["id"], "plan_json": json.dumps(one), "local_date": one["local_date"]}
    done |= {"workout_json": json.dumps(content), "rpe": round((one.get("rpe") or 5) + off), "ftp_used": 100}
    done |= {"sample_count": 60, "workout_ms": 60_000, "status": "completed"}
    record = put(done)
    phone.apply(record)
    lines = [f"{record['record_id']},{n},{n * 1000},{n * 1000},{watts},{watts},80.5,7.25,riding" for n in range(1, 61)]
    phone.upload(record["record_id"], ("\r\n".join([",".join(COLUMNS), *lines]) + "\r\n").encode())


# CAL-25
@pytest.mark.parametrize("days", range(7))
def test_there_is_a_workout_on_the_first_day(newcomer: Season, days: int) -> None:
    first = date(2027, 2, 1) + days * DAY
    begin(newcomer, first)
    today = between(newcomer, first, first + DAY)
    assert today
    monday = first if days == 0 else MONDAY
    week_0 = between(newcomer, first, monday)
    week_1 = between(newcomer, monday, monday + WEEK)
    assert not any(one.get("hard") or one.get("test") for one in week_0 + week_1)
    # No more than what the first week has, and what is left of its days.
    assert len(week_0) <= 1 + sum(date.fromisoformat(one["local_date"]).weekday() >= days for one in week_1)
    assert sum(one["minutes"] for one in week_0) <= sum(one["minutes"] for one in week_1)
    # Strength is in the evening of a day with another workout.
    sports = [one for one in week_0 if one["sport"] != "strength"]
    assert len({one["local_date"] for one in sports}) == len(sports)


# CAL-25: the rest day of the usual week comes later then.
def test_a_monday_begins_with_the_first_workout_of_the_week(newcomer: Season) -> None:
    begin(newcomer, MONDAY, unknown="none")
    week = between(newcomer, MONDAY, MONDAY + WEEK)
    assert [one["local_date"] for one in week][0] == MONDAY.isoformat()
    assert (MONDAY + DAY).isoformat() not in {one["local_date"] for one in week}


# CAL-25
def test_the_first_days_do_not_move_the_first_week(newcomer: Season) -> None:
    begin(newcomer, unknown="none")

    def planned() -> list[tuple[Any, ...]]:
        found = between(newcomer, MONDAY, MONDAY + 3 * WEEK)
        return [(one["local_date"], one["name"], one["minutes"], one.get("lines")) for one in found]

    before = planned()
    for one in between(newcomer, WEDNESDAY, MONDAY):
        do(newcomer, one, 0)
    newcomer.go(MONDAY)
    assert planned() == before
    assert len(newcomer.reviews()) == 1


# CAL-25: a day without available time stays free
def test_a_day_without_time_stays_free(newcomer: Season) -> None:
    begin(newcomer, weekday_evening=0)
    assert between(newcomer, WEDNESDAY, WEDNESDAY + DAY) == []
    assert between(newcomer, WEDNESDAY, MONDAY)


# CAL-25: someone whose race is far away trains until its first week too.
def test_a_race_far_away_does_not_leave_weeks_without_a_plan(newcomer: Season) -> None:
    race = {"name": "Test race", "local_date": "2028-06-11", "priority": "a", "bike_m": 40000.0, "deleted": False}
    newcomer.go(WEDNESDAY)
    newcomer.phone.push(put(race, type="race"))
    begin(newcomer)
    for week in range(35):
        assert between(newcomer, MONDAY + week * WEEK, MONDAY + (week + 1) * WEEK), week


# CAL-26
def test_the_first_weeks_are_shorter_where_i_know_no_value(newcomer: Season) -> None:
    begin(newcomer, unknown="run")
    runs = [one["minutes"] for one in between(newcomer, MONDAY, MONDAY + 3 * WEEK, "run")]
    rides = [one["minutes"] for one in between(newcomer, MONDAY, MONDAY + 3 * WEEK, "bike")]
    base = newcomer.phone.pull()
    stat_id = next(id for id, one in base.items() if one.get("name") == "settling_in")
    edit = {"action": "edit", "base_revision": base[stat_id]["revision_id"], "fields": {"text": "none"}}
    newcomer.phone.apply(said("settling_in", "none", WEDNESDAY) | {"record_id": stat_id} | edit)
    usual = [one["minutes"] for one in between(newcomer, MONDAY, MONDAY + 3 * WEEK, "run")]
    count = len(between(newcomer, MONDAY, MONDAY + 2 * WEEK, "run"))
    assert all(less < more for less, more in zip(runs[:count], usual[:count], strict=True))
    assert runs[count:] == usual[count:]
    assert rides == [one["minutes"] for one in between(newcomer, MONDAY, MONDAY + 3 * WEEK, "bike")]


# CAL-26, RPE-4, RPE-5
@pytest.mark.parametrize(("off", "percent"), [(2, 10), (5, 20)])
def test_a_workout_that_felt_harder_shortens_the_next_one(newcomer: Season, off: int, percent: int) -> None:
    begin(newcomer)
    first, second, third = between(newcomer, WEDNESDAY, MONDAY + 2 * WEEK, "run")[:3]
    logged = do(newcomer, first, off)
    shorter, same = between(newcomer, WEDNESDAY + DAY, MONDAY + 2 * WEEK, "run")[:2]
    assert shorter["minutes"] < second["minutes"]
    assert f"{percent}% shorter" in shorter["note"]
    assert same == third
    (note,) = newcomer.phone.get("/plan").json()["settled"]
    assert (note["id"], note["sport"], note["until"]) == (logged, "run", second["local_date"])
    assert f"{percent}% shorter" in note["text"]

    # The change can be taken back.
    newcomer.phone.apply(said("settling_kept", logged, WEDNESDAY))
    assert between(newcomer, WEDNESDAY + DAY, MONDAY + 2 * WEEK, "run")[0] == second
    assert newcomer.phone.get("/plan").json().get("settled", []) == []


# CAL-26
def test_two_easier_ones_in_a_row_end_the_careful_start(newcomer: Season) -> None:
    begin(newcomer, unknown="run")
    runs = between(newcomer, WEDNESDAY, MONDAY + 2 * WEEK, "run")
    do(newcomer, runs[0], -2)
    assert newcomer.phone.get("/plan").json().get("settled", []) == []
    do(newcomer, runs[1], -2)
    after = between(newcomer, newcomer.today + DAY, MONDAY + 2 * WEEK, "run")
    assert all(now["minutes"] >= then["minutes"] for now, then in zip(after, runs[2:], strict=True))
    assert sum(one["minutes"] for one in after) > sum(one["minutes"] for one in runs[2:])
    assert "back to the usual time" in newcomer.phone.get("/plan").json()["settled"][0]["text"]


# CAL-26
@pytest.mark.parametrize("off", [None, 0])
def test_an_unrated_or_expected_workout_changes_nothing(newcomer: Season, off: float | None) -> None:
    begin(newcomer)
    runs = between(newcomer, WEDNESDAY, MONDAY + 2 * WEEK, "run")
    do(newcomer, runs[0], off)
    assert between(newcomer, WEDNESDAY + DAY, MONDAY + 2 * WEEK, "run") == runs[1:]


# CAL-26: the weekly review doesn't repeat what the first weeks already do
def test_the_weekly_review_waits_until_the_first_weeks_are_over(newcomer: Season) -> None:
    begin(newcomer)
    for week in range(2):
        for one in between(newcomer, MONDAY + week * WEEK, MONDAY + (week + 1) * WEEK):
            if one["sport"] != "strength":
                do(newcomer, one, None if one.get("test") else 2, distance_m=5000.0)
        newcomer.go(MONDAY + (week + 1) * WEEK)
        titles = set(newcomer.items())
        assert ("Run, weekly time" in titles) == (week >= 1), week


# CAL-26, TEST-6
def test_the_first_weeks_end_with_a_careful_ftp_and_pace(newcomer: Season) -> None:
    begin(newcomer)
    paces = iter((720, 700, 760, 690, 710, 705, 700))
    for one in between(newcomer, WEDNESDAY, MONDAY + 2 * WEEK, "run"):
        do(newcomer, one, 0, distance_m=1609.344 * one["minutes"] * 60 / next(paces))
    watts = iter((90, 97, 95, 96, 92, 90))
    for one in between(newcomer, WEDNESDAY, MONDAY + 2 * WEEK, "indoor_bike"):
        newcomer.go(date.fromisoformat(one["local_date"]))
        ride(newcomer.phone, one, next(watts), 0)
    newcomer.go(MONDAY + WEEK)
    assert not {"FTP", "Easy run pace"} & set(newcomer.items())
    newcomer.go(MONDAY + 2 * WEEK)
    items = newcomer.items()
    assert (items["FTP"]["before"], items["FTP"]["after"], items["FTP"]["status"]) == (
        "not entered",
        "129 W",
        "waiting",
    )
    assert items["Easy run pace"]["after"].startswith("12:40")
    planned = between(newcomer, newcomer.today, newcomer.today + 2 * WEEK)
    assert newcomer.answer("FTP", "approve").status_code == 200
    stats = {one["name"]: one.get("value") for one in newcomer.phone.pull().values() if "name" in one}
    assert stats["ftp"] == 129
    # It is no test, so the first one stays where it is (FTP-3).
    assert between(newcomer, newcomer.today, newcomer.today + 2 * WEEK) == planned


# CAL-26: entering a value ends the careful start
def test_a_value_i_enter_ends_the_careful_start(newcomer: Season) -> None:
    begin(newcomer, unknown="run")
    careful = between(newcomer, MONDAY, MONDAY + WEEK, "run")
    newcomer.phone.apply(stat("easy_run_pace_s_per_mi", 700, WEDNESDAY.isoformat()))
    assert between(newcomer, MONDAY, MONDAY + WEEK, "run")[0]["minutes"] > careful[0]["minutes"]


# CAL-25, CAL-26: nothing changes for existing users
def test_without_the_question_the_plan_begins_on_monday(newcomer: Season) -> None:
    begin(newcomer)
    found = newcomer.phone.pull()
    stat_id = next(id for id, one in found.items() if one.get("name") == "settling_in")
    delete = {"action": "edit", "base_revision": found[stat_id]["revision_id"], "fields": {"deleted": True}}
    newcomer.phone.apply(said("settling_in", "none", WEDNESDAY) | {"record_id": stat_id} | delete)
    newest = newcomer.phone.get("/plan").json()
    assert newest["started"] == MONDAY.isoformat()
