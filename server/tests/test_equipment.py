"""Wear of shoes, chain, tires and brake pads (GEAR-1 to GEAR-6)."""

from datetime import date, timedelta
from typing import Any

import pytest
from conftest import SWIM, edit, put
from test_reviews import START, WEEK, Season
from test_reviews import season as season  # noqa: PLC0414

from opeka.estimate import M_PER_MILE
from opeka.samples import COLUMNS

MONDAY = START + WEEK
SHOE = {"kind": "shoe", "name": "Test shoe", "lifespan_m": 400 * M_PER_MILE, "start_m": 0}
CHAIN = {"kind": "chain", "name": "Test chain", "start_m": 1990 * M_PER_MILE, "start_date": START.isoformat()}
TIRES = CHAIN | {"kind": "tires", "name": "GP5000"}


def add(season: Season, fields: dict[str, Any]) -> str:
    one = put(fields, type="equipment")
    season.phone.apply(one)
    return str(one["record_id"])


def workout(season: Season, sport: str, miles: float | None, day: date = START, **more: Any) -> str:
    distance = None if miles is None else miles * M_PER_MILE
    one = put(SWIM | {"sport": sport, "local_date": day.isoformat(), "distance_m": distance, "duration_s": 3600} | more)
    season.phone.apply(one)
    return str(one["record_id"])


def miles(season: Season) -> dict[str, float]:
    return {one["id"]: round(one["wear_m"] / M_PER_MILE, 1) for one in season.phone.get("/equipment").json()}


def checks(season: Season) -> list[dict[str, Any]]:
    found: list[dict[str, Any]] = season.reviews()[0]["equipment"]
    return found


def reply(season: Season, part: str, answer: str) -> Any:
    return season.phone.post(
        f"/reviews/{season.reviews()[0]['id']}/equipment", {"equipment_id": part, "answer": answer}
    )


# GEAR-2, GEAR-3
def test_a_shoe_gets_only_the_runs_i_chose_it_for(season: Season) -> None:
    shoe, other = add(season, SHOE | {"start_m": 100 * M_PER_MILE}), add(season, SHOE)
    workout(season, "run", 5, shoe_id=shoe)
    workout(season, "run", 4)
    workout(season, "run", None, shoe_id=shoe)
    wrong = workout(season, "run", 7, shoe_id=shoe)
    assert miles(season) == {shoe: 112, other: 0}
    season.phone.apply(edit(wrong, None, distance_m=6 * M_PER_MILE))
    assert miles(season)[shoe] == 111
    season.phone.apply(edit(wrong, None, shoe_id=other))
    assert miles(season) == {shoe: 105, other: 6}
    season.phone.apply(edit(wrong, None, deleted=True))
    assert miles(season) == {shoe: 105, other: 0}


# GEAR-5, GEAR-6
def test_a_shoe_asks_from_80_percent_and_then_every_25_miles(season: Season) -> None:
    shoe = add(season, SHOE | {"start_m": 319 * M_PER_MILE})
    season.go(MONDAY)
    assert checks(season) == []
    run = workout(season, "run", 1, shoe_id=shoe)
    (check,) = checks(season)
    assert (check["name"], check["miles"], check["answer"]) == ("Test shoe", 320, None)
    assert "320 of about 400 miles (80%)" in check["text"]
    assert any("aches" in sign for sign in check["signs"])
    assert reply(season, shoe, "replaced").status_code == 422
    assert reply(season, shoe, "good").json()[0]["equipment"][0]["answer"] == "good"
    assert reply(season, shoe, "good").status_code == 409
    workout(season, "run", 24, MONDAY, shoe_id=shoe)
    season.go(MONDAY + WEEK)
    assert checks(season) == []
    season.phone.apply(edit(run, None, distance_m=2 * M_PER_MILE))
    assert [one["miles"] for one in checks(season)] == [345]


# GEAR-5: not answered
def test_an_unanswered_check_comes_back(season: Season) -> None:
    chain = add(season, CHAIN | {"start_m": 2000 * M_PER_MILE})
    season.go(MONDAY)
    assert [one["id"] for one in checks(season)] == [chain]
    season.go(MONDAY + timedelta(days=3))
    assert [one["id"] for one in checks(season)] == [chain]
    season.go(MONDAY + WEEK)
    assert [one["id"] for one in checks(season)] == [chain]
    first = season.reviews()[-1]
    assert first["equipment"][0]["answer"] is None
    late = season.phone.post(f"/reviews/{first['id']}/equipment", {"equipment_id": chain, "answer": "good"})
    assert late.status_code == 409


# GEAR-3, GEAR-5, GEAR-6
def test_every_ride_wears_the_chain_and_only_outdoor_rides_the_tires(season: Season) -> None:
    chain, tires = add(season, CHAIN), add(season, TIRES)
    workout(season, "outdoor_bike", 50, START - timedelta(days=1))
    workout(season, "outdoor_bike", 6)
    workout(season, "indoor_bike", 4)
    assert miles(season) == {chain: 2000, tires: 1996}
    workout(season, "outdoor_bike", 4)
    season.go(MONDAY)
    found = {one["kind"]: one for one in checks(season)}
    assert any("0.5%" in sign for sign in found["chain"]["signs"])
    assert any("two small holes" in sign for sign in found["tires"]["signs"])
    assert reply(season, chain, "replaced").status_code == 200
    assert reply(season, tires, "good").status_code == 200
    assert miles(season) == {chain: 0, tires: 2000}
    now = season.phone.pull()[chain]
    assert (now["start_m"], now["start_date"], now["name"]) == (0, MONDAY.isoformat(), "Test chain")
    workout(season, "outdoor_bike", 99, MONDAY)
    season.go(MONDAY + WEEK)
    assert checks(season) == []
    workout(season, "outdoor_bike", 1, MONDAY)
    assert [one["id"] for one in checks(season)] == [tires]


# GEAR-1, GEAR-5
@pytest.mark.parametrize(("brake", "shown", "hidden"), [("disc", "1 mm", "grooves"), ("rim", "grooves", "1 mm")])
def test_the_pads_follow_the_type_of_my_brakes(season: Season, brake: str, shown: str, hidden: str) -> None:
    add(season, TIRES | {"name": "Another tire", "start_m": 2000 * M_PER_MILE})
    season.go(MONDAY)
    text = " ".join(checks(season)[0]["signs"])
    assert "1 mm" in text and "grooves" in text and "two small holes" not in text
    add(season, {"kind": "brakes", "name": "Test brakes", "brake_type": brake, "start_m": 0})
    text = " ".join(checks(season)[0]["signs"])
    assert shown in text and hidden not in text


# GEAR-4
def test_indoor_power_becomes_miles_for_the_chain(season: Season) -> None:
    chain = add(season, CHAIN | {"start_m": 0})
    ride = _ride(season, [100] * 1800 + [None] * 60 + [0] * 60)
    assert season.phone.get("/equipment").json() == [{"id": chain, "wear_m": 0, "needs_weight": True}]
    weight = {"weight": 75, "weight_unit": "kg", "local_date": START.isoformat()}
    season.phone.apply(put(weight, type="body_weight"))
    # Half an hour at 100 W, by the formula of the race estimate. Seconds without power add nothing.
    assert miles(season)[chain] == pytest.approx(7.7, abs=0.05)
    season.phone.apply(edit(ride, None, deleted=True))
    assert miles(season)[chain] == 0


def _ride(season: Season, watts: list[int | None]) -> str:
    fields = SWIM | {
        "source": "recorded", "sport": "indoor_bike", "local_date": START.isoformat(), "duration_s": None,
        "started_at": f"{START}T12:00:00Z", "ended_at": f"{START}T13:00:00Z", "workout_id": "w", "workout_version": 1,
        "workout_json": "{}", "ftp_used": 140, "workout_ms": len(watts) * 1000, "sample_count": len(watts),
    }  # fmt: skip
    one = put({name: value for name, value in fields.items() if value is not None})
    season.phone.apply(one)
    ride = str(one["record_id"])
    rows = [f"{ride},{n},{n * 1000},{n * 1000},,{'' if w is None else w},,,riding" for n, w in enumerate(watts)]
    answer = season.phone.upload(ride, "\n".join([",".join(COLUMNS), *rows, ""]).encode())
    assert answer.status_code == 204, answer.text
    return ride


# GEAR-6
def test_a_discarded_shoe_leaves_nothing_but_its_id(season: Season) -> None:
    shoe = add(season, SHOE | {"start_m": 330 * M_PER_MILE})
    season.phone.apply(edit(shoe, None, name="Secret shoe") | {"type": "equipment"})
    season.go(MONDAY)
    assert checks(season)[0]["name"] == "Secret shoe"
    assert reply(season, shoe, "discarded").json()[0]["equipment"] == []
    now = season.phone.pull()[shoe]
    assert (now["deleted"], now["name"], now["lifespan_m"], now["start_m"]) == (True, "", None, 0)
    assert miles(season) == {}
    season.phone.apply(edit(shoe, None, name="Secret again") | {"type": "equipment"})
    assert season.phone.pull()[shoe]["name"] == ""
    with season.phone._client.app.state.server.engine.connect() as connection:  # type: ignore[attr-defined]
        for table in ("equipment", "record_revision", "weekly_review", "conflict"):
            rows = connection.exec_driver_sql(f"SELECT * FROM {table}").fetchall()
            assert not [row for row in rows if "Secret" in str(row) or "Test shoe" in str(row)], table


@pytest.mark.parametrize(
    "fields",
    [
        {"kind": "shoe", "name": "x", "start_m": 0},
        SHOE | {"name": ""},
        SHOE | {"start_m": -1},
        SHOE | {"brake_type": "disc"},
        {"kind": "chain", "name": "x", "start_m": 0},
        {"kind": "brakes", "name": "x", "start_m": 0},
        SHOE | {"kind": "pedals"},
    ],
)
def test_incomplete_equipment_is_refused(season: Season, fields: dict[str, Any]) -> None:
    (answer,) = season.phone.push(put(fields, type="equipment"))
    assert answer["status"] == "rejected"


# GEAR-6: a restored server gets it again
def test_a_discarded_shoe_can_be_sent_without_its_name(season: Season) -> None:
    blank = {"kind": "shoe", "name": "", "start_m": 0, "lifespan_m": None, "deleted": True}
    shoe = add(season, SHOE)
    again = put(blank, shoe, type="equipment")
    season.phone.apply(again)
    assert season.phone.pull()[shoe]["name"] == ""
    assert miles(season) == {}
    add(season, blank)
