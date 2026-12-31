"""The season after an A race (CAL-16 to CAL-18, P56), bricks for the short distances (P57) and swims in meters (P58).
All values are test."""

import json
import re
from collections import Counter
from dataclasses import replace
from datetime import date, timedelta
from typing import Any

import pytest
from conftest import SWIM, edit, put
from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session
from test_app_copy import AFTER, FULL_WEEKS, after_race
from test_planner import NORMAL, library
from test_plans import RACE, everything, open_phone, planning, stat
from test_shape import RACES, by_week, inputs_of, name, text

from opeka import plans
from opeka.config import Config
from opeka.database import open_engine
from opeka.library import Library
from opeka.planner import Inputs, Planned, plan
from opeka.shape import Goal, goal_of
from opeka.tables import PlanVersion

__all__ = ["library", "planning"]

WEEK = timedelta(weeks=1)
RACED = date(2027, 11, 7)
MONDAY = RACED + timedelta(days=1)
SHARES = {"sprint": [50], "olympic": [50, 75], "half": [25, 50, 75], "full": [20, 35, 50, 75]}
QUIET = {"sprint": (1, 2), "olympic": (2, 3), "half": (2, 5), "full": (3, 7)}


def weeks_of(library: Library, inputs: Inputs) -> list[list[Planned]]:
    """From the Monday after the race."""
    found = plan(library, inputs).workouts
    last = max(one.day for one in found)
    count = (last - MONDAY).days // 7 + 1
    return [[one for one in found if MONDAY + n * WEEK <= one.day < MONDAY + (n + 1) * WEEK] for n in range(count)]


def minutes(week: list[Planned]) -> int:
    return sum(one.minutes for one in week if one.sport not in ("strength", "race"))


# CAL-17
@pytest.mark.parametrize("distance", SHARES)
def test_the_recovery_is_as_approved(library: Library, distance: str) -> None:
    weeks = weeks_of(library, after_race(distance))
    full = sum(FULL_WEEKS[distance].minutes[sport] for sport in ("swim", "bike", "run"))
    for number, share in enumerate(SHARES[distance]):
        week = weeks[number]
        assert not [one for one in week if one.hard or one.test]
        # Days without training can reduce the week further.
        assert minutes(week) <= full * share / 100 * 1.02
        # An easy swim has a longest length, so only the ride and the run fill their share.
        others = sum(one.minutes for one in week if one.sport in ("bike", "run"))
        wanted = sum(FULL_WEEKS[distance].minutes[sport] for sport in ("bike", "run")) * share / 100
        assert others >= wanted * (0.4 if number == 0 else 0.95)
    rest, no_run = QUIET[distance]
    assert min(one.day for one in weeks[0]) > RACED + timedelta(days=rest)
    runs = [one.day for week in weeks for one in week if one.sport == "run"]
    assert min(runs) > RACED + timedelta(days=no_run)
    # No strength, then half the sets, then the usual ones.
    lifts = [[one for one in week if one.sport == "strength"] for week in weeks]
    assert not lifts[0]
    assert lifts[1] and all(one.half_sets for one in lifts[1])
    # The FTP test is in the first normal week.
    tests = [(number, one.sport) for number, week in enumerate(weeks) for one in week if one.test]
    assert tests[0] == (len(SHARES[distance]), "bike")


# CAL-17: until the next race is entered
@pytest.mark.parametrize("distance", SHARES)
def test_between_two_seasons_the_time_stays(library: Library, distance: str) -> None:
    weeks = weeks_of(library, after_race(distance))
    first = len(SHARES[distance])
    full = sum(FULL_WEEKS[distance].minutes[sport] for sport in ("swim", "bike", "run"))
    hard = 0
    for week in weeks[first:]:
        assert minutes(week) <= full * 0.75 * 1.04
        found = Counter(one.sport for one in week if one.hard)
        assert found in ({}, {"bike": 1}, {"bike": 1, "run": 1})
        hard += found == {"bike": 1, "run": 1}
    assert hard >= len(weeks[first:]) / 3
    easier = [n for n, week in enumerate(weeks) if n >= first and minutes(week) < full * 0.75 * 0.75]
    assert easier and all(3 <= b - a <= 5 for a, b in zip(easier, easier[1:], strict=False))


# CAL-18
def test_the_next_build_up_starts_at_three_quarters(library: Library) -> None:
    weeks = weeks_of(library, after_race("half", 30))
    full = sum(FULL_WEEKS["half"].minutes[sport] for sport in ("swim", "bike", "run"))
    normal = [minutes(week) for week in weeks[3:25]]
    assert 0.7 * full <= normal[0] <= 0.8 * full
    assert max(normal) >= 0.95 * full
    before = normal[0]
    for now in normal[1:]:
        # ADJ-1: 5% or 10 minutes a sport. A test is shorter than the ride it replaces.
        assert now <= before + 60
        before = max(before, now)


# CAL-17, P56: with less than 12 weeks, the taper has 2 weeks and not 4
def test_a_close_race_has_a_short_taper(library: Library) -> None:
    close = weeks_of(library, after_race("half", 12))
    assert any(one.workout == "bike-long" and one.minutes > 160 for one in close[9]) or minutes(close[9]) > 480
    assert minutes(close[10]) < 0.6 * minutes(close[9])
    far = weeks_of(library, after_race("half", 13))
    assert minutes(far[10]) < 0.85 * max(map(minutes, far[:10]))


# CAL-13, CAL-17: however close the next race is, the days after the last one stay free
@pytest.mark.parametrize("title", AFTER)
def test_the_quiet_days_always_stay(library: Library, title: str) -> None:
    inputs = AFTER[title]
    assert inputs.after is not None
    rest, no_run = (0, 0) if inputs.after.skipped else QUIET[inputs.after.distance]
    for one in plan(library, inputs).workouts:
        if one.sport != "race":
            assert one.day > RACED + timedelta(days=no_run if one.sport in ("run", "brick") else rest)


# CAL-17: "I didn't start"
def test_without_the_race_there_is_no_recovery(library: Library) -> None:
    week = weeks_of(library, after_race("half", skipped=True))[0]
    assert [one.sport for one in week if one.test] == ["bike"]
    assert minutes(week) > 380
    assert [one for one in week if one.sport == "strength" and not one.half_sets]


# --- With the server ---


def newest(config: Config) -> PlanVersion:
    with Session(open_engine(config.database, read_only=True)) as session:
        return session.scalars(select(PlanVersion).order_by(PlanVersion.seq.desc()).limit(1)).one()


def go(monkeypatch: pytest.MonkeyPatch, day: date) -> None:
    monkeypatch.setattr(plans, "home_today", lambda: day)


def planned(phone: Any, monday: date) -> list[dict[str, Any]]:
    end = (monday + WEEK).isoformat()
    return [one for one in phone.get("/plan").json()["workouts"] if monday.isoformat() <= one["local_date"] < end]


@pytest.fixture
def raced(planning: Config, monkeypatch: pytest.MonkeyPatch) -> Any:
    """The week after the race, with a last full week of 9 hours."""
    client, phone = open_phone(planning)
    entered = everything()
    phone.push(*entered)
    full = date(2027, 10, 4)
    for sport, times in (("swim", (55, 55)), ("bike", (50, 60, 180)), ("run", (35, 20, 105)), ("strength", (40, 40))):
        kind = {"bike": "outdoor_bike"}.get(sport, sport)
        for at, length in enumerate(times):
            day = (full + timedelta(days=at + 1)).isoformat()
            phone.apply(put(SWIM | {"sport": kind, "water": None, "local_date": day, "duration_s": length * 60}))
    phone.apply(stat("threshold_run_pace_s_per_mi", 500, "2027-09-21"))
    yield planning, phone, entered[0]
    client.__exit__(None, None, None)


# CAL-16 to CAL-18
def test_the_next_season_starts_after_the_race(raced: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    config, phone, race = raced
    go(monkeypatch, RACED)
    phone.apply(stat("max_hr", 180, RACED.isoformat()))
    assert goal_of(newest(config).inputs_json) == Goal()
    go(monkeypatch, MONDAY)
    phone.get("/plan")
    phone.apply(stat("max_hr", 181, MONDAY.isoformat()))
    first = newest(config)
    # CAL-28: the same distance continues, and begins with the recovery.
    assert goal_of(first.inputs_json).kind == "distance" and first.started == MONDAY.isoformat()
    week = planned(phone, MONDAY)
    assert week and sum(one["minutes"] for one in week) < 9 * 60 * 0.3
    limits = phone.get("/plan").json()["weeks"]
    assert limits[0]["monday"] == MONDAY.isoformat() and limits[0]["hard"] == 0

    # The user didn't start after all.
    phone.apply(edit(race["record_id"], race.get("revision_id"), not_started=True) | {"type": "race"})
    assert sum(one["minutes"] for one in planned(phone, MONDAY)) > 9 * 60 * 0.6
    phone.apply(edit(race["record_id"], None, not_started=None) | {"type": "race"})

    # The next race is entered during the recovery, and the recovery stays.
    go(monkeypatch, MONDAY + timedelta(days=9))
    phone.apply(put(RACE | {"local_date": "2028-06-04"}, type="race"))
    second = newest(config)
    assert goal_of(second.inputs_json).kind == "race" and second.started == MONDAY.isoformat()
    assert sum(one["minutes"] for one in planned(phone, MONDAY + WEEK)) < 9 * 60 * 0.6


# CAL-17: if it is entered later, the build-up starts on the next Monday from the current training
def test_a_race_entered_later_starts_a_season(raced: Any, monkeypatch: pytest.MonkeyPatch) -> None:
    config, phone, _ = raced
    later = MONDAY + 8 * WEEK
    for day in range(1, 64):
        for sport in ("swim", "run", "outdoor_bike"):
            at = (MONDAY + timedelta(days=day)).isoformat()
            phone.push(put(SWIM | {"sport": sport, "water": None, "local_date": at, "duration_s": 1800}))
    go(monkeypatch, MONDAY)
    phone.apply(stat("max_hr", 181, MONDAY.isoformat()))
    go(monkeypatch, later + timedelta(days=1))
    phone.apply(stat("max_hr", 182, later.isoformat()))
    assert goal_of(newest(config).inputs_json).kind == "distance"
    phone.apply(put(RACE | {"local_date": "2028-06-04"}, type="race"))
    found = newest(config)
    assert found.started == (later + WEEK).isoformat()
    assert goal_of(found.inputs_json) == Goal(carried=True)


# The plan up to the race stays as it is.
def test_nothing_changes_before_the_race(library: Library) -> None:
    older = library.rules.rules.model_copy(update=dict.fromkeys(("after_race", "short_bricks", "metric")))
    before = library.model_copy(update={"rules": library.rules.model_copy(update={"rules": older})})
    assert plan(library, NORMAL) == plan(before, NORMAL)
    for goal in RACES:
        if goal.distance in ("half", "full"):
            assert plan(library, inputs_of(goal)) == plan(before, inputs_of(goal))


# --- Bricks for Sprint and Olympic ---


# CAL-9, P57
@pytest.mark.parametrize("goal", [one for one in RACES if one.distance in ("sprint", "olympic")], ids=name)
def test_short_distances_have_easy_bricks(goal: Goal, library: Library) -> None:
    without = library.rules.rules.model_copy(update={"short_bricks": None})
    before = library.model_copy(update={"rules": library.rules.model_copy(update={"rules": without})})
    now, then = by_week(plan(library, inputs_of(goal))), by_week(plan(before, inputs_of(goal)))
    most = {"sprint": 15, "olympic": 20}[goal.distance]
    bricks = {number: one for number, found in now.items() for one in found if one.sport == "brick"}
    assert set(bricks) <= {19, 22, 26, 30, 33, 35} and len(bricks) >= 4
    for number, brick in bricks.items():
        (run,) = [step for step in brick.steps if step["sport"] == "run"]
        assert 10 <= run["minutes"] <= most and run["zone"] == "endurance" and run["rpe"] == 3.5
        left = [one.minutes for one in now[number] if one.sport == "run"]
        assert min(left) >= 15
        # The week has as much running as before.
        usual = sum(one.minutes for one in then[number] if one.sport == "run")
        assert abs(sum(left) + run["minutes"] - usual) <= 1
        assert [one for one in now[number] if one.hard] == [one for one in then[number] if one.hard]
    for number in now.keys() - bricks.keys():
        assert now[number] == then[number]


# --- Meters ---


# UI-15, TIME-7, P58
def test_swims_in_meters_take_as_long(library: Library) -> None:
    usual = {one.day: one for one in plan(library, NORMAL).workouts if one.sport == "swim"}
    metric = {one.day: one for one in plan(library, replace(NORMAL, metric_pool=True)).workouts if one.sport == "swim"}
    assert usual.keys() == metric.keys()

    def swum(one: Planned) -> int:
        total = 0
        for step in one.steps:
            if step["type"] == "drill":
                total += step["count"] * 4 * 50
            else:
                for part in step["steps"] if step["type"] == "repeat" else [step]:
                    assert "yards" not in part
                    total += step.get("count", 1) * part.get("meters", 0)
        return total

    for day, one in metric.items():
        assert one.workout == usual[day].workout
        assert abs(one.minutes - usual[day].minutes) <= 4, day
        assert swum(one) % 25 == 0
    assert max(map(swum, metric.values())) <= 2750


# UI-15: the server's texts use the chosen units
def test_the_units_reach_the_plan(planning: Config) -> None:
    client: TestClient
    client, phone = open_phone(planning)
    try:
        phone.push(*everything())
        assert " yd" in str(phone.get("/plan").json()["workouts"])
        phone.apply(text("pool", "25m"))
        answer = phone.get("/plan").json()
        texts = json.dumps({name: answer[name] for name in ("workouts", "templates", "drills", "drill_rules")})
        assert re.findall(r"[^\"]* yd[^\"]*", texts) == []
        test = next(one for one in answer["templates"] if one["id"] == "swim-test")
        assert test["name"] == "400 and 200 m test"
        assert (test["test_values"]["first_meters"], test["test_values"]["second_meters"]) == (400, 200)
        assert any("400 m as fast as" in line for line in test["lines"])
    finally:
        client.__exit__(None, None, None)
