"""The weekly review."""

import json
from collections.abc import Iterator
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest
from conftest import EXERCISE, INJURY, RIDE, SWIM, Phone, edit, log_in, put
from fastapi.testclient import TestClient
from sqlalchemy.orm import Session
from test_plans import REAL, everything

from opeka import fitness, plans
from opeka.app import create_app
from opeka.config import Config
from opeka.database import open_engine
from opeka.library import read_library
from opeka.logged import Judge
from opeka.server import open_server
from opeka.tables import CompletedWorkout

START = date(2027, 2, 8)
"""The Monday of week 1."""
WEEK = timedelta(weeks=1)


class Season:
    def __init__(self, phone: Phone, monkeypatch: pytest.MonkeyPatch) -> None:
        self.phone = phone
        self._patch = monkeypatch
        self.today = START

    def go(self, day: date) -> None:
        self.today = day
        self._patch.setattr(plans, "home_today", lambda: day)

    def planned(self, monday: date, sport: str | None = None) -> list[dict[str, Any]]:
        end = (monday + WEEK).isoformat()
        return [
            one
            for one in self.phone.get("/plan").json()["workouts"]
            if monday.isoformat() <= one["local_date"] < end and (sport is None or one["sport"].endswith(sport))
        ]

    def minutes(self, monday: date, sport: str) -> int:
        return sum(one["minutes"] for one in self.planned(monday, sport))

    def do(self, monday: date, off: dict[str, float] | None = None, **more: Any) -> None:
        """Everything planned that week but strength, with the RPE this far from expected."""
        for one in self.planned(monday):
            if one["sport"] == "strength":
                continue
            values = {"plan_id": one["id"], "plan_json": json.dumps(one), "rpe": None, "sport": one["sport"]}
            values |= {"local_date": one["local_date"], "duration_s": one["minutes"] * 60}
            difference = (off or {}).get(one["sport"].removeprefix("indoor_").removeprefix("outdoor_"), 0)
            if "rpe" in one:
                values["rpe"] = max(1, min(10, round(one["rpe"] + difference)))
            self.phone.apply(put(SWIM | values | more))

    def train(self, end: date) -> None:
        """Every week up to this Monday as planned, because a week without training is a break (P42)."""
        while self.today < end:
            self.do(self.today)
            self.go(self.today + WEEK)

    def reviews(self) -> list[dict[str, Any]]:
        found: list[dict[str, Any]] = self.phone.get("/reviews").json()
        return found

    def items(self) -> dict[str, dict[str, Any]]:
        return {one["title"]: one for one in self.reviews()[0]["items"]}

    def answer(self, title: str, answer: str, **more: Any) -> Any:
        newest = self.reviews()[0]
        item = next(one for one in newest["items"] if one["title"] == title)
        body = {"answers": [{"item_id": item["id"], "answer": answer, **more}]}
        return self.phone.post(f"/reviews/{newest['id']}/answers", body)

    def lift(self, exercise: dict[str, Any], day: date, reps: int) -> None:
        now = self.phone.pull()[exercise["record_id"]]
        one = {
            "exercise_id": exercise["record_id"], "name": now["name"], "kind": "weight", "per_side": False,
            "target_sets": 2, "target_reps": 8, "target_weight": now["weight"], "weight_unit": "lb",
            "sets": [{"reps": reps, "weight": now["weight"], "done": True}] * 2,
        }  # fmt: skip
        done = {"sport": "strength", "local_date": day.isoformat(), "sets_json": json.dumps([one])}
        self.phone.apply(put(SWIM | done))

    def weight(self, exercise: dict[str, Any]) -> float:
        found: float = self.phone.pull()[exercise["record_id"]]["weight"]
        return found


@pytest.fixture
def season(ready: Config, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture) -> Iterator[Season]:
    monkeypatch.setattr(plans, "home_today", lambda: date(2027, 2, 3))
    config = replace(ready, library_dir=Path(REAL))
    with TestClient(create_app(lambda: open_server(config))) as client:
        phone = log_in(client, "phone")
        phone.push(*everything())
        found = Season(phone, monkeypatch)
        found.go(START)
        yield found
    # Sync continues when a review fails, so only the log would show it.
    assert [one.getMessage() for one in caplog.records if "could not be updated" in one.getMessage()] == []


# REV-1, REV-2
def test_a_week_as_expected_asks_nothing(season: Season) -> None:
    season.do(START)
    season.go(START + WEEK)
    newest = season.reviews()[0]
    assert (newest["monday"], newest["open"], newest["items"]) == ("2027-02-15", True, [])
    assert newest["training_s"] == 60 * sum(
        one["minutes"] for one in season.planned(START) if one["sport"] != "strength"
    )
    assert len(season.reviews()) == 2


# STR-3, STR-14
def test_strength_goes_up_by_itself(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.lift(lift, START, 8)
    season.do(START)
    assert season.weight(lift) == 100.5
    season.go(START + WEEK)
    assert season.items() == {}
    assert season.weight(lift) == 105.5
    season.reviews()
    assert season.weight(lift) == 105.5

    # A worse workout that arrives late undoes the increase, but not a weight that the user entered.
    season.lift(lift, START + timedelta(days=4), 6)
    assert season.weight(lift) == 100.5


# STR-14
def test_a_weight_i_changed_myself_stays(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.lift(lift, START, 8)
    season.go(START + WEEK)
    assert season.weight(lift) == 100.5  # nothing has asked for the review yet
    season.reviews()
    assert season.weight(lift) == 105.5
    base = season.phone.pull()[lift["record_id"]]["revision_id"]
    mine = lift | {"action": "edit", "base_revision": base, "fields": {"weight": 120.0}}
    mine["mutation_id"] = put({})["mutation_id"]
    season.phone.apply(mine)
    season.lift(lift, START + timedelta(days=4), 2)
    season.reviews()
    assert season.weight(lift) == 120


def failed_twice(season: Season) -> dict[str, Any]:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.lift(lift, START, 2)
    season.go(START + WEEK)
    assert season.items() == {}
    season.lift(lift, START + WEEK, 2)
    season.go(START + 2 * WEEK)
    return lift


# STR-4, ADJ-6
def test_a_strength_decrease_waits_for_my_answer(season: Season) -> None:
    lift = failed_twice(season)
    title = "Strength, Bench press"
    item = season.items()[title]
    assert (item["change"], item["before"], item["after"], item["status"]) == ("less", "100.5 lb", "95.5 lb", "waiting")
    assert item["edit"] == {"value": 95.5, "most": 100.5, "step": 5, "unit": "lb"}
    assert season.weight(lift) == 100.5

    assert season.answer(title, "approve").json()[0]["items"][0]["status"] == "approved"
    assert season.weight(lift) == 95.5
    assert season.answer(title, "none").status_code == 200
    assert season.weight(lift) == 100.5
    assert season.answer(title, "approve", value=98).status_code == 200
    assert (season.weight(lift), season.items()[title]["after"]) == (98, "98 lb")
    assert season.answer(title, "approve", value=200).status_code == 422
    assert season.weight(lift) == 98
    assert season.answer(title, "reject").status_code == 200
    assert (season.weight(lift), season.items()[title]["status"]) == (100.5, "rejected")
    season.go(season.today + timedelta(days=1))
    assert (season.weight(lift), season.items()[title]["status"]) == (100.5, "rejected")


# ADJ-7
def test_an_unanswered_decrease_applies_and_can_be_undone(season: Season) -> None:
    lift = failed_twice(season)
    title = "Strength, Bench press"
    assert title in season.items()
    season.go(season.today + timedelta(days=1))
    assert season.items()[title]["status"] == "automatic"
    assert season.weight(lift) == 95.5
    assert season.answer(title, "approve").status_code == 409
    assert season.answer(title, "reject").status_code == 200
    assert (season.weight(lift), season.items()[title]["status"]) == (100.5, "undone")


# RPE-4, ADJ-7
def test_a_harder_week_repeats_its_level(season: Season) -> None:
    season.do(START, {"run": 3})
    season.go(START + WEEK)
    planned = season.minutes(season.today, "run")
    others = season.minutes(season.today, "bike")
    item = season.items()["Run, weekly time"]
    assert (item["change"], item["status"]) == ("same", "waiting")
    assert season.minutes(season.today, "run") == planned  # nothing changes before the user answers

    season.answer("Run, weekly time", "approve")
    assert season.minutes(season.today, "run") == season.minutes(START, "run") < planned
    assert season.minutes(season.today, "bike") == others
    season.answer("Run, weekly time", "reject")
    assert season.minutes(season.today, "run") == planned

    season.answer("Run, weekly time", "none")
    season.go(season.today + timedelta(days=1))
    assert season.items()["Run, weekly time"]["status"] == "automatic"
    assert season.minutes(START + WEEK, "run") < planned


# P33, ADJ-7
def test_an_easier_week_offers_a_larger_step(season: Season) -> None:
    season.do(START, {"swim": -2, "bike": -2, "run": -2})
    season.go(START + WEEK)
    # Week 2 already takes the largest step that ADJ-1 and ADJ-2 allow.
    assert season.items() == {}

    season.go(START + WEEK)
    last = START + 5 * WEEK
    season.train(last)
    season.do(last, {"swim": -2, "bike": -2, "run": -2})
    season.go(last + WEEK)
    before = {sport: season.minutes(season.today, sport) for sport in ("swim", "bike", "run")}
    items = season.items()
    assert items
    assert {one["change"] for one in items.values()} == {"more"}
    for title in items:
        sport = title.partition(",")[0].lower()
        assert season.answer(title, "approve").status_code == 200
        assert season.minutes(season.today, sport) > before[sport]
        # ADJ-1. A new session is exempt (CAL-15).
        if len(season.planned(last, sport)) == len(season.planned(season.today, sport)):
            assert season.minutes(season.today, sport) <= season.minutes(last, sport) + 10
        season.answer(title, "none")
    season.go(season.today + timedelta(days=1))
    assert {one["status"] for one in season.items().values()} == {"not_applied"}
    assert {sport: season.minutes(last + WEEK, sport) for sport in before} == before


# ADJ-1: two in a row
def test_two_workouts_cut_short_take_time_off(season: Season) -> None:
    season.do(START, status="partial", end_reason="too_hard")
    season.go(START + WEEK)
    assert season.items() == {}  # one of each sport
    season.do(season.today, status="partial", end_reason="too_hard")
    season.go(START + 2 * WEEK)
    ride = season.items()["Bike, weekly time"]
    assert (ride["change"], "in a row" in ride["reason"]) == ("less", True)
    season.answer("Bike, weekly time", "approve")
    assert season.minutes(season.today, "bike") < season.minutes(START + WEEK, "bike")


# P34, P7
def test_many_warning_signs_hold_everything_and_then_offer_a_recovery_week(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    for week in range(2):
        monday = START + week * WEEK
        # Three signs: too hard, failed lifts and poor sleep.
        season.do(monday, {"swim": 3, "bike": 3, "run": 3})
        season.lift(lift, monday, 1)
        for day in range(-14 if week == 0 else 0, 7):
            score = {"local_date": (monday + timedelta(days=day)).isoformat(), "deleted": False}
            season.phone.apply(put(score | {"score": 80 if day < 0 else 50 - 30 * week}, type="sleep_score"))
        season.go(monday + WEEK)
        titles = {title: one["change"] for title, one in season.items().items() if not title.startswith("Strength")}
        assert titles == ({"Swim, bike and run, weekly time": "same"} if week == 0 else {"Recovery week": "recovery"})
    before = season.minutes(season.today, "bike")
    waiting = [title for title in season.items() if title.startswith("Strength")]
    assert waiting
    assert season.answer("Recovery week", "approve").status_code == 200
    # STR-8: the weights stay in a recovery week.
    assert {title: one["status"] for title, one in season.items().items()} == {"Recovery week": "approved"}
    assert season.minutes(season.today, "bike") < before
    assert season.answer("Recovery week", "none").status_code == 200
    assert season.minutes(season.today, "bike") == before
    assert set(season.items()) == {"Recovery week", *waiting}
    season.go(season.today + timedelta(days=1))
    assert {title: one["status"] for title, one in season.items().items()} == {"Recovery week": "automatic"}
    assert season.weight(lift) == 100.5
    season.go(season.today - timedelta(days=1))
    assert all(not one.get("hard") for one in season.planned(season.today))


# ADJ-7: the plan stays as it is within a week
def test_what_arrives_after_monday_only_raises_weights(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    planned = season.minutes(START + WEEK, "run")
    season.go(START + WEEK)
    season.reviews()
    season.go(season.today + timedelta(days=1))
    season.reviews()
    season.do(START, {"run": 3})
    season.lift(lift, START, 8)
    assert season.items() == {}
    assert season.minutes(START + WEEK, "run") == planned
    assert season.weight(lift) == 105.5


# STR-8, ADJ-8
def test_a_recovery_week_changes_nothing_and_the_week_before_counts_after_it(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.train(START + 2 * WEEK)
    season.do(season.today, {"run": 3})
    season.lift(lift, season.today, 8)
    season.go(START + 3 * WEEK)
    assert season.items() == {}
    assert season.weight(lift) == 100.5
    assert "easier week" in " ".join(season.reviews()[0]["text"])
    season.do(season.today)
    season.go(START + 4 * WEEK)
    assert season.items()["Run, weekly time"]["change"] == "same"
    assert season.weight(lift) == 105.5


# ADJ-7
def test_the_first_review_waits_for_a_monday(season: Season) -> None:
    season.go(START + timedelta(days=9))
    assert season.reviews() == []
    season.go(START + 2 * WEEK)
    assert [one["monday"] for one in season.reviews()] == ["2027-02-22"]


def scores(season: Season, record: str, first: date, values: dict[int, int]) -> None:
    for day, score in values.items():
        fields = {"local_date": (first + timedelta(days=day)).isoformat(), "score": score, "deleted": False}
        season.phone.apply(put(fields, type=record))


# P34: Training Readiness counts first, sleep only without enough of it
def test_recovery_needs_enough_readings(season: Season) -> None:
    season.do(START)
    usual = dict.fromkeys(range(-14, 0), 80)
    scores(season, "sleep_score", START, usual | dict.fromkeys(range(3), 20))
    season.go(START + WEEK)
    assert "sleep" not in " ".join(season.reviews()[0]["text"])
    scores(season, "sleep_score", START, {3: 20})
    assert "Your sleep score was much lower than usual." in season.reviews()[0]["text"]
    scores(season, "training_readiness", START, dict.fromkeys(range(-14, 7), 60))
    text = " ".join(season.reviews()[0]["text"])
    assert "sleep" not in text
    assert "Your Training Readiness was in its usual range." in text


# P34: not during travel
def test_missed_training_is_a_warning_but_travel_is_not(season: Season) -> None:
    season.go(START + WEEK)
    assert "less than 80%" in " ".join(season.reviews()[0]["text"])
    days = {"start_date": START.isoformat(), "end_date": (START + timedelta(days=6)).isoformat()}
    trip = INJURY | {"kind": "travel", "location": None, "side": None, "severity": None} | days
    season.phone.apply(put(trip, type="injury_illness"))
    assert "less than" not in " ".join(season.reviews()[0]["text"])


# P35, PAIN-4
@pytest.mark.parametrize(("severity", "offered"), [(2, True), (3, False)])
def test_no_larger_step_for_running_with_an_injury(season: Season, severity: int, offered: bool) -> None:
    last = START + 5 * WEEK
    season.train(last)
    season.do(last, {"run": -2})
    injury = INJURY | {"severity": severity, "start_date": last.isoformat()}
    season.phone.apply(put(injury, type="injury_illness"))
    season.go(last + WEEK)
    assert ("Run, weekly time" in season.items()) == offered


# LOG-3, SYS-4: the change has a device, and nobody can log in with it
def test_the_server_is_not_one_of_my_devices(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.lift(lift, START, 8)
    season.go(START + WEEK)
    season.reviews()
    assert season.weight(lift) == 105.5
    names = [one["name"] for one in season.phone.get("/devices").json()]
    assert "Weekly review" not in names


def threshold(season: Season, day: date, rpe: int | None = 4, pct: float = 95, ftp: int = 100, **more: Any) -> None:
    """20 minutes at threshold on the trainer. 7 to 8 is expected."""
    steps = [{"type": "steady", "role": "work", "seconds": 1200, "pct": pct}]
    content = json.dumps({"name": "Test ride", "steps": steps})
    ride = {"local_date": day.isoformat(), "status": "completed", "rpe": rpe, "workout_json": content}
    season.phone.apply(put(RIDE | ride | {"ftp_used": ftp, "workout_ms": 1_200_000} | more))


def ftps(season: Season) -> list[float]:
    found = [one for one in season.phone.pull().values() if one.get("name") == "ftp" and not one["deleted"]]
    return [one["value"] for one in sorted(found, key=lambda one: str(one["local_date"]))]


WEEK_6 = START + 5 * WEEK


# FTP-1, FTP-3, ADJ-7
def test_three_easy_threshold_rides_offer_a_higher_ftp(season: Season) -> None:
    for number in range(3):
        threshold(season, WEEK_6 - number * WEEK + timedelta(days=2))
    season.go(WEEK_6 + WEEK)
    items = season.items()
    item = items["FTP"]
    assert (item["change"], item["before"], item["after"]) == ("more", "100 W", "103 W")
    assert (item["label"], item["status"], item["edit"]) == ("▲ FTP increase", "waiting", None)
    assert "Bike, threshold" not in items
    assert ftps(season) == [100]

    assert season.answer("FTP", "approve", value=150).status_code == 422
    assert season.answer("FTP", "approve").status_code == 200
    assert (ftps(season), season.items()["FTP"]["status"]) == ([100, 103], "approved")
    assert season.answer("FTP", "none").status_code == 200
    assert (ftps(season), season.items()["FTP"]["status"]) == ([100], "waiting")
    season.go(season.today + timedelta(days=1))
    assert (ftps(season), season.items()["FTP"]["status"]) == ([100], "not_applied")


# FTP-1: the count starts again
def test_an_approved_ftp_stays_and_counts_from_there(season: Season) -> None:
    for number in range(3):
        threshold(season, WEEK_6 - number * WEEK + timedelta(days=2))
    season.go(WEEK_6 + WEEK)
    season.answer("FTP", "approve")
    threshold(season, season.today + timedelta(days=2), ftp=103)
    season.go(season.today + timedelta(days=1))
    assert (ftps(season), season.items()["FTP"]["status"]) == ([100, 103], "approved")
    season.go(WEEK_6 + 2 * WEEK)
    assert "FTP" not in season.items()
    assert ftps(season) == [100, 103]


@pytest.mark.parametrize(
    "last",
    [
        {"rpe": 7},
        {"rpe": None},
        {"status": "partial", "end_reason": "time"},
        # BIKE-3
        {"source": "manual", "sport": "outdoor_bike"},
    ],
)
def test_anything_else_offers_no_higher_ftp(season: Season, last: dict[str, Any]) -> None:
    for number in (1, 2):
        threshold(season, WEEK_6 - number * WEEK + timedelta(days=2))
    if last.get("source") == "manual":
        ride = {"local_date": (WEEK_6 + timedelta(days=2)).isoformat(), "duration_s": 1200, "rpe": 4}
        season.phone.apply(put(SWIM | ride | last))
    else:
        threshold(season, WEEK_6 + timedelta(days=2), **last)
    season.go(WEEK_6 + WEEK)
    assert "FTP" not in season.items()


# FTP-2, FTP-3: a lower FTP is never applied without an answer, but the shorter time is
def test_two_failed_rides_offer_a_lower_ftp_and_less_time(season: Season) -> None:
    for number in range(2):
        threshold(season, WEEK_6 + timedelta(days=2 * number), 9, status="partial", end_reason="too_hard")
    season.go(WEEK_6 + WEEK)
    item = season.items()["FTP"]
    assert (item["change"], item["after"], item["label"]) == ("less", "97 W", "▼ FTP decrease")
    season.go(season.today + timedelta(days=1))
    assert (ftps(season), season.items()["FTP"]["status"]) == ([100], "not_applied")
    for title, one in season.items().items():
        assert title == "FTP" or one["status"] == "automatic"


# A value that the user enters always wins
def test_an_ftp_i_enter_later_stays(season: Season) -> None:
    for number in range(3):
        threshold(season, WEEK_6 - number * WEEK + timedelta(days=2))
    season.go(WEEK_6 + WEEK)
    season.answer("FTP", "approve")
    mine = {"name": "ftp", "local_date": season.today.isoformat(), "value": 120.0, "weight_unit": None, "text": None}
    season.phone.apply(put(mine | {"deleted": False}, type="user_stat"))
    season.reviews()
    assert max(ftps(season)) == 120
    season.go(season.today + timedelta(days=1))
    assert max(ftps(season)) == 120


# TEST-6, CAL-24
def test_a_first_easy_run_pace_is_offered(season: Season) -> None:
    paces = {key: one for key, one in season.phone.pull().items() if one.get("name") == "easy_run_pace_s_per_mi"}
    for key, one in paces.items():
        season.phone.apply(edit(key, one["revision_id"], deleted=True) | {"type": "user_stat"})
    for days in (1, 3):
        easy_run(season, START + timedelta(days=days), 665)
    season.go(START + WEEK)
    item = season.items()["Easy run pace"]
    assert (item["before"], item["after"]) == ("not entered", "11:05 per mile")
    assert season.answer("Easy run pace", "approve").status_code == 200
    season.go(season.today + timedelta(days=1))
    assert season.items()["Easy run pace"]["status"] == "approved"


# RIDE-12: its steps are no percentages of an FTP
def test_a_ride_by_feel_counts_as_the_ride_it_was_planned_as(season: Season, ready: Config) -> None:
    steps = {"steps": [{"type": "steady", "role": "steady", "seconds": 1800, "pct": 50}], "reference_watts": 100}
    plan = json.dumps({"template_json": json.dumps({"rpe": 3.5})})
    ride = {"local_date": START.isoformat(), "workout_json": json.dumps(steps), "plan_json": plan, "rpe": 4}
    sent = put(RIDE | ride)
    season.phone.apply(sent)
    with Session(open_engine(ready.database, read_only=True)) as session:
        row = session.get_one(CompletedWorkout, sent["record_id"])
        rated = Judge(session, read_library(REAL), {}).judge(row)
        assert rated is not None and (rated.expected, rated.zone) == (3.5, "easy")
        assert fitness.without_ftp(row) and not fitness.lowered(session, row)


def easy_run(season: Season, day: date, pace: float, hr: int | None = None) -> None:
    template = json.dumps({"rpe": 2.5})
    values = {"local_date": day.isoformat(), "duration_s": round(3 * pace), "distance_m": 3 * 1609.344, "rpe": None}
    run = {"sport": "run", "water": None, "avg_hr": hr, "plan_json": json.dumps({"template_json": template})}
    season.phone.apply(put(SWIM | values | run))


# TEST-6
def test_the_easy_run_pace_is_offered(season: Season) -> None:
    easy_run(season, START + timedelta(days=1), 660)
    season.go(START + WEEK)
    assert "Easy run pace" not in season.items()
    easy_run(season, START + timedelta(days=3), 670)
    item = season.items()["Easy run pace"]
    assert (item["change"], item["before"], item["after"]) == ("value", "11:40 per mile", "11:05 per mile")
    assert item["label"] == "● New value"
    assert season.answer("Easy run pace", "approve").status_code == 200
    assert season.items()["Easy run pace"]["status"] == "approved"
    season.answer("Easy run pace", "none")
    season.go(season.today + timedelta(days=1))
    assert season.items()["Easy run pace"]["status"] == "not_applied"


# P34, P38
@pytest.mark.parametrize(("hr", "text"), [(147, "in easy runs was much higher"), (142, "heart rate was in its usual")])
def test_a_higher_heart_rate_at_the_same_pace_is_a_warning(season: Season, hr: int, text: str) -> None:
    for day in (3, 5, 7):
        easy_run(season, START - timedelta(days=day), 700, 140)
    for day in (1, 3):
        easy_run(season, START + timedelta(days=day), 700, hr)
    season.go(START + WEEK)
    assert text in " ".join(season.reviews()[0]["text"])


def change(season: Season, kind: str, record: str, **fields: Any) -> None:
    base = season.phone.pull()[record]["revision_id"]
    season.phone.apply({**put(fields, record, base, type=kind), "action": "edit"})


def mark(season: Season, day: date, **more: Any) -> str:
    values = {"location": "knee", "side": "left", "start_date": day.isoformat()}
    entry = put(INJURY | values | more, type="injury_illness")
    season.phone.apply(entry)
    return str(entry["record_id"])


def check(season: Season, injury: str, day: date, severity: int) -> None:
    values = {"injury_id": injury, "local_date": day.isoformat(), "severity": severity, "walking": False}
    season.phone.apply(put(values | {"deleted": False}, type="injury_check"))


def first_hard_run(season: Season) -> date:
    """Its Monday, after some training on every day before, so that there was no break."""
    monday = next(START + n * WEEK for n in range(9, 30) if hard_runs(season, START + n * WEEK))
    days = [(START + timedelta(days=n)).isoformat() for n in range((monday - START).days)]
    for sport in ("swim", "outdoor_bike", "run"):
        season.phone.push(*(put(SWIM | {"sport": sport, "water": None, "local_date": day}) for day in days))
    season.go(monday)
    return monday


def hard_runs(season: Season, monday: date) -> list[dict[str, Any]]:
    return [one for one in season.planned(monday, "run") if one.get("hard")]


# PAIN-1, PAIN-4, SYS-4: from the log to the plan
def test_an_injury_makes_runs_easy_until_i_am_cleared(season: Season) -> None:
    first = first_hard_run(season)
    injury = mark(season, first, severity=5)
    assert hard_runs(season, first) == []
    note = next(one["note"] for one in season.planned(first, "run") if one.get("note"))
    assert note.startswith("Easy instead of ")
    assert note.endswith("because of your left knee.")
    season.go(first + timedelta(days=2))
    check(season, injury, season.today, 2)
    season.go(first + timedelta(days=9))
    check(season, injury, season.today, 1)
    # Healed, but not cleared by the user yet: runs stay easy, week after week.
    for week in range(3):
        season.do(first + week * WEEK)
    later = first + 3 * WEEK
    assert hard_runs(season, later) != []
    season.go(later)
    season.reviews()
    assert hard_runs(season, later) == []
    held = season.phone.get("/plan").json()
    assert held["injury"]["healed_days"] == 7
    assert held["started"] == START.isoformat()
    assert "breaks" not in held
    change(season, "injury_illness", injury, cleared_on=season.today.isoformat())
    assert hard_runs(season, later) != []


# PAIN-1: before anything was logged
def test_stopping_for_an_illness_counts_at_once(season: Season) -> None:
    first = first_hard_run(season)
    run = {"sport": "run", "water": None, "local_date": first.isoformat(), "status": "partial", "end_reason": "illness"}
    season.phone.apply(put(SWIM | run))
    assert hard_runs(season, first) == []
    ill = {"kind": "illness", "location": None, "side": None, "severity": None, "end_date": first.isoformat()}
    season.phone.apply(put(INJURY | ill | {"start_date": first.isoformat()}, type="injury_illness"))
    assert hard_runs(season, first) != []


# STR-9
def test_a_strength_break_makes_weights_lighter_once(season: Season) -> None:
    lift = put(EXERCISE | {"weight": 100.0, "step": 5.0}, type="exercise")
    season.phone.apply(lift)
    days = [
        date.fromisoformat(one["local_date"])
        for one in season.phone.get("/plan").json()["workouts"]
        if one["sport"] == "strength"
    ]
    season.lift(lift, days[0], 6)
    missed = days[1]
    season.go(missed + timedelta(days=13))
    season.reviews()
    assert season.weight(lift) == 100
    for _ in range(2):
        season.go(season.today + timedelta(days=1))
        season.reviews()
        assert season.weight(lift) == 90
    info = next(one for one in season.phone.get("/plan").json()["breaks"] if one["sport"] == "strength")
    assert info["lighter_percent"] == 10
    season.go(missed + timedelta(days=29))
    season.reviews()
    assert season.weight(lift) == 80
    # The user had trained after all, and logged it late.
    season.lift(lift, missed, 6)
    season.lift(lift, missed + timedelta(days=12), 6)
    season.lift(lift, missed + timedelta(days=24), 6)
    season.reviews()
    assert season.weight(lift) == 100


# P42: the card on Home
def test_the_plan_says_how_a_break_goes_on(season: Season) -> None:
    season.train(START + 4 * WEEK)
    runs = [one["local_date"] for n in (4, 5, 6) for one in season.planned(START + n * WEEK, "run")]
    missed = date.fromisoformat(runs[0])
    season.go(missed + timedelta(days=14))
    season.reviews()
    info = {one["sport"]: one for one in season.phone.get("/plan").json()["breaks"]}["run"]
    assert (info["days"], info["slower_percent"], info["back"]) == (14, 3, season.today.isoformat())
    assert [(one["percent"], one["easy"]) for one in info["stages"]] == [(50, True), (75, False)]
    assert info["stages"][0]["first"] == season.today.isoformat()


# P42, ADJ-7: under 60% in 2 normal weeks
def test_far_too_little_training_restarts_from_it(season: Season) -> None:
    season.train(START + 5 * WEEK)
    for _ in range(4):
        # Every workout, but far shorter, so that nothing is a break.
        season.do(season.today, duration_s=600)
        season.go(season.today + WEEK)
        if "Training time" in season.items():
            break
    item = season.items()["Training time"]
    assert (item["change"], item["label"], item["status"]) == ("restart", "▼ Restart from what you did", "waiting")
    before = sum(season.minutes(season.today, sport) for sport in ("swim", "bike", "run"))
    season.go(season.today + timedelta(days=1))
    assert season.items()["Training time"]["status"] == "automatic"
    after = sum(season.minutes(season.today - timedelta(days=1), sport) for sport in ("swim", "bike", "run"))
    assert after < before


# TIME-3, TIME-5, P35
def test_time_moves_only_with_my_answer(season: Season) -> None:
    course = {"swim_m": 1900.0, "bike_m": 90000.0, "run_m": 21100.0, "climb_m": 500.0}
    race = next(key for key, one in season.phone.pull().items() if one.get("priority") == "a")
    change(season, "race", race, **course)
    weight = {"local_date": START.isoformat(), "weight": 150.0, "weight_unit": "lb", "deleted": False}
    season.phone.apply(put(weight, type="body_weight"))
    season.go(START)
    found = None
    for _ in range(10):
        season.do(season.today)
        season.go(season.today + WEEK)
        found = season.items().get("Time split")
        if found is not None:
            break
    assert found is not None
    assert (found["change"], found["label"], found["status"]) == ("value", "● Time moves between sports", "waiting")
    later = season.today + 4 * WEEK
    before = {sport: season.minutes(later, sport) for sport in ("swim", "bike", "run")}
    assert season.answer("Time split", "approve").status_code == 200
    after = {sport: season.minutes(later, sport) for sport in ("swim", "bike", "run")}
    assert after != before
    season.answer("Time split", "none")
    season.go(season.today + timedelta(days=1))
    assert season.items()["Time split"]["status"] == "not_applied"
    assert {sport: season.minutes(later, sport) for sport in before} == before


# "Normal gaps between planned sessions, recovery weeks and taper are not breaks"
def test_normal_training_is_never_a_break(season: Season) -> None:
    season.train(START + 5 * WEEK)
    season.reviews()
    before = season.phone.get("/plan").json()
    assert "breaks" not in before
    # Nothing changes in the middle of a week.
    season.do(season.today)
    season.go(season.today + timedelta(days=3))
    season.reviews()
    after = season.phone.get("/plan").json()
    assert "breaks" not in after
    assert after["workouts"] == before["workouts"]


# CAL-28: what comes after the race is there from the start
def test_the_plan_goes_on_after_the_race(season: Season) -> None:
    season.reviews()
    plan = season.phone.get("/plan").json()
    days = [one["local_date"] for one in plan["workouts"]]
    assert max(days) >= (season.today + 52 * WEEK).isoformat()
    # 27-11-07 is the race. No training right after it, then easy weeks.
    limits = {one["monday"]: one for one in plan["weeks"]}
    assert limits["2027-11-01"]["share"] == limits["2027-11-08"]["share"] == 0
    assert limits["2027-10-18"]["share"]
    assert len(limits) == len(plan["weeks"]), "no week twice"
    assert "2027-11-08" not in days
