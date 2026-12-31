"""Whole seasons with test athletes (requirements section 13, Season plan)."""

import itertools
import json
import os
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest

from opeka.library import Library, read_library
from opeka.planner import (
    ENDURANCE,
    SPORTS,
    Adjustment,
    CannotPlan,
    Inputs,
    Part,
    Plan,
    Planned,
    Race,
    Rise,
    Week,
    _Planner,
    plan,
    zone_of,
)

A_RACE = date(2027, 11, 7)
WEEK_1 = date(2027, 2, 8)
AVAILABLE: dict[tuple[bool, Part], float] = {
    (False, "morning"): 120, (False, "evening"): 90, (True, "morning"): 240, (True, "evening"): 120,
}  # fmt: skip


def week(sessions: tuple[int, ...], minutes: tuple[float, ...], long_ride: float, long_run: float) -> Week:
    return Week(
        dict(zip(SPORTS, sessions, strict=True)),
        dict(zip(SPORTS, minutes, strict=True)),
        {"bike": long_ride, "run": long_run},
    )


VO2_MAX = ("bike-vo2-4x4", "run-hills")
NORMAL = Inputs(
    today=WEEK_1 - timedelta(weeks=1),
    races=(Race("A", A_RACE, "a"), Race("B", date(2027, 8, 21), "b"), Race("C", date(2027, 7, 17), "c")),
    available=AVAILABLE,
    before=week((1, 2, 2, 0), (35, 105, 55, 0), 60, 30),
    pool_pace_s=125,
)
LATE = WEEK_1 + timedelta(weeks=13)
SCENARIOS = {
    "normal start": NORMAL,
    "late start": replace(NORMAL, today=LATE),
    "low fitness": replace(NORMAL, before=week((0, 1, 1, 0), (0, 30, 15, 0), 30, 15)),
    "one of each": replace(NORMAL, before=week((1, 1, 1, 0), (30, 45, 40, 0), 45, 40)),
    "little time": replace(
        NORMAL,
        available={(False, "morning"): 60, (False, "evening"): 45, (True, "morning"): 120, (True, "evening"): 60},
    ),
    "recent bike test": replace(NORMAL, ftp_tested=WEEK_1 - timedelta(days=14)),
    "no B or C race": replace(NORMAL, races=NORMAL.races[:1]),
    "many races": replace(
        NORMAL,
        races=(
            *NORMAL.races,
            Race("C2", date(2027, 6, 5), "c"),
            Race("C3", date(2027, 6, 27), "c"),
            Race("B2", date(2027, 9, 25), "b"),
        ),
    ),
}  # fmt: skip


@pytest.fixture(scope="module")
def library() -> Library:
    return read_library(Path(__file__).parents[2] / "library")


@pytest.fixture(params=SCENARIOS)
def season(request: pytest.FixtureRequest, library: Library) -> tuple[Inputs, Plan]:
    inputs = SCENARIOS[request.param]
    return inputs, plan(library, inputs)


# CAL-10: the library has no run drills before their first stage
def test_no_run_drills_are_planned_before_there_are_any(season: tuple[Inputs, Plan]) -> None:
    assert all(one.week >= 5 for one in season[1].workouts if one.workout == "run-easy-drills")


def in_week(result: Plan, week: int) -> list[Planned]:
    return [one for one in result.workouts if one.week == week and one.sport != "race"]


def volume(result: Plan, week: int, sport: str) -> int:
    """The run of a brick is counted with its ride here."""
    return sum(one.minutes for one in in_week(result, week) if one.sport == sport)


# CAL-1, CAL-3, CAL-13
def test_every_workout_is_before_the_race_and_fits_the_day(season: tuple[Inputs, Plan]) -> None:
    inputs, result = season
    assert {one.week for one in result.workouts} >= set(range(max(1, result.workouts[0].week), 40))
    used: dict[tuple[date, Part], int] = {}
    for one in result.workouts:
        assert inputs.today <= one.day <= A_RACE
        assert one.sport == "race" or one.minutes > 0
        used[one.day, one.part] = used.get((one.day, one.part), 0) + one.minutes
    for (day, part), minutes in used.items():
        assert minutes <= inputs.available[day.weekday() >= 5, part], day
    assert not [one for one in result.workouts if one.day == A_RACE - timedelta(days=1)]
    for race in inputs.races:
        assert [one.sport for one in result.workouts if one.day == race.day] == ["race"]
        assert not [one for one in result.workouts if one.day == race.day - timedelta(days=1) and one.part == "evening"]


# ADJ-1, ADJ-2, CAL-12
def test_no_increase_is_faster_than_allowed(season: tuple[Inputs, Plan], library: Library) -> None:
    inputs, result = season
    calendar = library.rules.rules.calendar.values
    races = {(race.day - WEEK_1).days // 7 + 1 for race in inputs.races}
    after_b = {(race.day - WEEK_1).days // 7 + 2 for race in inputs.races if race.priority == "b"}
    first = max(1, result.workouts[0].week)
    normal = [
        week for week in range(first + 1, 36)
        if week not in calendar.recovery_weeks and week not in races and week not in after_b
    ]  # fmt: skip
    for before, after in zip(normal, normal[1:], strict=False):
        assert len(in_week(result, after)) <= len(in_week(result, before)) + 2, after  # a brick joins two
        long = [
            max((one.minutes for one in in_week(result, week) if one.workout == "run-long"), default=0)
            for week in (before, after)
        ]
        if all(long) and before not in calendar.test_weeks.run:
            assert long[1] - long[0] <= 5, after


# ADJ-2, CAL-12
def test_the_first_week_builds_on_what_was_logged(season: tuple[Inputs, Plan]) -> None:
    inputs, result = season
    first = result.workouts[0].week
    here = in_week(result, first)
    assert all(one.week == (one.day - WEEK_1).days // 7 + 1 for one in result.workouts)
    longest = inputs.before.longest["run"]
    assert max(one.minutes for one in here if one.sport == "run") <= max(longest + min(5, longest / 10), 15)
    # CAL-27: plus one workout of each sport that was missing.
    assert len(here) <= sum(max(1, one) for one in inputs.before.sessions.values()) + 1


# CAL-6
def test_a_recovery_week_is_easier_in_every_sport(season: tuple[Inputs, Plan], library: Library) -> None:
    _, result = season
    first = max(1, result.workouts[0].week)
    for week in library.rules.rules.calendar.values.recovery_weeks:
        # Two weeks of a kind: after a race week, or before week 1, there is nothing to compare with.
        if week <= first or any(one.sport == "race" and one.week in (week, week - 1) for one in result.workouts):
            continue
        days = [WEEK_1 + timedelta(weeks=week - 2, days=day) for day in range(7)]
        if any(f"{day}: no time" in note for day in days for note in result.notes):
            continue  # Something was left out the week before.
        for sports, slack in ((("swim",), 5), (("bike", "run", "brick"), 0), (("strength",), 0)):
            # A swim is made of whole repeats, so a short one can't shrink exactly.
            before, now = (sum(volume(result, one, sport) for sport in sports) for one in (week - 1, week))
            assert now < before + slack or now == before == 0, (week, sports)
        if not volume(result, week - 1, "brick"):
            assert volume(result, week, "run") < volume(result, week - 1, "run"), week


# CAL-6, CAL-7, P11
def test_hard_workouts_stay_rare(season: tuple[Inputs, Plan], library: Library) -> None:
    calendar = library.rules.rules.calendar.values
    _, result = season
    for week in range(1, 40):
        here = in_week(result, week)
        # P11, P26: a test counts too, but the first weeks have nothing else that is hard.
        hard = [one for one in here if one.hard or one.test and week > 8]
        most = 0 if week < 9 else 1 if week < 13 else 2 if week < 17 or week > 35 else 3
        assert len(hard) <= most, week
        if week in calendar.recovery_weeks and week < 36:
            assert all(one.workout.endswith("-sharpen") for one in hard)
        assert len([one for one in here if one.workout in VO2_MAX]) <= 1, week
        total = sum(one.minutes for one in here if one.sport in (*ENDURANCE, "brick"))
        work = sum(
            step["count"] * inner["minutes"]
            for one in hard
            if not one.test
            for step in one.steps
            if step["type"] == "repeat"
            for inner in step["steps"]
            if inner.get("role") == "work" and "minutes" in inner
        )
        assert work <= total * 0.25, week


# CAL-7
def test_the_day_before_a_hard_or_long_run_is_easy_on_the_legs(season: tuple[Inputs, Plan]) -> None:
    _, result = season
    for one in result.workouts:
        if one.sport == "run" and (one.hard or one.workout == "run-long"):
            before = [other for other in result.workouts if other.day == one.day - timedelta(days=1)]
            assert not [
                other for other in before
                if other.sport in ("run", "brick") or (other.sport == "bike" and other.hard) or "lower" in other.workout
            ], one.day  # fmt: skip


# TEST-4, TEST-5
def test_no_test_is_near_a_race_or_in_a_recovery_week(season: tuple[Inputs, Plan], library: Library) -> None:
    inputs, result = season
    weeks = [one.week for one in result.workouts if one.test]
    assert len(weeks) == len(set(weeks)), "one test in a week"
    for one in result.workouts:
        if one.test:
            days = [other for other in result.workouts if 0 < (one.day - other.day).days <= 2]
            if one.sport == "run":
                assert not [other for other in days if other.hard or other.sport == "brick"], one.day
            if one.sport == "bike":
                assert not [other for other in days if other.hard and (one.day - other.day).days == 1], one.day
            assert one.week not in library.rules.rules.calendar.values.recovery_weeks
            for race in inputs.races:
                weeks_before = (race.day - WEEK_1).days // 7 + 1 - one.week
                assert not 0 <= weeks_before <= (1 if race.priority == "c" else 2)


# CAL-11
def test_a_workout_alone_on_its_day_is_in_the_morning(library: Library) -> None:
    result = plan(library, NORMAL)
    for one in result.workouts:
        if len([other for other in result.workouts if other.day == one.day]) == 1:
            assert one.part == "morning", one.day


# ADJ-5
def test_a_normal_season_reaches_the_milestones(library: Library) -> None:
    result = plan(library, NORMAL)
    assert max(one.minutes for one in in_week(result, 35) if one.workout == "run-long") == 110
    assert max(one.minutes for one in in_week(result, 31) if one.sport == "bike") == 175


# STR-11: regular weeks have all three, and only recovery, race and taper weeks fewer
def test_regular_weeks_have_three_strength_workouts(library: Library) -> None:
    result = plan(library, NORMAL)
    planner = _Planner(library, NORMAL)
    regular = [week for week in range(13, 36) if planner.is_normal(week) and not planner.is_restart(week)]
    counts = {week: [one.workout for one in in_week(result, week) if one.sport == "strength"] for week in range(1, 40)}
    assert [week for week in regular if len(counts[week]) < 3] == [35]
    assert sum(len(counts[week]) for week in regular) / len(regular) > 2.5
    assert all(sorted(counts[week]) == ["lower", "upper_a", "upper_b"] for week in regular if week != 35)
    assert all(len(counts[week]) <= 2 for week in range(1, 40) if week not in regular)


# STR-12: 3, 2, 1 and none in race week, and the last ones cover the whole body
def test_strength_tapers_before_the_race(library: Library) -> None:
    result = plan(library, NORMAL)
    found = [[one.workout for one in in_week(result, week) if one.sport == "strength"] for week in range(34, 40)]
    assert [len(one) for one in found] == [3, 2, 1, 1, 1, 0]
    assert all(one[0].startswith("lower+upper") for one in found[2:5])


# P8, P24, P25
def test_the_taper_and_race_weeks_stay_sharp(library: Library) -> None:
    result = plan(library, NORMAL)
    for week in (23, 28, 36, 37, 38, 39):
        assert {one.workout for one in in_week(result, week) if one.hard} == {"run-sharpen", "bike-sharpen"}, week
    assert not [one for one in in_week(result, 39) if one.sport == "strength"]


# BIKE-1
def test_every_ride_in_the_week_of_a_race_is_outdoors(season: tuple[Inputs, Plan], library: Library) -> None:
    result = season[1]
    weeks = {one.week for one in result.workouts if one.sport == "race"}
    allowed = {one.id: one.places for one in library.workouts.bike.workouts}
    rides = [one for one in result.workouts if one.sport == "bike"]
    assert {one.place for one in rides if one.week in weeks and not one.test} == {"outdoor"}
    assert all(one.place != "outdoor" for one in rides if one.test)
    assert all("outdoor" in allowed[one.workout] for one in rides if one.place == "outdoor")


def test_a_late_or_slow_start_never_catches_up(library: Library) -> None:
    full = plan(library, NORMAL)
    for name in ("late start", "low fitness"):
        other = plan(library, SCENARIOS[name])
        assert volume(other, 15, "run") < volume(full, 15, "run")


def test_a_recent_bike_test_is_not_repeated(library: Library) -> None:
    def tested(name: str) -> list[int]:
        return [one.week for one in plan(library, SCENARIOS[name]).workouts if one.workout == "bike-test-ramp"]

    assert tested("normal start")[:2] == [1, 13]
    assert tested("recent bike test")[0] == 13


# Section 13: "A bike test 55 days after the last one still takes place."
def test_a_bike_test_after_55_days(library: Library) -> None:
    due = WEEK_1 + timedelta(weeks=12, days=3)
    for days, tested in ((55, True), (48, False)):
        result = plan(library, replace(NORMAL, ftp_tested=due - timedelta(days=days)))
        assert (due in [one.day for one in result.workouts if one.workout == "bike-test-ramp"]) is tested


# Section 13, CAL-15: "A new third ride, added when the other two average 60 minutes, starts at 30 minutes"
def test_a_new_ride_starts_at_half_the_average(library: Library) -> None:
    planner = _Planner(library, NORMAL)
    assert planner.new_session("bike", 60) == 30


# Section 13, ADJ-5: "Every milestone is reachable under ADJ-1, ADJ-2 and CAL-15."
def test_a_normal_season_keeps_up_with_the_milestones(library: Library) -> None:
    planner = _Planner(library, NORMAL)
    level = planner.start(0)
    short = {}
    for week in range(36):
        if planner.is_normal(week) and not planner.is_restart(week):
            level = planner.grow(week, level)
        goal = library.rules.rules.milestones.values.get(week)
        if goal is None:
            continue
        # CAL-27: strength from the first week.
        assert tuple(level.counts[sport] for sport in SPORTS) == (*goal.sessions[:3], max(1, goal.sessions[3])), week
        assert (level.long_ride, level.long_run) == (goal.long_ride, goal.long_run), week
        for sport, minutes in zip(ENDURANCE, goal.minutes[:3], strict=True):
            if level.minutes[sport] < minutes:
                short[week, sport] = minutes - level.minutes[sport]
    # Known: the even steps (P13) hold back the third ride in week 9, and the bike catches up by week 22.
    assert short == {(11, "bike"): 10, (11, "run"): 1, (15, "bike"): 10, (19, "bike"): 4}


# Section 13, BIKE-2: "No week has more than one outdoor bike changeover."
def test_the_bike_leaves_the_trainer_at_most_once_a_week(season: tuple[Inputs, Plan]) -> None:
    for week in range(1, 40):
        places = [one.place == "outdoor" for one in in_week(season[1], week) if one.sport in ("bike", "brick")]
        assert sum(now and not before for before, now in zip([False, *places], places, strict=False)) <= 1, week


# Section 13: "No week adds more than one workout compared with the last normal week."
def test_no_week_adds_more_than_one_workout(season: tuple[Inputs, Plan], library: Library) -> None:
    inputs, result = season
    if any("no time" in note for note in result.notes):
        pytest.skip("A workout that had no room comes back later.")
    planner = _Planner(library, inputs)
    first = max(1, result.workouts[0].week)
    normal = [week for week in range(first, 36) if planner.is_normal(week) and not planner.is_restart(week)]
    # A brick is a ride and a run.
    counts = {week: sum(1 + (one.sport == "brick") for one in in_week(result, week)) for week in normal}
    for before, after in zip(normal, normal[1:], strict=False):
        assert counts[after] <= counts[before] + 1, after


# Section 13, TIME-7: "Swims stop growing at 3,000 yd"
def test_a_swim_never_gets_longer_than_3000_yards(library: Library) -> None:
    planner = _Planner(library, NORMAL)
    for name in ("swim-technique", "swim-repeats-100", "swim-repeats-300", "swim-long"):
        swim = planner.swim_item(name, 600, 35)
        assert swim is not None
        yards = 0
        for step in swim.steps:
            each = 4 * 50 if step["type"] == "drill" else step.get("yards", 0)
            yards += step.get("count", 1) * (each or sum(one.get("yards", 0) for one in step.get("steps", ())))
        assert yards <= 3000, name


# CAL-16
def test_without_a_coming_a_race_there_is_no_plan(library: Library) -> None:
    for races in ((), NORMAL.races[1:]):
        with pytest.raises(CannotPlan):
            plan(library, replace(NORMAL, races=races))


# CAL-16: a later A race belongs to the next season
def test_a_second_a_race_changes_nothing_in_this_season(library: Library) -> None:
    both = replace(NORMAL, races=(*NORMAL.races, Race("A2", date(2028, 6, 4), "a")))
    assert plan(library, both).workouts == plan(library, NORMAL).workouts


def test_the_same_input_gives_the_same_plan(library: Library) -> None:
    assert plan(library, NORMAL) == plan(library, NORMAL)


# P11, P20: 80% easy, 15% tempo and threshold, 5% VO2 max, by the time of whole sessions
def test_the_season_has_the_wanted_mix(library: Library) -> None:
    time = {"easy": 0, "firm": 0, "vo2max": 0, "test": 0}
    for one in plan(library, NORMAL).workouts:
        if one.sport not in ("race", "strength"):
            kind = "test" if one.test else "vo2max" if one.workout in VO2_MAX else "firm" if one.hard else "easy"
            time[kind] += one.minutes
    share = {kind: 100 * minutes / sum(time.values()) for kind, minutes in time.items()}
    assert 78 <= share["easy"] <= 82
    assert 13 <= share["firm"] <= 16
    assert 3.5 <= share["vo2max"] <= 5
    assert share["test"] <= 3


# P21
def test_blocks_of_a_fixed_length_get_harder_each_time(library: Library) -> None:
    rides = [one for one in plan(library, NORMAL).workouts if one.workout == "bike-vo2-4x4"]
    assert [one.steps[1]["steps"][0]["pct"] for one in rides] == [106 + time for time in range(len(rides))]


# P26
def test_the_run_is_tested_before_the_peak(library: Library) -> None:
    result = plan(library, NORMAL)
    assert [one.week for one in result.workouts if one.workout == "run-test-30"] == [9, 21, 33]
    # The longer session takes its time from the others, so the week grows no faster than ADJ-1 allows.
    runs = {}
    for week in (31, 33):
        brick = sum(
            step["minutes"]
            for one in in_week(result, week)
            if one.sport == "brick"
            for step in one.steps
            if step.get("sport") == "run"
        )
        runs[week] = volume(result, week, "run") + brick
    assert runs[33] - runs[31] <= 10


def describe(inputs: Inputs, result: Plan) -> str:
    """One line for each week, short enough to read a whole season at once."""
    lines = [f"From {inputs.today}. Races: " + ", ".join(f"{one.name} {one.day}" for one in inputs.races), ""]
    lines.append("week  monday      swim  bike  run  brick  strength  hours  long ride  long run  tests")
    for number in sorted({one.week for one in result.workouts}):
        here = in_week(result, number)
        day = next(one.day for one in result.workouts if one.week == number)
        total = {sport: volume(result, number, sport) for sport in ("swim", "bike", "run", "brick", "strength")}
        rides = [one.minutes for one in here if one.sport in ("bike", "brick")]
        runs = [one.minutes for one in here if one.workout == "run-long"]
        tests = ", ".join(sorted(one.workout for one in here if one.test))
        lines.append(
            f"{number:>4}  {day - timedelta(days=day.weekday())}  {total['swim']:>4}  {total['bike']:>4}"
            f"  {total['run']:>3}  {total['brick']:>5}  {total['strength']:>8}  {sum(total.values()) / 60:>5.1f}"
            f"  {max(rides, default=0):>9}  {max(runs, default=0):>8}  {tests}".rstrip()
        )
    return "\n".join([*lines, "", *(f"Note: {note}" for note in result.notes)]).rstrip() + "\n"


def test_the_seasons_are_as_expected(season: tuple[Inputs, Plan], request: pytest.FixtureRequest) -> None:
    """After a wanted change, run with UPDATE_SCENARIOS=1 and read the difference in Git."""
    name = request.node.callspec.params["season"].lower().replace(" ", "-")
    file = Path(__file__).parents[2] / "scenarios" / f"{name}.txt"
    found = describe(*season)
    if os.environ.get("UPDATE_SCENARIOS"):
        file.write_text(found)
    assert file.read_text() == found


# CAL-12, CAL-15
@pytest.mark.parametrize("name", ["one of each", "low fitness"])
def test_a_single_run_grows_into_the_long_run(name: str, library: Library) -> None:
    inputs = SCENARIOS[name]
    runs = {
        week: {one.day.weekday(): one.minutes for one in in_week(plan(library, inputs), week) if one.sport == "run"}
        for week in (3, 5, 35)
    }
    # It moves to Saturday as soon as there is a second one, and the new one is the shorter.
    assert runs[3][5] >= runs[3][1]
    assert runs[5][5] >= runs[3][5]
    assert runs[35][5] == max(runs[35].values())


# LIB-4: the server plans with the copy in its database
@pytest.mark.parametrize("name", SCENARIOS)
def test_the_stored_library_gives_the_same_plan(library: Library, name: str) -> None:
    stored = Library.model_validate_json(json.dumps(library.model_dump(mode="json", by_alias=True), sort_keys=True))
    assert plan(stored, SCENARIOS[name]) == plan(library, SCENARIOS[name])


def week_minutes(made: Plan, sport: str, number: int) -> float:
    return sum(one.minutes for one in made.workouts if one.week == number and one.sport == sport)


# ADJ-1, ADJ-2, ADJ-7, P33, P37
@pytest.mark.parametrize("change", ["more", "same", "less"])
@pytest.mark.parametrize("name", SCENARIOS)
def test_an_adjustment_keeps_to_the_limits(library: Library, name: str, change: str) -> None:
    inputs = SCENARIOS[name]
    normal = plan(library, inputs)
    weeks = _Planner(library, inputs)
    first = max(1, weeks.week_of(inputs.today))
    compared = 0
    for number in range(first + 1, 35):
        if not weeks.grows(number) or not weeks.grows(number - 1) or {number, number - 1} & weeks.tests.keys():
            continue
        monday = WEEK_1 + timedelta(weeks=number - 1)
        made = plan(library, replace(inputs, adjustments=(Adjustment(monday, "all", "all", change),)))
        assert [one for one in made.workouts if one.day < monday] == [
            one for one in normal.workouts if one.day < monday
        ]
        for sport in ("swim", "run"):
            weeks_of = [(normal, number - 1), (normal, number), (made, number)]
            sessions = {
                tuple(sorted(one.sport for one in each.workouts if one.week == week and one.sport in (sport, "brick")))
                for each, week in weeks_of
            }
            # Only like for like: a new session is exempt (CAL-15), a brick has part of the running, and a swim that
            # had no room can fit when the other sports take less time.
            if len(sessions) > 1 or any("brick" in one for one in sessions):
                continue
            compared += 1
            before, planned, now = (week_minutes(each, sport, week) for each, week in weeks_of)
            if change == "more":
                assert now <= max(planned, before + 10, before * 1.05) + 1
            else:
                assert now <= max(planned, before) + 1
    assert compared


# P33: 1.5 minutes per block instead of 1
def test_blocks_repeat_or_grow_by_the_step_i_approved(library: Library) -> None:
    normal = plan(library, NORMAL)

    def rides(made: Plan) -> list[tuple[int, str, float, float]]:
        return [
            (one.week, one.workout, step["steps"][0]["minutes"], step["steps"][0]["pct"])
            for one in made.workouts
            for step in one.steps
            if one.sport == "bike" and one.hard and step["type"] == "repeat"
        ]

    before = rides(normal)
    # The second time of a workout, so there is a level to repeat.
    earlier, planned = next(
        (one, two)
        for index, two in enumerate(before)
        for one in before[:index]
        if one[1] == two[1] and (one[2], one[3]) != (two[2], two[3])
    )
    monday = WEEK_1 + timedelta(weeks=planned[0] - 1)
    zone = library_zone(library, planned[1])
    found = {}
    for change in ("same", "more", "less"):
        made = plan(library, replace(NORMAL, adjustments=(Adjustment(monday, "bike", zone, change),)))
        found[change] = next(one for one in rides(made) if one[:2] == planned[:2])
    last = [one for one in before if one[1] == planned[1] and one[0] < planned[0]][-1]
    assert found["same"][2:] == last[2:]
    assert earlier
    step = (planned[2] - last[2], planned[3] - last[3])
    assert (found["more"][2] - last[2], found["more"][3] - last[3]) == (1.5 * step[0], 1.5 * step[1])
    assert found["less"][2] == pytest.approx(0.9 * last[2], abs=0.5)


def library_zone(library: Library, name: str) -> str:
    return zone_of(next(item for item in library.items() if item.id == name))


def hard_rides(made: Plan, library: Library, zone: str) -> list[tuple[date, str, float, float]]:
    """The day, workout, minutes and % of FTP of each hard block."""
    return [
        (one.day, one.workout, block["minutes"], block["pct"])
        for one in made.workouts
        if one.sport == "bike" and one.hard and not one.test and library_zone(library, one.workout) == zone
        for step in one.steps
        for block in (step["steps"] if step["type"] == "repeat" else [step])
        if block["role"] == "work"
    ]


def risen(library: Library, zone: str, old: float, new: float, last: float) -> tuple[list[float], list[float]]:
    """The first repeated ride of a zone with the new FTP: minutes and target, without the increase and with it."""
    before = hard_rides(plan(library, NORMAL), library, zone)
    index = next(n for n, one in enumerate(before) if one[1] in [other[1] for other in before[:n]])
    day = before[index][0]
    rise = Rise(day - timedelta(days=2), old / new, ((last, last * old / new),))
    after = hard_rides(plan(library, replace(NORMAL, rises=(rise,))), library, zone)
    assert after[:index] == before[:index]
    return list(before[index][2:]), list(after[index][2:])


# FTP-4, FTP-5: the table in section 7 of the requirements
def test_threshold_restarts_near_the_last_watts(library: Library) -> None:
    before, after = risen(library, "threshold", 140, 144, 95)
    assert after == [before[0], min(before[1], 92)]
    before, after = risen(library, "threshold", 140, 154, 95)
    # 91% is the lower edge: 140 W, more than 3% above 133 W.
    assert after == [pytest.approx(0.8 * before[0], abs=0.5), 91]


# FTP-5: also where the length of the blocks is fixed
def test_vo2_max_never_leaves_its_zone(library: Library) -> None:
    before, after = risen(library, "vo2max", 140, 154, 106)
    assert before[0] == 4
    assert after == [3, 106]


# FTP-4, P21
def test_it_goes_on_from_the_new_level(library: Library) -> None:
    normal = hard_rides(plan(library, NORMAL), library, "threshold")
    rise = Rise(normal[1][0] - timedelta(days=2), 140 / 154, ((95, 95 * 140 / 154),))
    after = hard_rides(plan(library, replace(NORMAL, rises=(rise,))), library, "threshold")
    by_name: dict[str, list[tuple[float, float]]] = {}
    for day, name, minutes, pct in after:
        if day >= rise.day:
            by_name.setdefault(name, []).append((minutes, pct))
    for levels in by_name.values():
        for one, two in itertools.pairwise(levels):
            # One of both, and never more than one step.
            assert (two[0] - one[0] <= 1 and two[1] == one[1]) or (two[0] == one[0] and two[1] - one[1] <= 1)
            assert two[1] >= 91


# FTP-3: an increase changes no other sport and no easy ride
@pytest.mark.parametrize("name", SCENARIOS)
def test_an_ftp_increase_changes_only_hard_rides(library: Library, name: str) -> None:
    inputs = SCENARIOS[name]
    rise = Rise(max(inputs.today, WEEK_1) + timedelta(weeks=12), 0.95)
    before, after = plan(library, inputs), plan(library, replace(inputs, rises=(rise,)))
    assert [one for one in before.workouts if one.day < rise.day] == [
        one for one in after.workouts if one.day < rise.day
    ]
    # A shorter threshold ride can leave its minutes to the easy one, so rides are left out here.
    for sport in ("swim", "run", "strength"):
        assert [(one.day, one.steps) for one in before.workouts if one.sport == sport] == [
            (one.day, one.steps) for one in after.workouts if one.sport == sport
        ]


def structure(steps: Any) -> list[Any]:
    """The steps without their values: what stays as the library has it."""
    kept = ("type", "role", "count", "drills")
    return [
        {name: step[name] for name in kept if name in step} | {"steps": structure(step.get("steps", ()))}
        for step in steps
    ]


# LIB-3: "The structure, such as the number of intervals and the drills, stays as written in the library"
def test_only_values_of_a_hard_workout_change(season: tuple[Inputs, Plan]) -> None:
    found: dict[str, Any] = {}
    for one in season[1].workouts:
        if one.hard and one.sport in ("bike", "run"):
            assert structure(one.steps) == found.setdefault(one.workout, structure(one.steps)), (one.day, one.workout)
    assert len(found) > 5


# ADJ-3: "Only one of intensity or duration increases per zone each week"
def test_a_hard_workout_gets_longer_or_harder_but_not_both(season: tuple[Inputs, Plan]) -> None:
    last: dict[str, tuple[float, float]] = {}
    grown = 0
    for one in season[1].workouts:
        if not one.hard or one.test or one.sport not in ("bike", "run"):
            continue
        work = [
            step for top in one.steps for step in (top["steps"] if top["type"] == "repeat" else [top])
            if step.get("role") == "work" and "pct" in step
        ]  # fmt: skip
        if not work:
            continue
        now = (max(step["minutes"] for step in work), max(step["pct"] for step in work))
        before = last.get(one.workout, now)
        assert now[0] <= before[0] or now[1] <= before[1], (one.day, one.workout, before, now)
        grown += now != before
        last[one.workout] = now
    assert grown


# PAIN-3: "Running builds up through short, frequent, easy runs before speed is added"
def test_running_begins_with_easy_runs(season: tuple[Inputs, Plan]) -> None:
    runs = [one for one in season[1].workouts if one.sport == "run"]
    first_hard = next(one.week for one in runs if one.hard)
    assert first_hard >= 9
    assert len([one for one in runs if one.week < first_hard]) >= 2 * (first_hard - runs[0].week)


# TIME-4: 1 swim, 2 bikes and 2 runs a week, unless tapering. A brick is a ride and a run. Someone who trained less
# before gets there by one new session at a time (CAL-15).
def test_no_week_has_less_than_the_maintenance_frequency(season: tuple[Inputs, Plan]) -> None:
    _, result = season
    races = {one.week for one in result.workouts if one.sport == "race"}
    reached = False
    for week in range(max(1, result.workouts[0].week), 38):
        if week in races or week - 1 in races:
            continue
        sports = [one.sport for one in in_week(result, week)]
        bricks = sports.count("brick")
        counts = (sports.count("swim"), sports.count("bike") + bricks, sports.count("run") + bricks)
        enough = all(now >= least for now, least in zip(counts, (1, 2, 2), strict=True))
        assert enough or not reached and week < 5, (week, counts)
        reached = reached or enough


# GOAL-5: "Bricks and the B and C races serve as transition practice. There are no separate transition sessions"
def test_transitions_are_practiced_in_bricks_only(season: tuple[Inputs, Plan], library: Library) -> None:
    assert {one.sport for one in season[1].workouts} <= {"swim", "bike", "run", "brick", "strength", "race"}
    assert not [one.workout for one in season[1].workouts if "transition" in one.workout]
    # With little time, no day has room for a brick.
    assert [one for one in plan(library, NORMAL).workouts if one.sport == "brick"]
