"""The level goes up automatically, the season after a race is planned from the start, and workouts repeat (CAL-28,
CAL-30, CAL-31)."""

import json
from collections.abc import Iterator
from dataclasses import replace
from datetime import date, timedelta
from math import ceil
from pathlib import Path
from typing import Any

import pytest
from conftest import INJURY, SWIM, edit, log_in, put
from fastapi.testclient import TestClient
from test_first_days import begin, said
from test_plans import REAL
from test_reviews import Season

from opeka import plans
from opeka.app import create_app
from opeka.config import Config
from opeka.server import open_server

WEEK = timedelta(weeks=1)
MONDAY = date(2027, 2, 1)


@pytest.fixture
def newcomer(ready: Config, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture) -> Iterator[Season]:
    monkeypatch.setattr(plans, "home_today", lambda: MONDAY)
    config = replace(ready, library_dir=Path(REAL))
    with TestClient(create_app(lambda: open_server(config))) as client:
        yield Season(log_in(client, "phone"), monkeypatch)
    assert [one.getMessage() for one in caplog.records if "could not be updated" in one.getMessage()] == []


def train(season: Season, first: date, end: date, share: float = 1) -> None:
    """Logs this share of the workouts of each week, all of a week at once."""
    while first < end:
        season.go(first)
        found = season.planned(first)
        values = [
            SWIM
            | {"plan_id": one["id"], "plan_json": json.dumps(one), "sport": one["sport"], "water": None}
            | {"duration_s": one["minutes"] * 60, "local_date": one["local_date"], "rpe": None}
            for one in found[: ceil(len(found) * share)]
        ]
        for value in values:
            if value["sport"] == "strength":
                value["sets_json"] = "[]"
        season.phone.push(*(put(value) for value in values))
        first += WEEK
    season.go(end)


def stats(season: Season, name: str) -> list[str]:
    """Oldest first."""
    found = season.phone.pull().items()
    mine = [(one["local_date"], key, one["text"]) for key, one in found if one.get("name") == name]
    return [text for *_, text in sorted(mine)]


ROOM = {"weekday_morning": 2700, "weekday_evening": 2700, "weekend_morning": 7200, "weekend_evening": 3600}


# CAL-30
def test_a_beginner_moves_up_after_six_good_months(newcomer: Season) -> None:
    begin(newcomer, MONDAY, "beginner", "none", **ROOM)
    # February to July. August begins with the week of its first Thursday.
    end = date(2027, 8, 2)
    train(newcomer, MONDAY, end - WEEK)
    newcomer.phone.apply(said("winter", "on", newcomer.today))
    assert stats(newcomer, "level") == ["beginner"]
    train(newcomer, end - WEEK, end)
    newcomer.reviews()
    assert stats(newcomer, "level") == ["beginner", "intermediate"]
    assert stats(newcomer, "level_up") == ["intermediate"]
    now = [len(newcomer.planned(end + at * WEEK)) for at in range(-1, 8)]
    # At most one more workout in two weeks.
    assert all(count <= now[0] + 1 + at // 2 for at, count in enumerate(now[1:])), now

    # The undo writes the old level again, and the months start again.
    newcomer.phone.apply(said("level", "beginner", newcomer.today))
    newcomer.reviews()
    assert stats(newcomer, "level")[-1] == "beginner"
    train(newcomer, end, end + 4 * WEEK)
    newcomer.reviews()
    assert stats(newcomer, "level_up") == ["intermediate"]


# CAL-30: too little time holds the level back, and the monthly report says so again
def test_too_little_time_keeps_the_level(newcomer: Season) -> None:
    little = dict.fromkeys(ROOM, 0) | {"weekday_morning": 1500, "weekend_morning": 1800}
    begin(newcomer, MONDAY, "beginner", "none", **little)
    train(newcomer, MONDAY, date(2027, 8, 9))
    newcomer.reviews()
    assert stats(newcomer, "level_up") == []
    month = newcomer.phone.get("/monthly-reviews").json()[0]
    assert "fits the beginner level" in month["time_note"]


# CAL-30: half of the workouts is enough, and weeks with an injury count neither way
def test_weeks_with_an_injury_are_left_out(newcomer: Season) -> None:
    begin(newcomer, MONDAY, "beginner", "none", **ROOM)
    train(newcomer, MONDAY, date(2027, 3, 29), share=0.5)
    hurt = put(INJURY | {"start_date": "2027-03-29", "severity": 5, "location": "shoulder"}, type="injury_illness")
    newcomer.phone.apply(hurt)
    newcomer.go(date(2027, 4, 26))
    check = {"injury_id": hurt["record_id"], "local_date": "2027-04-25", "severity": 0, "walking": None}
    newcomer.phone.apply(put(check | {"deleted": False}, type="injury_check"))
    # April has one more week, which is too few to count. The others do.
    train(newcomer, date(2027, 4, 26), date(2027, 8, 2))
    newcomer.reviews()
    assert stats(newcomer, "level_up") == []
    train(newcomer, date(2027, 8, 2), date(2027, 8, 30))
    newcomer.reviews()
    assert stats(newcomer, "level_up") == ["intermediate"]


# CAL-31, CAL-4: the server only stores these, and the app creates each workout
def test_series_and_places_are_kept(newcomer: Season) -> None:
    phone = newcomer.phone
    series: dict[str, Any] = {"kind": "add", "sport": "run", "local_date": "2027-02-03"}
    series |= {"custom_json": "{}", "conflicts": "replace", "deleted": False}
    made = put(series, type="series")
    phone.apply(made)
    phone.apply(edit(made["record_id"], None, local_date="2027-02-10") | {"type": "series"})
    assert phone.pull()[made["record_id"]]["local_date"] == "2027-02-10"
    refused = [
        put(series | {"kind": "remove"}, type="series"),
        put(series | {"custom_json": None}, type="series"),
        put(series | {"sport": None}, type="series"),
    ]
    assert {one["status"] for one in phone.push(*refused)} == {"rejected"}
    change = {"name": "Easy run", "local_date": None, "part": None, "place": 1, "removed": False, "deleted": False}
    moved = put(change, type="plan_change")
    phone.apply(moved)
    assert phone.pull()[moved["record_id"]]["place"] == 1
