"""The saved plan follows what I enter. All values are invented."""

import shutil
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest
from conftest import RIDE, SWIM, Phone, log_in, put, run
from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import plans
from opeka.app import create_app
from opeka.config import Config
from opeka.database import open_engine
from opeka.library import read_library
from opeka.planner import Inputs
from opeka.server import open_server
from opeka.tables import PlannedWorkout, PlanVersion

REAL = Path(__file__).parents[2] / "library"
TODAY = date(2027, 2, 3)
RACE = {"name": "Invented", "local_date": "2027-11-07", "priority": "a", "deleted": False}


@pytest.fixture
def planning(ready: Config, tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Config:
    monkeypatch.setattr(plans, "home_today", lambda: TODAY)
    return replace(ready, library_dir=Path(shutil.copytree(REAL, tmp_path / "library")))


def stat(name: str, value: float, day: str = "2027-02-01") -> dict[str, Any]:
    return put({"name": name, "local_date": day, "value": value, "deleted": False}, type="user_stat")


def workout(sport: str, seconds: int, day: str) -> dict[str, Any]:
    return put(SWIM | {"sport": sport, "local_date": day, "duration_s": seconds})


def everything() -> list[dict[str, Any]]:
    return [
        put(RACE, type="race"),
        stat("available_weekday_morning_s", 7200),
        stat("available_weekday_evening_s", 5400),
        stat("available_weekend_morning_s", 14400),
        stat("available_weekend_evening_s", 7200),
        stat("ftp", 100, "2027-01-20"),
        stat("easy_run_pace_s_per_mi", 700),
        stat("pool_pace_s_per_100yd", 125),
        workout("run", 1800, "2027-02-03"),
        workout("swim", 2100, "2027-02-04"),
    ]


def versions(config: Config) -> list[tuple[str, int, str]]:
    """The status, the number of workouts and the first day of each plan."""
    engine = open_engine(config.database, read_only=True)
    with Session(engine) as session:
        found = [
            (one, session.scalars(select(PlannedWorkout).where(PlannedWorkout.plan_version_id == one.id)).all())
            for one in session.scalars(select(PlanVersion).order_by(PlanVersion.seq))
        ]
        return [(one.status, len(workouts), min(w.local_date for w in workouts)) for one, workouts in found]


def long_runs(config: Config) -> list[dict[str, int]]:
    """The minutes of each long run by day, for each plan."""
    with Session(open_engine(config.database, read_only=True)) as session:
        found = []
        for version in session.scalars(select(PlanVersion).order_by(PlanVersion.seq)).all():
            rows = session.scalars(select(PlannedWorkout).where(PlannedWorkout.plan_version_id == version.id))
            found.append({row.local_date: row.minutes for row in rows if row.workout == "run-long"})
        return found


def said(config: Config) -> str:
    lines: list[str] = []
    plans.show(config, lines.append)
    return "\n".join(lines)


def open_phone(config: Config) -> tuple[TestClient, Phone]:
    client = TestClient(create_app(lambda: open_server(config)))
    client.__enter__()
    return client, log_in(client, "phone")


# CAL-1, UI-9
def test_the_plan_is_made_once_everything_is_entered_and_follows_changes(
    planning: Config, monkeypatch: pytest.MonkeyPatch
) -> None:
    client, phone = open_phone(planning)
    try:
        entered = everything()
        for one in entered[1:]:
            phone.apply(one)
        assert versions(planning) == []
        assert "your A race" in said(planning)
        phone.apply(entered[0])
        assert [one[0] for one in versions(planning)] == ["approved"]
        assert "Week 39" in said(planning)

        # What the plan doesn't depend on makes no new one.
        phone.apply(put({"local_date": "2027-02-02", "score": 50, "deleted": False}, type="sleep_score"))
        phone.apply(stat("max_hr", 180))
        assert len(versions(planning)) == 1

        # Training goes on, or it would be a break (P42).
        days = [(TODAY + timedelta(days=n)).isoformat() for n in range(70)]
        for sport in ("swim", "bike", "run"):
            kind = {"bike": "outdoor_bike"}.get(sport, sport)
            phone.push(*(put(SWIM | {"sport": kind, "water": None, "local_date": day}) for day in days))

        # Ten weeks later: the past stays as it was, and the build-up goes on instead of starting over.
        later = TODAY + timedelta(weeks=10)
        monkeypatch.setattr(plans, "home_today", lambda: later)
        phone.apply(stat("available_weekday_evening_s", 4800, later.isoformat()))
        *_, first, second = versions(planning)
        assert second[2] >= later.isoformat() > first[2]
        *_, before, after = long_runs(planning)
        assert after == {day: minutes for day, minutes in before.items() if day >= later.isoformat()}
    finally:
        client.__exit__(None, None, None)


# CAL-12
def test_the_plan_starts_on_monday_from_the_workouts_logged_before_it(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything()[:-2])
        assert "whether you trained last week" in said(planning)
        assert versions(planning) == []
        # Too old, too late or deleted.
        for day, deleted in (("2027-01-31", False), ("2027-02-08", False), ("2027-02-04", True)):
            phone.apply(put(SWIM | {"sport": "run", "local_date": day, "deleted": deleted}))
        assert versions(planning) == []

        phone.apply(workout("run", 1500, "2027-02-03"))
        phone.apply(put(RIDE | {"local_date": "2027-02-05", "workout_ms": 2_400_000}))
        assert {one[2] for one in versions(planning)} <= {"2027-02-08", "2027-02-09"}
        assert len(versions(planning)) == 2, "each log before the start counts"
        with Session(open_engine(planning.database, read_only=True)) as session:
            inputs = plans.read_inputs(session, TODAY, read_library(REAL).rules.rules)
        assert (inputs.before.sessions["run"], inputs.before.sessions["bike"]) == (1, 1)
        assert (inputs.before.minutes["run"], inputs.before.longest["bike"]) == (25, 40)
    finally:
        client.__exit__(None, None, None)


def choice(name: str, text: str, day: str = "2027-02-01") -> dict[str, Any]:
    fields = {"name": name, "local_date": day, "value": None, "weight_unit": None, "text": text, "deleted": False}
    return put(fields, type="user_stat")


def read(config: Config, today: date = TODAY) -> Inputs:
    with Session(open_engine(config.database, read_only=True)) as session:
        return plans.read_inputs(session, today, read_library(REAL).rules.rules)


# CAL-24: no FTP, no paces and no logged week
def test_a_plan_needs_only_a_goal_the_time_and_how_i_trained(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything()[:5])
        assert versions(planning) == []
        phone.apply(choice("first_week", "level"))
        inputs = read(planning)
        assert inputs.pool_pace_s == 180
        assert [inputs.before.sessions[one] for one in ("swim", "bike", "run")] == [1, 2, 2]
        assert [inputs.before.minutes[one] for one in ("swim", "bike", "run")] == [35, 105, 55]
        assert len(versions(planning)) == 1

        phone.apply(choice("first_week", "beginner", "2027-02-02"))
        inputs = read(planning)
        assert [inputs.before.sessions[one] for one in ("swim", "bike", "run")] == [1, 1, 1]
        assert [inputs.before.minutes[one] for one in ("swim", "bike", "run")] == [25, 40, 20]

        # What I log can only add to it, and the first pool swim gives a pace.
        phone.apply(workout("run", 600, "2027-02-05"))
        assert read(planning).before.minutes["run"] == 20
        swim = {"duration_s": 1500, "distance_m": 914.4, "local_date": "2027-02-05"}
        phone.apply(put(SWIM | swim | {"water": "open_water"}))
        assert read(planning).pool_pace_s == 180
        phone.apply(put(SWIM | swim | {"water": "pool"}))
        assert read(planning).pool_pace_s == 150
        phone.apply(stat("pool_pace_s_per_100yd", 125))
        assert read(planning).pool_pace_s == 125
    finally:
        client.__exit__(None, None, None)


# CAL-24: what I said weeks ago says nothing about the week before a new start
def test_an_old_answer_about_last_week_does_not_count(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything()[:5], choice("first_week", "level", "2027-01-31"))
        assert versions(planning) == []
        phone.apply(choice("first_week", "beginner", "2027-02-01"))
        assert len(versions(planning)) == 1
        # A later one neither replaces it nor takes the plan away.
        phone.apply(choice("first_week", "level", "2027-02-20"))
        assert len(versions(planning)) == 1
    finally:
        client.__exit__(None, None, None)


# CAL-24: later than the first plan it means nothing
def test_what_i_said_about_last_week_counts_only_for_the_first_plan(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything())
        before = versions(planning)
        phone.apply(choice("first_week", "level", "2027-03-01"))
        assert versions(planning) == before
    finally:
        client.__exit__(None, None, None)


# CAL-24: a beginner starts with the smallest week, so there is nothing to ask
def test_a_beginner_needs_no_logged_week(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything()[:5], choice("level", "beginner"))
        assert len(versions(planning)) == 1
        assert read(planning).before.minutes["bike"] == 40
    finally:
        client.__exit__(None, None, None)


# CAL-1: a planner that would plan otherwise makes a new plan at the next start, for today and later
def test_a_newer_planner_makes_a_new_plan_once(planning: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setattr(plans, "PLANNER", 1)
    client, phone = open_phone(planning)
    phone.push(*everything())
    client.__exit__(None, None, None)
    before = len(versions(planning))
    monkeypatch.setattr(plans, "PLANNER", 2)
    for _ in range(2):
        with open_server(planning):
            pass
    assert len(versions(planning)) == before + 1


# LIB-7
def test_new_library_files_change_the_plan_only_after_approval(planning: Config) -> None:
    client, phone = open_phone(planning)
    assert {one["status"] for one in phone.push(*everything())} == {"applied"}
    client.__exit__(None, None, None)

    def edit(file: str, old: str, new: str) -> None:
        path = planning.library_dir / file
        text = path.read_text()
        assert old in text
        path.write_text(text.replace(old, new, 1))

    # A text alone changes no workout, so there is nothing to approve.
    edit("workouts/run.yaml", "version: 6", "version: 7")
    edit("workouts/run.yaml", "Maintain running speed", "Keep your running speed")
    with open_server(planning):
        pass
    assert [one[0] for one in versions(planning)] == ["approved", "approved"]

    edit("rules.yaml", "version: 1.19.0", "version: 1.20.0")
    edit("rules.yaml", "tuesday: {workout: run-sharpen, minutes: 30}", "tuesday: {workout: run-sharpen, minutes: 28}")
    for _ in range(2):  # Starting again proposes nothing twice.
        with open_server(planning):
            pass
    assert [one[0] for one in versions(planning)] == ["approved", "approved", "proposed"]
    text = said(planning)
    assert "- 2027-11-02 morning: run, run-sharpen, 30 min, hard" in text
    assert "+ 2027-11-02 morning: run, run-sharpen, 28 min, hard" in text
    plans.approve(planning)
    assert [one[0] for one in versions(planning)] == ["approved"] * 3
    assert "New library files" not in said(planning)


# SYS-3: sync goes on whatever happens to the plan
def test_a_failing_planner_never_stops_a_sync(planning: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    def fail(*_: object) -> None:
        raise ValueError("invented")

    monkeypatch.setattr(plans, "plan", fail)
    client, phone = open_phone(planning)
    try:
        assert {one["status"] for one in phone.push(*everything())} == {"applied"}
        assert versions(planning) == []
    finally:
        client.__exit__(None, None, None)


# CAL-17, CAL-18
def test_the_next_season_waits_for_its_rules(planning: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    client, phone = open_phone(planning)
    try:
        assert {one["status"] for one in phone.push(*everything())} == {"applied"}
        monkeypatch.setattr(plans, "home_today", lambda: date(2027, 11, 8))
        phone.apply(put(RACE | {"local_date": "2028-10-01"}, type="race"))
        assert len(versions(planning)) == 1
    finally:
        client.__exit__(None, None, None)


def test_the_command_says_what_is_missing(ready: Config) -> None:
    result = run(ready, "plan")
    assert result.returncode == 0, result.stderr
    assert "Still to enter in the app: your A race" in result.stdout
    assert "There is no plan yet." in result.stdout
    assert "There is no changed plan" in run(ready, "plan", "--approve").stderr
