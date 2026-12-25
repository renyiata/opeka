"""The race estimate (TIME-1, TIME-2, GOAL-4, RACE-3). All values are invented."""

from pathlib import Path
from typing import Any

import pytest
from conftest import log_in, put
from fastapi.testclient import TestClient
from test_plans import RACE, everything, planning, stat, workout

from opeka.app import create_app
from opeka.config import Config
from opeka.estimate import SPORTS, Course, Fitness, bike_s, correct, run_s, swim_s
from opeka.library import read_library
from opeka.rules import Rules
from opeka.server import open_server
from opeka.tables import Race

__all__ = ["planning"]
YARD, MILE = 0.9144, 1609.344
COURSE = {"swim_m": 2112 * YARD, "bike_m": 56 * MILE, "run_m": 13.1 * MILE, "climb_m": 0.0}
A_RACE = RACE | COURSE
FIT = Fitness(ftp=140, run_pace_s=600, swim_pace_s=120, weight_kg=70)


@pytest.fixture(scope="module")
def rules() -> Rules:
    return read_library(Path(__file__).parents[2] / "library").rules.rules


def weight(value: float, day: str, unit: str = "kg") -> dict[str, Any]:
    return put({"local_date": day, "weight": value, "weight_unit": unit, "deleted": False}, type="body_weight")


def ask(config: Config, *changes: dict[str, Any]) -> dict[str, Any]:
    with TestClient(create_app(lambda: open_server(config))) as client:
        phone = log_in(client, "phone")
        for one in changes:
            phone.apply(one)
        answer = phone.get("/estimate")
        assert answer.status_code == 200
        return dict(answer.json())


# TIME-1: the example in docs/rules.md
def test_the_example_for_a_flat_course(rules: Rules) -> None:
    course = Course(**COURSE)
    assert round((swim_s(rules, course, FIT) or 0) / 60) == 43
    assert round((bike_s(rules, course, FIT) or 0) / 60) == 216
    assert round((run_s(rules, course, FIT) or 0) / 60) == 150


# RACE-3
def test_a_race_corrects_the_estimate(rules: Rules) -> None:
    course = Course(**COURSE)
    times = {"swim": swim_s, "bike": bike_s, "run": run_s}
    real = {f"{sport}_s": round((time(rules, course, FIT) or 0) * 1.05) for sport, time in times.items()}
    found = correct(rules, [(Race(name="Invented", local_date="2026-09-06", **COURSE, **real), FIT)])
    assert all(found.factor[sport] == pytest.approx(1.05, abs=0.001) for sport in SPORTS)
    assert found.check == []


# RACE-3: 3 races, 15%, and the bike only at the same distance
def test_the_limits_of_a_correction(rules: Rules) -> None:
    course = Course(**COURSE)
    run = run_s(rules, course, FIT) or 0

    def race(share: float) -> tuple[Race, Fitness]:
        return Race(name="Invented", local_date="2026-09-06", **COURSE, run_s=round(run * share)), FIT

    assert correct(rules, [race(1.0), race(1.0), race(1.0), race(1.1)]).factor["run"] == pytest.approx(1, abs=0.001)
    far = correct(rules, [race(2.0)])
    assert far.factor["run"] == pytest.approx(1.15)
    assert [one.sport for one in far.check] == ["run"]

    # Without the fitness of that day there is nothing to compare with.
    assert (
        correct(rules, [(Race(name="Old", local_date="2026-09-06", **COURSE, run_s=9000), Fitness())]).races["run"] == 0
    )


# RACE-3: a sprint 5% slower than at 100% of FTP makes the estimate 2.5% slower, until a 70.3 bike split counts
def test_shorter_bike_legs_correct_with_half_the_difference(rules: Rules) -> None:
    def race(miles: float, percent: float | None, share: float) -> tuple[Race, Fitness]:
        course = COURSE | {"bike_m": miles * MILE}
        time = bike_s(rules, Course(**course), FIT, percent) or 0
        return Race(name="Invented", local_date="2026-09-06", **course, bike_s=round(time * share)), FIT

    sprint, olympic, half = race(12.4, 100, 1.05), race(24.8, 95, 0.98), race(56, None, 1.1)
    assert correct(rules, [sprint]).factor["bike"] == pytest.approx(1.025, abs=0.001)
    assert correct(rules, [olympic]).factor["bike"] == pytest.approx(0.99, abs=0.001)
    assert correct(rules, [sprint, half]).factor["bike"] == pytest.approx(1.1, abs=0.001)
    assert correct(rules, [sprint, half]).races["bike"] == 1
    # Nothing says how hard this distance is ridden.
    assert correct(rules, [race(17, 100, 1.05)]).races["bike"] == 0


# GOAL-4, TIME-2
def test_the_estimate_is_a_range_with_a_ranking(planning: Config) -> None:
    changes = [*everything()[1:], put(A_RACE, type="race"), weight(70, "2027-01-15"), stat("target_transitions_s", 600)]
    answer = ask(planning, *changes)
    assert answer["missing"] == []
    assert set(answer["parts"]) == {"swim", "bike", "run"}
    assert all(part["poor_s"] > part["expected_s"] and part["races"] == 0 for part in answer["parts"].values())
    assert answer["total"]["expected_s"] == 600 + sum(part["expected_s"] for part in answer["parts"].values())
    scores = [one["saved_s"] / one["weekly_s"] for one in answer["ranking"]]
    assert scores and scores == sorted(scores, reverse=True)


# RACE-3: the newest weight before the race counts, never a later one
def test_the_fitness_of_race_day_is_used(planning: Config) -> None:
    before = put(RACE | COURSE | {"local_date": "2027-01-31", "priority": "c", "bike_s": 14400}, type="race")
    changes = [*everything()[1:], put(A_RACE, type="race"), before, stat("target_transitions_s", 600)]
    assert ask(planning, *changes, weight(70, "2027-02-02"))["parts"]["bike"]["races"] == 0
    assert ask(planning, weight(70, "2027-01-15"))["parts"]["bike"]["races"] == 1


# TEST-2, TEST-3
def test_tested_paces_replace_the_entered_ones(planning: Config) -> None:
    before = ask(planning, *everything()[1:], put(A_RACE, type="race"))["parts"]
    tested = [stat("threshold_run_pace_s_per_mi", 400), stat("threshold_swim_pace_s_per_100yd", 80)]
    after = ask(planning, *tested)["parts"]
    assert after["run"]["expected_s"] < before["run"]["expected_s"]
    assert after["swim"]["expected_s"] < before["swim"]["expected_s"]


def test_what_is_missing_is_named(planning: Config) -> None:
    assert ask(planning)["missing"] == ["your A race"]
    answer = ask(planning, put(RACE | COURSE | {"climb_m": None}, type="race"), workout("run", 1800, "2027-02-03"))
    assert "the bike climb (0 if it is flat)" in answer["missing"]
    assert answer["total"] is None


def test_the_estimate_needs_a_login(planning: Config) -> None:
    with TestClient(create_app(lambda: open_server(planning))) as client:
        assert client.get("/api/v1/estimate").status_code == 401


# RACE-1
def test_splits_are_stored_and_never_zero(planning: Config) -> None:
    with TestClient(create_app(lambda: open_server(planning))) as client:
        phone = log_in(client, "phone")
        splits = {"swim_s": 2400, "t1_s": 200, "bike_s": 12000, "t2_s": 150, "run_s": 8000}
        assert phone.push(put(A_RACE | splits, type="race"))[0]["status"] == "applied"
        assert phone.push(put(A_RACE | {"swim_s": 0}, type="race"))[0]["status"] == "rejected"
