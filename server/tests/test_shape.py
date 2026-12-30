"""Levels, distances and seasons without a race day (CAL-19 to CAL-23). All values are invented."""

import itertools
from collections.abc import Callable
from dataclasses import replace
from datetime import date, timedelta
from typing import Any

import pytest
from conftest import put
from sqlalchemy import select
from sqlalchemy.orm import Session
from test_planner import A_RACE, AVAILABLE, NORMAL, library, week
from test_plans import RACE, TODAY, everything, open_phone, planning, said, versions, workout

from opeka import clock, plans
from opeka.config import Config
from opeka.database import open_engine
from opeka.library import Library
from opeka.planner import Inputs, Plan, Planned, SeasonWeeks, plan
from opeka.records import ExerciseDone
from opeka.season import season
from opeka.shape import DISTANCES, LEVELS, Goal, distance_of, goal_of, last_week_from
from opeka.strength import Target, WeekDone, decide
from opeka.tables import PlanVersion

__all__ = ["library", "planning"]

WEEK = timedelta(weeks=1)
STARTS = {
    "beginner": week((1, 1, 1, 0), (25, 40, 20, 0), 40, 20),
    "intermediate": NORMAL.before,
    "advanced": week((2, 2, 2, 1), (70, 150, 80, 30), 90, 45),
}
ROOM = {key: 420.0 for key in AVAILABLE}
RACES = [Goal(distance=distance, level=level) for distance, level in itertools.product(DISTANCES, LEVELS)]
OPEN = [Goal("distance", distance, level, last_week=59) for distance, level in itertools.product(DISTANCES, LEVELS)]
OPEN += [Goal("none", "half", level, last_week=59) for level in LEVELS]


def inputs_of(goal: Goal, weeks: int = 39) -> Inputs:
    monday = A_RACE - timedelta(days=A_RACE.weekday()) - (weeks - 1) * WEEK
    races = NORMAL.races[:1] if goal.kind == "race" else ()
    return replace(
        NORMAL, today=monday, started=monday, goal=goal, before=STARTS[goal.level], races=races, available=ROOM
    )


@pytest.fixture(scope="module")
def made(library: Library) -> Callable[..., Plan]:
    known: dict[tuple[Goal, int], Plan] = {}

    def make(goal: Goal, weeks: int = 39) -> Plan:
        if (goal, weeks) not in known:
            known[goal, weeks] = plan(library, inputs_of(goal, weeks))
        return known[goal, weeks]

    return make


def without(library: Library, *names: str) -> Library:
    """As before these rules."""
    rules = library.rules.model_copy(update={"rules": library.rules.rules.model_copy(update=dict.fromkeys(names))})
    return library.model_copy(update={"rules": rules})


def by_week(result: Plan) -> dict[int, list[Planned]]:
    found: dict[int, list[Planned]] = {}
    for one in result.workouts:
        if one.sport != "race":
            found.setdefault(one.week, []).append(one)
    return found


def name(goal: Goal) -> str:
    return f"{goal.kind} {goal.distance} {goal.level}"


# CAL-19: my own plan stays the same, but for STR-21
def test_the_usual_plan_only_changes_where_there_is_one_strength_workout(library: Library) -> None:
    older = ("distances", "levels", "strength_days", "rest_days", "winter", "without_date", "one_of_each", "year_ahead")
    library = without(library, "one_of_each", "year_ahead")
    rules = library.rules.model_copy(update={"rules": library.rules.rules.model_copy(update=dict.fromkeys(older))})
    before = plan(library.model_copy(update={"rules": rules}), NORMAL).workouts
    after = plan(library, NORMAL).workouts
    assert len(before) == len(after)
    changed = [(old, new) for old, new in zip(before, after, strict=True) if old != new]
    assert {old.sport for old, _ in changed} == {"strength"}
    assert {old.week for old, _ in changed} == {2, 3, 5}
    assert all(new.half_sets and new.workout.startswith("lower+upper") for _, new in changed)


# CAL-19: the first week of each level
@pytest.mark.parametrize("goal", RACES, ids=name)
def test_each_level_starts_as_approved(goal: Goal, made: Callable[..., Plan]) -> None:
    first = by_week(made(goal))[1]
    # CAL-27: with a strength workout from the first week.
    counts = {"beginner": 4, "intermediate": 6, "advanced": 7}
    assert len(first) == counts[goal.level]


# CAL-19: the highest week of each distance
@pytest.mark.parametrize("goal", [one for one in RACES if one.level != "beginner"], ids=name)
def test_each_distance_reaches_its_highest_week(goal: Goal, made: Callable[..., Plan]) -> None:
    peaks = {"sprint": (5, 90, 60), "olympic": (7, 120, 75), "half": (9.75, 195, 110), "full": (14.75, 330, 150)}
    hours, ride, run = peaks[goal.distance]
    weeks = by_week(made(goal))
    total = max(sum(one.minutes for one in found if one.sport != "strength") for found in weeks.values()) / 60
    assert 0.85 * hours <= total <= 1.03 * hours
    runs = [one.minutes for found in weeks.values() for one in found if one.sport == "run"]
    assert 0.95 * run <= max(runs) <= run
    rides = [one.minutes for found in weeks.values() for one in found if one.sport == "bike" and not one.test]
    assert 0.8 * ride <= max(rides) <= ride


# CAL-19: about as many workouts as before for 140.6, fewer for the shorter ones
@pytest.mark.parametrize("goal", RACES + OPEN, ids=name)
def test_no_distance_has_too_many_workouts(goal: Goal, made: Callable[..., Plan]) -> None:
    most = {"swim": 2, "bike": 2, "run": 2, "strength": 3}
    if goal.distance in ("half", "full"):
        most |= {"bike": 3, "run": 3}
    if goal.distance == "full" or goal.level == "beginner":
        most["strength"] = 2
    for found in by_week(made(goal)).values():
        for sport, count in most.items():
            assert sum(one.sport == sport for one in found) <= count


# CAL-19: beginners get a new workout at most every 4 weeks, and no hard work in the first 8
@pytest.mark.parametrize("goal", [one for one in RACES + OPEN if one.level == "beginner"], ids=name)
@pytest.mark.parametrize("weeks", [39, 20])
def test_beginners_build_up_slowly(goal: Goal, weeks: int, made: Callable[..., Plan], library: Library) -> None:
    result = by_week(made(goal, weeks))
    calendar = SeasonWeeks(library, inputs_of(goal, weeks))
    monday = inputs_of(goal, weeks).today
    first = min(result)
    most, added = 4, first - 100
    for number, found in result.items():
        if number < first + 8:
            assert not [one for one in found if one.hard], number
        # A brick is a ride and a run. For the short distances its run is a part of one that was there (P57).
        count = len(found)
        if goal.distance not in ("sprint", "olympic"):
            count += sum(one.sport == "brick" for one in found)
        if count > most and calendar.grows(monday + (number - first) * WEEK):
            assert count == most + 1 and number - added >= 4, number
            most, added = count, number


# CAL-21
@pytest.mark.parametrize("goal", RACES + OPEN, ids=name)
def test_every_level_has_its_rest_days(goal: Goal, made: Callable[..., Plan]) -> None:
    for number, found in by_week(made(goal)).items():
        rest = 7 - len({one.day for one in found})
        if goal.level == "beginner":
            assert rest >= 2, number
        else:
            assert rest >= 1, number


# CAL-21: the rest day moves to the weekend if that has less time, and the long sessions away from it
def test_the_rest_day_follows_my_time(library: Library) -> None:
    short = {(False, "morning"): 240.0, (False, "evening"): 90.0, (True, "morning"): 60.0, (True, "evening"): 45.0}
    result = plan(library, replace(NORMAL, available=short))  # type: ignore[arg-type]
    for number, found in by_week(result).items():
        if 2 <= number <= 12:
            assert not [one for one in found if one.day.weekday() == 5], number
        for one in found:
            assert one.minutes <= max(short[one.day.weekday() >= 5, part] for part in ("morning", "evening"))
    races = {race.day for race in NORMAL.races}
    assert not [one for one in result.workouts if one.sport != "race" and one.day - timedelta(days=1) in races]
    long = {one.day.weekday() for one in result.workouts if one.workout == "run-long"}
    assert 3 in long


# STR-11, STR-21: one is the whole body, two are lower and upper, three have both uppers
@pytest.mark.parametrize("goal", RACES + OPEN, ids=name)
def test_strength_by_the_number_of_workouts(goal: Goal, made: Callable[..., Plan]) -> None:
    counts = set()
    for number, found in by_week(made(goal)).items():
        lifts = sorted(one.workout for one in found if one.sport == "strength")
        easier = all(one.half_sets for one in found if one.sport == "strength")
        counts.add(len(lifts))
        if len(lifts) == 1:
            assert easier, number
        elif len(lifts) == 2:
            assert lifts[0] == "lower" and lifts[1].startswith("upper"), number
        elif len(lifts) == 3:
            assert lifts == ["lower", "upper_a", "upper_b"], number
    assert {1, 2} <= counts
    assert (3 in counts) == (goal.level != "beginner" and goal.distance != "full")


# STR-21: half the sets of the week with one workout still count in full
def test_weights_still_grow_with_one_workout_a_week(library: Library) -> None:
    rule = library.rules.rules.strength
    assert rule is not None
    done = ExerciseDone.model_validate(
        {
            "exercise_id": "0190a000-0000-7000-8000-000000000001", "name": "Invented", "kind": "weight",
            "target_sets": 2, "target_reps": 8, "weight_unit": "lb", "lower": False, "per_side": False,
            "sets": [{"done": True, "reps": 8, "weight": 50}] * 2,
        }
    )  # fmt: skip
    target = Target(done.exercise_id or "", "weight", 3, reps=8, weight=50, weight_unit="lb")
    monday = date(2027, 2, 8)
    for half, grows in ((True, True), (False, False)):
        decision = decide(target, [WeekDone(monday, True, ((monday, (done,)),), half)], rule.values)
        assert (decision.new is not None) == grows


# CAL-20: the longest sessions first, then speed
@pytest.mark.parametrize("goal", [one for one in OPEN if one.kind == "distance"], ids=name)
def test_without_a_date_length_comes_before_speed(goal: Goal, made: Callable[..., Plan]) -> None:
    peak = {"sprint": 60, "olympic": 75, "half": 110, "full": 150}[goal.distance]
    result = by_week(made(goal))
    hard = [number for number, found in result.items() if any(one.hard for one in found)]
    runs = [(number, one.minutes) for number, found in result.items() for one in found if one.workout == "run-long"]
    long = [number for number, minutes in runs if minutes >= peak]
    if hard:
        assert min(long) <= min(hard)
    if goal.level != "beginner":
        assert hard


# CAL-20: it never ends, and its longer version only adds weeks
@pytest.mark.parametrize("goal", [OPEN[1], OPEN[-1]], ids=name)
def test_a_plan_without_a_race_day_goes_on(goal: Goal, library: Library, made: Callable[..., Plan]) -> None:
    longer = plan(library, inputs_of(replace(goal, last_week=71))).workouts
    shorter = made(goal).workouts
    keep = max(one.week for one in shorter) - 3
    assert [one for one in longer if one.week <= keep] == [one for one in shorter if one.week <= keep]
    rules, started = without(library, "year_ahead").rules.rules, date(2027, 2, 8)
    ends = [last_week_from(rules, started, started + n * WEEK) for n in range(80)]
    assert all(end - n >= 26 for n, end in enumerate(ends)) and ends[0] == 47 and set(ends) == {47, 59, 71, 83, 95, 107}


# CAL-12: a start with less than the first week goes on from there
def test_a_lower_start_grows_from_there(library: Library) -> None:
    goal = Goal(level="beginner", distance="sprint")
    low = replace(inputs_of(goal), before=week((0, 0, 1, 0), (0, 0, 15, 0), 0, 15))
    weeks = by_week(plan(library, low))
    assert sum(one.minutes for one in weeks[1] if one.sport != "strength") < 85
    assert max(one.minutes for one in weeks[19] if one.sport == "run") > 20


# BIKE-1, BIKE-4
def test_winter_keeps_rides_indoors(library: Library) -> None:
    def months(goal: Goal) -> set[int]:
        a_race = date(2028, 4, 30)
        found: set[int] = set()
        for end in (a_race, A_RACE):
            races = (replace(NORMAL.races[0], day=end),)
            monday = end - timedelta(days=end.weekday()) - 38 * WEEK
            result = plan(library, replace(NORMAL, races=races, today=monday, started=monday, goal=goal))
            found |= {one.day.month for one in result.workouts if one.place == "outdoor" and one.week < 39}
        return found

    assert months(Goal(winter=True)) <= set(range(4, 10))
    assert months(Goal(winter=True, south=True)) <= {10, 11, 12, 1, 2, 3}
    assert months(Goal(south=True)) == months(Goal(winter=True, south=True))
    assert months(Goal(winter=False)) & {11, 12, 1, 2}


# CAL-19
def test_the_distance_follows_the_ride(library: Library) -> None:
    rules = library.rules.rules
    found = {km: distance_of(rules, None if km is None else km * 1000) for km in (None, 18, 20, 40, 45, 80, 90, 180)}
    assert found == {
        None: "half", 18: "sprint", 20: "sprint", 40: "olympic", 45: "olympic", 80: "half", 90: "half", 180: "full",
    }  # fmt: skip


def text(name: str, value: str) -> dict[str, Any]:
    return put({"name": name, "local_date": "2027-02-01", "text": value, "deleted": False}, type="user_stat")


def newest(config: Config) -> PlanVersion:
    with Session(open_engine(config.database, read_only=True)) as session:
        found = session.scalars(select(PlanVersion).order_by(PlanVersion.seq.desc())).first()
        assert found is not None
        return found


# CAL-16, CAL-20: a race is optional, and another goal starts a new plan on the next Monday
def test_what_i_train_for_can_change(planning: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    client, phone = open_phone(planning)
    try:
        for one in everything()[1:]:
            phone.apply(one)
        assert "your A race, or what you train for" in said(planning)
        assert versions(planning) == []
        phone.apply(text("training_for", "none"))
        first = newest(planning)
        assert goal_of(first.inputs_json).kind == "none" and first.started == "2027-02-08"
        assert "the A race" not in said(planning)

        # Before it has begun, it just changes.
        phone.apply(text("level", "beginner"))
        assert (goal_of(newest(planning).inputs_json).carried, newest(planning).started) == (False, "2027-02-08")

        # Later it starts on the next Monday, and what was planned before stays.
        later = TODAY + timedelta(weeks=5)
        monkeypatch.setattr(plans, "home_today", lambda: later)
        phone.apply(put(RACE | {"bike_m": 40_000}, type="race"))
        assert goal_of(newest(planning).inputs_json).kind == "none", "nothing is logged this week yet"
        phone.apply(workout("run", 2400, "2027-03-09"))
        phone.apply(workout("swim", 1800, "2027-03-10"))
        last = newest(planning)
        goal = goal_of(last.inputs_json)
        assert (goal.kind, goal.distance, goal.level, goal.carried) == ("race", "olympic", "beginner", True)
        assert (last.started, last.a_race_date) == ("2027-03-15", "2027-11-07")
        with Session(open_engine(planning.database, read_only=True)) as session:
            days = [one.local_date for one in season(session).workouts]
        assert min(days) < "2027-03-10" < "2027-03-15" <= max(days)
        # A switch that is no other goal keeps the season.
        phone.apply(text("winter", "off"))
        assert (newest(planning).started, goal_of(newest(planning).inputs_json).winter) == ("2027-03-15", False)
    finally:
        client.__exit__(None, None, None)


# CAL-22: the zone comes from the phone, and an unknown one changes nothing
def test_the_time_zone_follows_the_phone(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything(), text("time_zone", "Australia/Sydney"))
        assert str(clock.home()) == "Australia/Sydney"
        assert goal_of(newest(planning).inputs_json).south
        phone.apply(text("time_zone", "Invented/Zone"))
        assert str(clock.home()) == "Australia/Sydney"
    finally:
        clock.set_home(None)
        client.__exit__(None, None, None)


# CAL-19: only the known choices
@pytest.mark.parametrize("name", ["level", "training_for", "winter"])
def test_an_unknown_choice_is_refused(planning: Config, name: str) -> None:
    client, phone = open_phone(planning)
    try:
        assert phone.push(text(name, "invented"))[0]["status"] == "rejected"
    finally:
        client.__exit__(None, None, None)


# CAL-23: a race that is close never speeds anything up, and the app can say how far I get
def test_a_race_that_is_close_is_said(planning: Config) -> None:
    client, phone = open_phone(planning)
    try:
        phone.push(*everything()[1:], put(RACE | {"local_date": "2027-05-02", "bike_m": 180_000}, type="race"))
        with Session(open_engine(planning.database, read_only=True)) as session:
            reach = season(session).reach
        assert reach is not None
        assert (reach.distance, reach.weeks, reach.least_weeks) == ("full", 12, 28)
        assert 0 < reach.ride_min < reach.full_ride_min == 330
        assert 0 < reach.run_min < reach.full_run_min == 150
    finally:
        client.__exit__(None, None, None)
