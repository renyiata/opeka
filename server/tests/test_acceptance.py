"""Acceptance tests of requirements section 13 that need more than one part of the server at once."""

import json
from collections.abc import Iterable
from dataclasses import replace
from datetime import date, timedelta
from typing import Any

import pytest
from conftest import EXERCISE, SWIM, log_in, put
from fastapi.testclient import TestClient
from sqlalchemy import select
from sqlalchemy.orm import Session
from test_estimate import A_RACE, COURSE, ask, planning, weight
from test_planner import NORMAL, SCENARIOS, library
from test_plans import RACE, REAL, everything, stat
from test_progress import _months, _recovery
from test_reviews import START, WEEK, WEEK_6, Season, ftps, season, threshold

from opeka.app import create_app
from opeka.config import Config
from opeka.database import open_engine
from opeka.library import Library, read_library
from opeka.planner import Adjustment, _Planner, plan
from opeka.server import open_server
from opeka.tables import LibraryVersion, PlannedWorkout, PlanVersion

__all__ = ["library", "planning", "season"]
DAY = timedelta(days=1)


def times(season: Season, monday: date) -> list[tuple[str, str, int]]:
    return [(one["local_date"], one["name"], one["minutes"]) for one in season.planned(monday)]


# --- Season plan ---


# "Swims stop growing at 3,000 yd and shift to speed and technique": TIME-7
def test_swims_at_their_longest_turn_to_speed_and_technique(library: Library) -> None:
    swims = [one for one in plan(library, NORMAL).workouts if one.sport == "swim" and not one.test]

    def yards(steps: Iterable[dict[str, Any]]) -> float:
        total = 0.0
        for step in steps:
            one = step.get("yards") or sum(each.get("yards", 0) for each in step.get("steps", ()))
            total += step.get("count", 1) * one
        return total

    assert max(yards(one.steps) for one in swims) <= 3000
    # Once they no longer get longer, the time goes to technique and repeats, not to longer steady swims.
    late = [one.workout for one in swims if 26 <= one.week <= 34]
    speed = [name for name in late if name.startswith(("swim-technique", "swim-repeats"))]
    assert len(speed) > len(late) / 2, late


# --- Adjustments ---


# "A skipped RPE follows the plan": LOG-6, RPE-4
def test_a_skipped_rpe_follows_the_plan(season: Season) -> None:
    planned = times(season, START + WEEK)
    season.do(START, rpe=None)
    season.go(START + WEEK)
    assert season.items() == {}
    assert times(season, START + WEEK) == planned


# RPE-7: "Other reasons change nothing mid-week"
@pytest.mark.parametrize("reason", ["weather", "stress", "difficulty", "other"])
def test_a_reason_other_than_injury_changes_nothing_mid_week(season: Season, reason: str) -> None:
    def planned() -> list[Any]:
        # The ride has the ID of the plan's version, which every log renews in the first week.
        later = [one for one in season.planned(START) if one["local_date"] > START.isoformat()]
        return [{**one, "ride": one.get("ride") and one["ride"]["steps"]} for one in later]

    before = planned()
    run = {"sport": "run", "local_date": START.isoformat(), "rpe": 9, "rpe_reason": reason}
    season.phone.apply(put(SWIM | run))
    assert planned() == before


# "One unusually good ride does not": FTP-1, REV-8
def test_one_unusually_good_ride_changes_no_ftp_and_no_race_target(season: Season) -> None:
    race = next(key for key, one in season.phone.pull().items() if one.get("priority") == "a")
    base = season.phone.pull()[race]["revision_id"]
    season.phone.apply({**put(COURSE | {"climb_m": 300.0}, race, base, type="race"), "action": "edit"})
    season.phone.push(stat("target_bike_s", 14400), weight(70, START.isoformat()))
    threshold(season, WEEK_6 + 2 * DAY, rpe=1)
    season.go(WEEK_6 + WEEK)
    assert "FTP" not in season.items()
    assert ftps(season) == [100]
    assert season.reviews()[0]["targets"] == []


# "Neither exceeds a weekly limit": RPE-5, RPE-6, ADJ-2
@pytest.mark.parametrize("off", [-6, 6])
def test_ratings_far_from_expected_break_no_weekly_limit(season: Season, off: int) -> None:
    before = {sport: season.minutes(START, sport) for sport in ("swim", "bike", "run")}
    planned = {sport: season.minutes(START + WEEK, sport) for sport in before}
    season.do(START, {"swim": off, "bike": off, "run": off}, rpe_reason="other" if off > 0 else None)
    season.go(START + WEEK)
    for sport, minutes in before.items():
        now = season.minutes(START + WEEK, sport)
        # ADJ-1. A session that is new this week is exempt, and is already in the plan.
        most = max(planned[sport], minutes + 10, minutes * 1.05)
        assert now <= (planned[sport] if off > 0 else most), sport


# "A 30-minute run grows to no more than 33 minutes; a 60-minute run to no more than 65": ADJ-2
def test_a_run_grows_by_5_minutes_or_a_tenth(library: Library) -> None:
    planner = _Planner(library, NORMAL)
    assert [planner.next_run(minutes) for minutes in (30, 50, 60, 100)] == [33, 55, 65, 105]


# ADJ-2, P26, also with every larger step approved
@pytest.mark.parametrize("name", SCENARIOS)
def test_no_long_run_grows_faster_than_that(library: Library, name: str) -> None:
    inputs = SCENARIOS[name]
    more = tuple(Adjustment(inputs.today + n * WEEK, "all", "all", "more") for n in range(-1, 40))
    for made in (plan(library, inputs), plan(library, replace(inputs, adjustments=more))):
        tests = {one.week for one in made.workouts if one.sport == "run" and one.test}
        runs = [one for one in made.workouts if one.workout == "run-long"]
        assert len(runs) > 20
        longest, steps = float(runs[0].minutes), 1
        for one in runs[1:]:
            if one.week in tests:
                # The other runs are shorter in the week of a run test (P26), and the week after goes on as planned.
                steps += 1
                continue
            most = longest
            for _ in range(steps):
                most += min(5, most / 10)
            assert one.minutes <= most, one.day
            longest, steps = max(longest, one.minutes), 1


# "A new FTP does not alter completed rides": FTP-4
def test_a_new_ftp_does_not_alter_completed_rides(season: Season) -> None:
    for number in range(3):
        threshold(season, WEEK_6 - number * WEEK + 2 * DAY)
    season.go(WEEK_6 + WEEK)

    def rides() -> dict[str, Any]:
        return {key: one for key, one in season.phone.pull().items() if one.get("ftp_used")}

    before = rides()
    assert len(before) == 3
    assert season.answer("FTP", "approve").status_code == 200
    season.phone.apply(stat("ftp", 120, season.today.isoformat()))
    season.do(season.today)
    season.go(season.today + WEEK)
    season.reviews()
    assert rides() == before
    assert {one["ftp_used"] for one in before.values()} == {100}


# "A recovery week changes ... not FTP suggestions or trends": FTP-1, PROG-1. Its 42-day load is in FitnessTest.
def test_a_recovery_week_neither_makes_nor_stops_an_ftp_suggestion(season: Season) -> None:
    first = _recovery(season)
    recovery = first - WEEK
    for monday in (recovery - 2 * WEEK, recovery - WEEK):
        threshold(season, monday + 2 * DAY)
    season.go(recovery)
    assert "FTP" not in season.items()
    season.go(first)
    assert "FTP" not in season.items()
    threshold(season, first + 2 * DAY)
    season.go(first + WEEK)
    assert season.items()["FTP"]["after"] == "103 W"


# '"Approve all" applies every proposal; rejecting one changes nothing': ADJ-7, REV-3
def test_approving_all_applies_all_and_rejecting_changes_nothing(season: Season) -> None:
    last = START + 5 * WEEK
    season.train(last)
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    season.lift(lift, last - WEEK, 2)
    season.lift(lift, last, 2)
    season.do(last, {"swim": -2, "bike": -2, "run": -2})
    season.go(last + WEEK)
    before = {sport: season.minutes(last + WEEK, sport) for sport in ("swim", "bike", "run")}
    newest = season.reviews()[0]
    waiting = [one for one in newest["items"] if one["status"] == "waiting"]
    assert len(waiting) >= 2

    def answer(word: str) -> None:
        body = {"answers": [{"item_id": one["id"], "answer": word} for one in waiting]}
        assert season.phone.post(f"/reviews/{newest['id']}/answers", body).status_code == 200

    def now() -> dict[str, int]:
        return {sport: season.minutes(last + WEEK, sport) for sport in before}

    answer("reject")
    assert {one["status"] for one in season.items().values()} == {"rejected"}
    assert (now(), season.weight(lift)) == (before, 100.5)
    answer("approve")
    assert {one["status"] for one in season.items().values()} == {"approved"}
    assert all(now()[sport] >= before[sport] for sport in before) and now() != before
    assert season.weight(lift) == 95.5


# --- Race estimate ---


# "A race from before the first FTP entry is saved and changes no bike estimate": RACE-3
def test_a_race_from_before_the_first_ftp_changes_no_bike_estimate(planning: Config) -> None:
    entered = [*everything()[1:], put(A_RACE, type="race"), weight(70, "2027-01-01")]
    without = ask(planning, *entered)["parts"]["bike"]
    # The first FTP is from January 20.
    race = put(RACE | COURSE | {"local_date": "2027-01-10", "priority": "c", "bike_s": 20000}, type="race")
    with_it = ask(planning, race)
    assert with_it["parts"]["bike"] == without
    with TestClient(create_app(lambda: open_server(planning))) as client:
        assert log_in(client, "tablet").pull()[race["record_id"]]["bike_s"] == 20000


# --- Strength ---


# "An offline exercise swap updates history after sync and leaves next week unchanged": STR-2, SYS-5
def test_an_exercise_swap_is_history_and_leaves_next_week_unchanged(season: Season) -> None:
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)

    def strength() -> list[Any]:
        return [(one["local_date"], one.get("strength")) for one in season.planned(START + WEEK, "strength")]

    planned = strength()
    assert planned and any(content for _, content in planned)
    swapped = {
        "exercise_id": put({})["record_id"], "instead_of": lift["record_id"], "name": "Another", "kind": "weight",
        "per_side": False, "target_sets": 1, "target_reps": 5, "target_weight": 50, "weight_unit": "lb",
        "sets": [{"reps": 5, "weight": 50, "done": True}],
    }  # fmt: skip
    done = put(SWIM | {"sport": "strength", "local_date": START.isoformat(), "sets_json": json.dumps([swapped])})
    season.phone.apply(done)
    assert "Another" in season.phone.pull()[done["record_id"]]["sets_json"]
    season.go(START + WEEK)
    season.reviews()
    assert strength() == planned
    assert season.weight(lift) == 100.5


# --- Library ---


# "Every generated workout traces to a library item and rules version": LIB-1, LIB-4
def test_every_planned_workout_traces_to_the_library_and_its_rules(season: Season, ready: Config) -> None:
    season.reviews()
    real = read_library(REAL)
    known = {one.id for sport in ("swim", "bike", "run", "brick") for one in getattr(real.workouts, sport).workouts}
    with Session(open_engine(ready.database, read_only=True)) as session:
        versions = {one.id: one for one in session.scalars(select(LibraryVersion))}
        plans = {one.id: one for one in session.scalars(select(PlanVersion))}
        rows = session.scalars(select(PlannedWorkout)).all()
        assert rows
        for row in rows:
            assert plans[row.plan_version_id].library_version_id in versions
            if row.sport not in ("race", "strength"):
                assert row.workout in known, row.workout
        assert {one.rules_version for one in versions.values()} == {real.rules.version}


# --- Monthly review ---


# "Planned and completed sessions, time and load match the logs and the plan, for each sport": REV-11
def test_the_training_of_the_monthly_review_matches_logs_and_plan(season: Season) -> None:
    first = _recovery(season)
    planned: dict[str, list[int]] = {}
    while season.today < first:
        for one in season.planned(season.today):
            sport = one["sport"].removeprefix("indoor_").removeprefix("outdoor_")
            planned.setdefault(sport, []).append(one["minutes"])
        season.do(season.today)
        season.go(season.today + WEEK)
    [block] = _months(season)[0]["training"]
    found = {one["sport"]: one for one in block["sports"]}
    assert set(found) >= {"swim", "bike", "run"}
    for sport in ("swim", "bike", "run"):
        one = found[sport]
        assert (one["planned"], one["done"]) == (len(planned[sport]), len(planned[sport])), sport
        assert one["done_s"] == one["planned_s"] == 60 * sum(planned[sport]), sport
