"""The plan as the app gets it. All values are invented."""

import json
import os
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest
from test_planner import NORMAL
from test_plans import TODAY, everything, open_phone, planning, stat, workout

from opeka import plans
from opeka.config import Config
from opeka.library import Library, read_library
from opeka.planner import plan
from opeka.season import Pace, Workout, _Writer, expand, expected_rpe
from opeka.tables import PlannedWorkout

__all__ = ["planning"]


@pytest.fixture(scope="module")
def library() -> Library:
    return read_library(Path(__file__).parents[2] / "library")


@pytest.fixture(scope="module")
def written(library: Library) -> list[Workout]:
    """A whole season."""
    writer = _Writer(library, NORMAL.pool_pace_s / 100, {"swim": 0, "run": 0})
    found = []
    for index, one in enumerate(plan(library, NORMAL).workouts):
        if one.sport != "race":
            row = PlannedWorkout(id=str(index), plan_version_id="", position=index, **plans._row(one))
            found += writer.write(row, str(index))
    return found


# RPE-1 to RPE-3: the worked examples in requirements section 7
@pytest.mark.parametrize(
    ("main", "minutes", "expected"),
    [
        ([(30, "endurance")], 30, 2.5),
        ([(15, "tempo")], 30, 5.5),
        ([(60, "endurance")], 60, 3.5),
        ([(180, "endurance")], 180, 4.5),
        ([(10, "threshold")] * 3, 65, 7.5),
        ([(20, "tempo"), (20, "threshold")], 60, 6.75),
        ([(20, "threshold"), (20, "tempo")], 60, 6.25),
        ([], 60, None),
    ],
)
def test_the_expected_rpe(library: Library, main: list[tuple[float, str]], minutes: float, expected: float) -> None:
    assert expected_rpe(library.rules.rules, main, minutes) == expected


# RPE-1 to RPE-4: who does a run exactly as written must not count as much harder or easier than expected
def test_the_effort_of_each_run_step_fits_its_zone_and_what_the_app_expects(library: Library) -> None:
    rules = library.rules.rules
    middles = rules.rpe_base.values.midpoint
    for one in library.workouts.run.workouts:
        if isinstance(one.steps, str):
            continue
        for longest in (False, True):
            steps = []
            for step in expand([part.model_dump() for part in one.steps]):
                length = step.get("minutes") or (step.get("seconds") or 0) / 60
                steps.append(step | {"minutes": length[longest] if isinstance(length, tuple | list) else length})
            timed = [step for step in steps if step["type"] == "steady"]
            for step in timed:
                assert step["rpe"] == getattr(middles, step["zone"]), one.id
            main = [step for step in timed if step["role"] in ("work", "steady")]
            session = sum(step["minutes"] for step in steps)
            expected = expected_rpe(rules, [(float(step["minutes"]), str(step["zone"])) for step in main], session)
            asked = sum(step["minutes"] * step["rpe"] for step in main) / sum(step["minutes"] for step in main)
            assert expected is not None and abs(asked - expected) <= 1, (one.id, asked, expected)


# UI-4, UI-7, CAL-10
def test_every_workout_of_a_season_says_what_to_do(written: list[Workout]) -> None:
    for one in written:
        if one.sport == "strength":
            assert one.strength
            continue
        assert one.lines or one.ride, one.name
        assert one.test or one.rpe is not None, one.name
        if one.ride and not one.test:
            steps = [part for step in one.ride["steps"] for part in step.get("steps", [step]) * step.get("count", 1)]
            assert abs(sum(step["seconds"] for step in steps) - one.minutes * 60) < 60, one.name
        elif not one.test:
            assert abs(sum(seconds for seconds, _ in one.blocks) - one.minutes * 60) < 120, one.name
        has_drills = any("rills" in line for line in one.lines)
        assert has_drills == bool(one.drills), one.name


# SYS-5, UI-7: the app refuses a ride with a field it doesn't know, so its own test reads this file.
def test_the_rides_for_the_test_of_the_app(written: list[Workout]) -> None:
    """After a wanted change, run with UPDATE_SCENARIOS=1 and read the difference in Git."""
    rides = {one.name: one.ride | {"id": "test"} for one in written if one.ride}
    file = Path(__file__).parents[2] / "scenarios" / "rides.json"
    found = json.dumps(rides, indent=1) + "\n"
    if os.environ.get("UPDATE_SCENARIOS"):
        file.write_text(found)
    assert file.read_text() == found


# CAL-10: drills take turns within the stage the plan has reached
def test_drills_follow_the_stages(written: list[Workout]) -> None:
    first = [drill for one in written if one.sport == "swim" and one.week < 5 for drill in one.drills]
    assert first[:3] == ["bobs", "front-float", "push-and-glide"]
    assert len(set(first)) == 3
    runs = [one for one in written if one.sport == "run" and one.drills]
    assert runs[0].drills == ["march", "ankling", "butt-kicks"]
    assert "5 min of drills: March, Ankling, Heel lifts (butt kicks)." in runs[0].lines
    assert "4 × 20 s stride, with 75 s rest after each." in runs[0].lines


# CAL-9: each part is logged and rated by itself
def test_a_brick_is_a_ride_and_a_run_that_belong_together(written: list[Workout]) -> None:
    ride, run = next(pair for pair in zip(written, written[1:], strict=False) if pair[0].brick)
    assert ride.brick is not None
    assert ride.brick == run.brick
    assert ride.sport in ("indoor_bike", "outdoor_bike")
    assert (run.sport, ride.id == run.id) == ("run", False)
    assert ride.minutes + run.minutes == ride.brick.minutes


# TEST-1: the ramp is written out, and the app needs no value of its own
def test_the_ramp_test_can_be_ridden(written: list[Workout]) -> None:
    test = next(one for one in written if one.test and one.sport == "indoor_bike")
    assert test.ride is not None
    warmup, *ramp, cooldown = test.ride["steps"]
    assert (warmup["role"], warmup["seconds"], warmup["pct"]) == ("warmup", 600, 50)
    assert (cooldown["role"], cooldown["seconds"], cooldown["pct"]) == ("cooldown", 600, 50)
    assert {(step["role"], step["seconds"]) for step in ramp} == {("test", 60)}
    assert [step["pct"] for step in ramp] == list(range(50, 201, 6))
    assert test.test_values == {"ftp_percent": 75}
    assert test.lines


# TEST-2, TEST-3
def test_the_other_tests_say_how_to_use_laps(written: list[Workout]) -> None:
    tests = {one.sport: one for one in written if one.test}
    run, swim = tests["run"], tests["swim"]
    assert "Laps" in str(run.how) and "Laps" in str(swim.how)
    assert "Press Lap after the first 10 min" in run.lines[1]
    assert sum("Press Lap" in line for line in swim.lines) == 2
    assert run.test_values == {"minutes": 30, "hr_minutes": 20}
    assert swim.test_values == {"first_yards": 400, "second_yards": 200, "pool_pace_over": 8}


# UI-4
def test_run_and_swim_tests_have_an_effort_graph(written: list[Workout]) -> None:
    tests = {one.sport: one for one in written if one.test}
    assert tests["run"].blocks == [(600, 3.0), (1800, 9.0), (300, 3.0)]
    assert [rpe for _, rpe in tests["swim"].blocks] == [2.0, 9.0, 2.0, 9.0]
    warmup, first, rest, second = (seconds for seconds, _ in tests["swim"].blocks)
    assert (warmup, first, rest) == (second, 2 * second, 480)
    assert tests["swim"].lines[0] == "200 yd warm-up at RPE 2."
    assert sum(seconds for seconds, _ in tests["swim"].blocks) <= tests["swim"].minutes * 60
    assert tests["run"].rpe is None and tests["swim"].rpe is None


# TEST-2, P1: in % of threshold pace, so more is slower
def test_runs_have_a_pace_range_for_each_effort(written: list[Workout]) -> None:
    easy = next(one for one in written if one.name == "Easy run")
    assert easy.paces == [Pace(effort="easy", fast=113, slow=129)]
    hard = next(one for one in written if one.sport == "run" and any(pace.effort == "hard" for pace in one.paces))
    assert [(pace.effort, pace.fast, pace.slow) for pace in hard.paces] == [
        ("easy", 113, 129),
        ("hard", 96, 105),
        ("very easy", 129, None),
    ]


# BIKE-3, P29: a check beside RPE, only where there are no watts
def test_outdoor_rides_have_heart_rate_ranges(written: list[Workout]) -> None:
    ranges = {"easy": (81, 89), "firm": (90, 93), "hard": (94, 99)}
    outside = [one for one in written if one.sport == "outdoor_bike"]
    assert outside and all(one.heart_rates for one in outside)
    for one in outside:
        assert all((each.low, each.high) == ranges[each.effort] for each in one.heart_rates), one.name
    assert not any(one.heart_rates for one in written if one.sport != "outdoor_bike")


# CAL-4, TEST-5, P11, P24: the plan itself never breaks what the app warns about
def test_the_plan_keeps_to_the_limits_it_sends(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything())
        sent = phone.request("GET", "/plan").json()
    finally:
        client.__exit__(None, None, None)
    weeks = {one["monday"]: one for one in sent["weeks"]}
    assert {"race", "recovery"} <= {one.get("no_test") for one in weeks.values()}
    hard: dict[str, int] = {}
    for one in sent["workouts"]:
        day = date.fromisoformat(one["local_date"])
        monday = (day - timedelta(days=day.weekday())).isoformat()
        if one.get("test"):
            assert "no_test" not in weeks[monday], monday
        hard[monday] = hard.get(monday, 0) + bool(one.get("hard") or one.get("test"))
    limited = {monday: one["hard"] for monday, one in weeks.items() if "hard" in one}
    assert limited and all(hard[monday] <= most for monday, most in limited.items())


# CAL-7: for the warnings when I move something
def test_hard_and_long_runs_are_marked(written: list[Workout]) -> None:
    long = [one for one in written if one.long_run]
    assert long and all(one.sport == "run" and not one.hard for one in long)
    assert any(one.hard for one in written if one.sport == "indoor_bike")
    assert not any(one.hard for one in written if one.test)


@pytest.fixture
def get(planning: Config, monkeypatch: pytest.MonkeyPatch) -> Any:
    def ask(*changes: dict[str, Any], day: date = TODAY, tag: str = "") -> Any:
        monkeypatch.setattr(plans, "home_today", lambda: day)
        client, phone = open_phone(planning)
        try:
            for one in changes:
                phone.apply(one)
            return phone.get("/plan", headers={"If-None-Match": tag})
        finally:
            client.__exit__(None, None, None)

    return ask


# SYS-2
def test_the_plan_is_sent_only_when_it_changed(get: Any) -> None:
    empty = get()
    assert (empty.status_code, empty.json()) == (200, {})
    first = get(*everything())
    found = first.json()
    assert found["workouts"][0]["local_date"] >= "2027-02-08"
    wanted = {drill for one in found["workouts"] for drill in one.get("drills", [])}
    assert wanted == found["drills"].keys()
    assert {"why", "how", "feel", "mistakes"} <= found["drills"]["bobs"].keys()
    assert found["drill_rules"]["run"]
    same = get(tag=first.headers["etag"])
    assert (same.status_code, same.content) == (304, b"")


# SYS-5, UI-5: missed workouts stay as they were, and a workout keeps its ID in the next plan
def test_a_new_plan_keeps_the_days_before_it(get: Any) -> None:
    before = get(*everything()).json()["workouts"]
    later = TODAY + timedelta(weeks=3)
    after = get(stat("available_weekday_evening_s", 4800, later.isoformat()), day=later).json()["workouts"]

    def split(workouts: list[dict[str, Any]], past: bool) -> list[dict[str, Any]]:
        return [one for one in workouts if (one["local_date"] < later.isoformat()) == past]

    assert split(before, True) == split(after, True) != []
    ids = {one["id"] for one in split(before, False)}
    kept = [one["id"] in ids for one in split(after, False)]
    assert sum(kept) > 0.9 * len(kept)
    assert len({one["id"] for one in after}) == len(after)


def templates(answer: Any) -> dict[str, dict[str, Any]]:
    found = answer.json()["templates"]
    return {one["id"] + (":outdoor" if one["sport"] == "outdoor_bike" else ""): one for one in found}


# CUST-2, CUST-3, LIB-1
def test_every_library_workout_but_a_brick_is_a_template(get: Any, library: Library) -> None:
    answer = get(*everything())
    found = templates(answer)
    assert {name for name in found if ":" not in name} == {
        item.id for item in library.items() if not item.id.startswith("brick")
    }
    assert {name for name in found if ":" in name} == {
        f"{ride.id}:outdoor" for ride in library.workouts.bike.workouts if "outdoor" in ride.places
    }
    drills = answer.json()["drills"]
    for name, one in found.items():
        assert one["purpose"] and one["how"] and one["minutes"] > 0, name
        assert one["local_date"] == "", name
        assert one.get("lines") or one.get("ride"), name
        assert one.get("test") or one["rpe"], name
        assert set(one.get("drills", [])) <= drills.keys(), name
    assert found["swim-test"]["test_values"] and found["bike-test-ramp"]["test_values"]


# CUST-2: without a planned one, as long as my last workouts and within the range of the library
def test_a_new_template_fits_my_fitness(get: Any) -> None:
    logs = [workout("run", minutes * 60, "2027-02-03") for minutes in (20, 40)]
    found = templates(get(*everything()[:-2], *logs, workout("swim", 2100, "2027-02-04")))
    assert (found["run-easy"]["minutes"], found["run-long"]["minutes"]) == (30, 40)
    # Blocks start as the plan starts them (P21): 10 + 3 x (5 + 2) + 9, which grows to the average.
    assert found["run-tempo-3"]["minutes"] == 36
    assert found["bike-vo2-4x4"]["ride"]["steps"][1]["steps"][0] == {
        "type": "steady",
        "role": "work",
        "seconds": 240,
        "pct": 106.0,
    }


# CUST-2
def test_a_template_follows_the_newest_planned_workout(get: Any) -> None:
    get(*everything())
    later = TODAY + timedelta(weeks=20)
    answer = get(day=later)
    done = [
        one for one in answer.json()["workouts"] if one["name"] == "Long run" and one["local_date"] <= later.isoformat()
    ]
    found = templates(answer)["run-long"]
    assert (found["minutes"], found["lines"]) == (done[-1]["minutes"], done[-1]["lines"])


def test_the_plan_needs_a_login(planning: Config) -> None:
    client, _ = open_phone(planning)
    assert client.get("/api/v1/plan").status_code == 401
    client.__exit__(None, None, None)
