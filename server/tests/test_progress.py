"""Notable workouts, stalls, weight, race targets and the monthly review."""

import json
from datetime import date, timedelta
from typing import Any

import pytest
import yaml
from conftest import EXERCISE, INJURY, SWIM, edit, put
from test_estimate import COURSE
from test_plans import REAL, stat
from test_reviews import START, WEEK, Season
from test_reviews import season as season  # noqa: PLC0414

from opeka.progress import improvement, strength_scores
from opeka.records import ExerciseDone
from opeka.strength import WeekDone

DAY = timedelta(days=1)


def weigh(season: Season, first: date, end: date, start: float, weekly_percent: float) -> None:
    """A reading every day."""
    changes = []
    day = first
    while day < end:
        weight = start * (1 + weekly_percent / 100 * (day - first).days / 7)
        fields = {"local_date": day.isoformat(), "weight": round(weight, 2), "weight_unit": "lb", "deleted": False}
        changes.append(put(fields, type="body_weight"))
        day += DAY
    season.phone.push(*changes)


def phase(season: Season, kind: str, first: date, end: date, **more: Any) -> dict[str, Any]:
    made = put(
        {"kind": kind, "start_date": first.isoformat(), "end_date": end.isoformat(), "deleted": False, **more},
        type="weight_phase",
    )
    season.phone.apply(made)
    return made


def phases(season: Season) -> list[tuple[str, str, str]]:
    return sorted(
        (one["start_date"], one["end_date"], one["kind"])
        for one in season.phone.pull().values()
        if "end_date" in one and one.get("kind") in ("gain", "hold", "cut") and not one["deleted"]
    )


# --- REV-8, RPE-6 ---


def test_the_review_lists_notable_workouts(season: Season) -> None:
    while len(season.planned(season.today, "run")) < 2:
        season.train(season.today + WEEK)
    monday = season.today
    planned = season.planned(monday)
    rides = [one for one in planned if one["sport"] == "indoor_bike"]
    runs = [one for one in planned if one["sport"] == "run"]
    skipped = max(runs, key=lambda one: one["local_date"])
    for one in planned:
        if one["sport"] == "strength" or one is skipped:
            continue
        values = {"plan_id": one["id"], "plan_json": json.dumps(one), "sport": one["sport"], "rpe": 3}
        values |= {"local_date": one["local_date"], "duration_s": one["minutes"] * 60}
        if one is runs[0]:
            values |= {"rpe": 9, "rpe_reason": "weather"}
        if one is rides[-1]:
            values |= {"status": "partial", "end_reason": "time", "duration_s": 600}
        season.phone.apply(put(SWIM | values))
    season.go(monday + WEEK)
    texts = {(one["day"], one["text"]) for one in season.reviews()[0]["notable"]}
    assert (runs[0]["local_date"], "Not done.") not in texts
    assert any(day == runs[0]["local_date"] and "RPE 9" in text and "weather" in text for day, text in texts)
    assert (rides[-1]["local_date"], "Cut short after 10 min. Your reason: time.") in texts
    assert (skipped["local_date"], "Not done.") in texts


def test_a_week_as_planned_lists_only_a_test(season: Season) -> None:
    season.train(START + 4 * WEEK)
    assert all(one["notable"] == [] for one in season.reviews())
    [test] = [one for one in season.planned(season.today) if one.get("test")]
    season.do(season.today)
    season.phone.apply(stat("threshold_swim_pace_s_per_100yd", 125, test["local_date"]))
    season.go(season.today + WEEK)
    [note] = season.reviews()[0]["notable"]
    assert (note["day"], note["text"]) == (test["local_date"], "Test result: threshold pace 2:05 per 100 yd.")


def test_a_removed_workout_was_not_missed(season: Season) -> None:
    run = max((one for one in season.planned(START) if one["sport"] == "run"), key=lambda one: one["local_date"])
    change = {"name": "Test workout", "local_date": None, "part": None, "removed": True, "deleted": False}
    season.phone.apply(put(change, record_id=run["id"], type="plan_change"))
    season.go(START + WEEK)
    assert run["local_date"] not in {one["day"] for one in season.reviews()[0]["notable"]}


def test_a_race_is_notable_with_its_time(season: Season) -> None:
    times = {"swim_s": 600, "t1_s": 60, "bike_s": 2400, "t2_s": 60, "run_s": 1500}
    race = {"name": "Test sprint", "local_date": "2027-02-13", "priority": "c", "deleted": False, **times}
    season.phone.apply(put(race, type="race"))
    season.go(START + WEEK)
    assert {"day": "2027-02-13", "name": "Test sprint", "text": "Race time: 1:17:00."} in season.reviews()[0]["notable"]


# --- STR-18, the same example as in StrengthScoreTest.kt ---


def lifted(weight: float, reps: int = 10) -> tuple[ExerciseDone, ...]:
    sets = [{"reps": reps, "weight": weight, "done": True}]
    values = {"exercise_id": EXERCISE_ID, "name": "Bench press", "kind": "weight", "per_side": False, "target_sets": 1}
    return (ExerciseDone.model_validate(values | {"weight_unit": "lb", "sets": sets}),)


EXERCISE_ID = "019b0000-0000-7000-8000-000000000001"


def test_the_strength_score_counts_from_the_third_week() -> None:
    weights = [50, 100, 102, 104.04]
    weeks = [WeekDone(START + n * WEEK, True, ((START + n * WEEK, lifted(one)),)) for n, one in enumerate(weights)]
    scores = [score for _, score in strength_scores(weeks)]
    assert scores == pytest.approx([100, 102, 104.04])
    # A recovery week is left out.
    easy = WeekDone(START + 4 * WEEK, False, ((START + 4 * WEEK, lifted(50)),))
    assert strength_scores([*weeks, easy]) == strength_scores(weeks)


def test_an_improvement_needs_enough_on_both_sides() -> None:
    def of(later: list[float], earlier: list[float]) -> float | None:
        return improvement(later, earlier, lambda one, other: abs(one - other) < 50, lambda one: float(one), 3)

    assert of([102, 102, 102], [100, 100, 100]) == pytest.approx(2)
    assert of([102, 102], [100, 100, 100]) is None
    assert of([102, 102, 102], [100, 100]) is None
    assert of([102, 102, 102], [300, 300, 300]) is None


# --- PROG-4 to PROG-6 ---


def seven_weeks(season: Season, later_hr: int, later_swim_m: float) -> None:
    """Weeks 1 to 7: the runs and swims of weeks 5 to 7 against those of weeks 1 to 3. Week 4 is easier."""
    while season.today < START + 7 * WEEK:
        is_later = season.today >= START + 4 * WEEK
        for one in season.planned(season.today):
            if one["sport"] == "strength":
                continue
            length = one["minutes"] * 60
            values = {"plan_id": one["id"], "plan_json": json.dumps(one), "sport": one["sport"], "rpe": 3}
            values |= {"local_date": one["local_date"], "duration_s": length}
            if one["sport"] == "run":
                values |= {"distance_m": length / 700 * 1609.344, "avg_hr": later_hr if is_later else 140}
            if one["sport"] == "swim":
                values |= {"distance_m": length / 1800 * (later_swim_m if is_later else 1000)}
            season.phone.apply(put(SWIM | values))
        season.go(season.today + WEEK)


def test_two_flat_measures_are_a_stall_that_only_asks(season: Season) -> None:
    seven_weeks(season, 140, 1000)
    newest, *earlier = season.reviews()
    plan = season.phone.get("/plan").json()["workouts"]
    assert newest["stall"] == {"flat": ["Heart rate in easy runs", "Swim pace"], "causes": None}
    assert all(one["stall"] is None for one in earlier)
    path = f"/reviews/{newest['id']}/stall"
    answered = season.phone.post(path, {"causes": ["stress", "sleep"]}).json()[0]
    assert answered["stall"]["causes"] == ["sleep", "stress"]
    assert season.phone.get("/plan").json()["workouts"] == plan
    assert season.reviews()[0]["stall"]["causes"] == ["sleep", "stress"]
    assert season.phone.post(path, {"causes": None}).json()[0]["stall"]["causes"] is None
    assert season.phone.post(path, {"causes": ["test"]}).status_code == 422
    assert season.phone.post(f"/reviews/{earlier[0]['id']}/stall", {"causes": []}).status_code == 404


def test_one_flat_measure_is_no_stall(season: Season) -> None:
    seven_weeks(season, 135, 1000)
    assert season.reviews()[0]["stall"] is None


# PROG-5
def test_an_injury_explains_a_stall(season: Season) -> None:
    injury = INJURY | {"start_date": (START + 5 * WEEK).isoformat(), "severity": 5, "location": "shoulder"}
    season.phone.apply(put(injury, type="injury_illness"))
    seven_weeks(season, 140, 1000)
    assert season.reviews()[0]["stall"] is None


# --- WT-5, WT-8 ---


def test_eating_advice_only_when_the_trend_is_off(season: Season) -> None:
    phase(season, "gain", START - 4 * WEEK, START + 20 * WEEK)
    monday = START + WEEK
    weigh(season, monday - 4 * WEEK, monday, 150, 0.5)
    season.go(monday)
    assert season.reviews()[0]["weight"] is None
    weigh(season, monday - 4 * WEEK, monday, 150, 1.2)
    advice = season.reviews()[0]["weight"]
    assert advice["trend"] == "+1.2% a week"
    assert advice["aim"] == "up to +0.5% a week"
    assert advice["text"] == "You are gaining faster than planned. Eat a little less."


def test_a_hold_that_loses_weight_asks_for_more_food(season: Season) -> None:
    phase(season, "hold", START - 4 * WEEK, START + 20 * WEEK)
    monday = START + WEEK
    weigh(season, monday - 4 * WEEK, monday, 150, -0.6)
    season.go(monday)
    advice = season.reviews()[0]["weight"]
    assert (advice["trend"], advice["aim"]) == ("−0.6% a week", "no change")
    assert advice["text"].endswith("Eat a little more.")


def test_a_gain_is_offered_and_only_starts_with_my_answer(season: Season) -> None:
    monday = START + WEEK
    weigh(season, monday - 2 * WEEK, monday, 150, 0)
    season.go(monday)
    assert "Weight phase" not in season.items()  # too little data
    weigh(season, monday - 5 * WEEK, monday - 2 * WEEK, 150, 0)
    item = season.items()["Weight phase"]
    assert (item["change"], item["label"], item["before"]) == ("value", "● New weight phase", "No phase")
    assert item["after"].startswith("Gain until ")
    assert phases(season) == []
    plan = season.phone.get("/plan").json()["workouts"]
    assert season.answer("Weight phase", "approve").status_code == 200
    [(first, _, kind)] = phases(season)
    assert (first, kind) == (monday.isoformat(), "gain")
    assert season.items()["Weight phase"]["status"] == "approved"
    assert season.phone.get("/plan").json()["workouts"] == plan
    assert season.answer("Weight phase", "none").status_code == 200
    assert phases(season) == []
    season.go(monday + DAY)
    assert season.items()["Weight phase"]["status"] == "not_applied"
    assert phases(season) == []


def test_a_rejected_phase_is_not_offered_again_right_away(season: Season) -> None:
    monday = START + WEEK
    weigh(season, monday - 5 * WEEK, monday + 6 * WEEK, 150, 0)
    season.do(START)
    season.go(monday)
    assert season.answer("Weight phase", "reject").status_code == 200
    season.train(monday + 3 * WEEK)
    assert "Weight phase" not in season.items()
    season.train(monday + 4 * WEEK)
    assert "Weight phase" in season.items()


def cut_season(season: Season, waist: list[float]) -> None:
    """Ten weeks of a gain, with a waist reading every Monday."""
    monday = START + 10 * WEEK
    phase(season, "gain", START - WEEK, START + 27 * WEEK)
    weigh(season, START - WEEK, monday, 150, 0.4)
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    while season.today < monday:
        season.do(season.today)
        season.lift(lift, season.today, 6)  # a near miss, so the weight stays
        season.go(season.today + WEEK)
    for number, value in enumerate(waist):
        day = monday - (len(waist) - 1 - number) * WEEK
        season.phone.apply(stat("waist_m", value, day.isoformat()))


def test_a_cut_needs_a_waist_that_grew(season: Season) -> None:
    cut_season(season, [0.80, 0.80, 0.805, 0.81, 0.81, 0.815, 0.815, 0.82, 0.82])
    before = phases(season)
    item = season.items()["Weight phase"]
    assert (item["before"], item["after"]) == ("Gain", "Cut for 6 weeks, at most 0.5% a week")
    assert "2.5% in 8 weeks" in item["reason"]
    assert season.answer("Weight phase", "approve").status_code == 200
    today = season.today
    assert phases(season) == [
        (before[0][0], (today - DAY).isoformat(), "gain"),
        (today.isoformat(), (today + 6 * WEEK - DAY).isoformat(), "cut"),
    ]
    # Reviewing again changes nothing, and undoing it restores the previous phase.
    assert season.items()["Weight phase"]["status"] == "approved"
    assert season.answer("Weight phase", "reject").status_code == 200
    assert phases(season) == before


@pytest.mark.parametrize("waist", [[0.80, 0.805, 0.805], [0.80, 0.80, 0.80, 0.80, 0.80, 0.80, 0.81, 0.81, 0.81]])
def test_no_cut_with_few_readings_or_little_growth(season: Season, waist: list[float]) -> None:
    cut_season(season, waist)
    assert "Weight phase" not in season.items()


# --- GOAL-1, GOAL-6, GOAL-7 ---


def seconds_of(text: str) -> int:
    hours, minutes, seconds = map(int, text.split(":"))
    return 3600 * hours + 60 * minutes + seconds


def test_a_race_target_moves_only_with_a_second_value(season: Season) -> None:
    course = {"swim_m": 1931.2, "bike_m": 90123.0, "run_m": 21082.0, "climb_m": 300.0}
    race = next(key for key, one in season.phone.pull().items() if one.get("priority") == "a")
    base = season.phone.pull()[race]["revision_id"]
    season.phone.apply({**put(course, race, base, type="race"), "action": "edit"})
    season.phone.push(stat("target_bike_s", 14400), stat("ftp", 100, (START + DAY).isoformat()))
    weigh(season, START, START + 6 * WEEK, 150, 0)
    season.train(START + 5 * WEEK)
    assert all(one["targets"] == [] for one in season.reviews())
    season.phone.apply(stat("ftp", 104, (season.today + DAY).isoformat()))
    season.do(season.today)
    plan = season.phone.get("/plan").json()["workouts"]
    season.go(season.today + WEEK)
    [target] = season.reviews()[0]["targets"]
    assert (target["title"], target["before"]) == ("Race target, bike", "4:00:00")
    assert "from 100 W to 104 W" in target["reason"]
    saved = [one for one in season.phone.pull().values() if one.get("name") == "target_bike_s"]
    assert len(saved) == 2
    # GOAL-2: at most 5% faster than today's estimate.
    now = season.phone.get("/estimate").json()["parts"]["bike"]["expected_s"]
    assert {one["value"] for one in saved} == {14400, seconds_of(target["after"])}
    assert 0.95 * now - 60 <= seconds_of(target["after"]) <= now + 60
    assert "Race target, bike" not in season.items()  # it asks nothing
    after = {one["id"]: one["minutes"] for one in season.phone.get("/plan").json()["workouts"]}
    assert all(after.get(one["id"], one["minutes"]) == one["minutes"] for one in plan)
    # It stays the same when the review is made again, and on the next Monday.
    assert season.reviews()[0]["targets"] == [target]
    season.do(season.today)
    season.go(season.today + WEEK)
    assert season.reviews()[0]["targets"] == []


# --- The monthly review: REV-6, REV-10 to REV-14, P47 ---


def _months(season: Season) -> list[dict[str, Any]]:
    season.reviews()
    found: list[dict[str, Any]] = season.phone.get("/monthly-reviews").json()
    return found


def _recovery(season: Season, number: int = 0) -> date:
    """The Monday after the planned recovery week with this number, counting from 0."""
    calendar = yaml.safe_load((REAL / "rules.yaml").read_text())
    weeks = next(one for one in calendar["rules"] if one["id"] == "CALENDAR")["values"]["recovery_weeks"]
    first = min(date.fromisoformat(one["local_date"]) for one in season.phone.get("/plan").json()["workouts"])
    week = next(one["week"] for one in season.phone.get("/plan").json()["workouts"])
    left = [one for one in weeks if one >= week]
    monday: date = first - timedelta(days=first.weekday())
    return monday + int(left[number] - week + 1) * WEEK


def _compared(month: dict[str, Any], name: str) -> dict[str, str]:
    metric = next(one for one in month["metrics"] if one["name"] == name)
    return {one["name"]: one["value"] for one in metric["compared"]}


def _section(month: dict[str, Any], start: str) -> dict[str, Any]:
    found: dict[str, Any] = next(one for one in month["patterns"] if one["title"].startswith(start))
    return found


# REV-6, REV-9
def test_a_monthly_review_comes_after_each_planned_recovery_week(season: Season) -> None:
    first, second = _recovery(season), _recovery(season, 1)
    assert second - first == 4 * WEEK
    season.train(first - WEEK)
    assert _months(season) == []
    season.do(season.today)
    season.go(first - DAY)
    assert _months(season) == []
    season.go(first)
    assert [one["until"] for one in _months(season)] == [first.isoformat()]
    assert season.reviews()[0]["monday"] == first.isoformat()
    season.train(second)
    assert [one["until"] for one in _months(season)] == [second.isoformat(), first.isoformat()]


# REV-6: apps from before Opeka 0.1.0 only know a month
def test_an_older_app_can_still_read_it(season: Season) -> None:
    first = _recovery(season)
    season.train(first)
    [month] = _months(season)
    assert month["month"] == f"{first - DAY:%Y-%m}"
    assert isinstance(month["done_percent"], int)
    assert all(set(one) == {"title", "facts", "notes"} for one in month["sections"])


# P47
def test_the_monthly_review_follows_late_logs_for_a_week(season: Season) -> None:
    first = _recovery(season)
    season.train(first)
    before = _months(season)[0]["training"][0]["sports"][0]
    late = SWIM | {"local_date": (first - 3 * DAY).isoformat(), "duration_s": 1800}
    season.phone.apply(put(late))
    after = _months(season)[0]["training"][0]["sports"][0]
    assert (after["sport"], after["done"], after["done_s"]) == ("swim", before["done"] + 1, before["done_s"] + 1800)
    season.go(first + WEEK)
    kept = _months(season)
    season.phone.apply(put(late))
    assert _months(season) == kept


# REV-10
def test_performance_compares_normal_weeks_and_says_what_is_missing(season: Season) -> None:
    first, second = _recovery(season), _recovery(season, 1)
    season.train(first)
    earlier = _months(season)[0]
    assert _compared(earlier, "FTP")["12 weeks ago"] == "Too little history"
    assert earlier["race"] is None or earlier["race"]["metrics"]
    # In a recovery week, so it counts only from the next normal week on.
    season.phone.apply(stat("ftp", 104, (second - 2 * DAY).isoformat()))
    season.phone.apply(stat("ftp", 102, (first + 2 * DAY).isoformat()))
    season.train(second)
    month = _months(season)[0]
    ftp = next(one for one in month["metrics"] if one["name"] == "FTP")
    assert ftp["value"] == "102 W"
    assert _compared(month, "FTP")["4 weeks ago"] == "100 W, now 2% better"
    assert _compared(month, "FTP")["Season start"] == "100 W, now 2% better"
    days = [one[0] for one in ftp["points"]]
    # Neither recovery week is in the trend.
    assert (first - DAY).isoformat() not in days and (second - DAY).isoformat() not in days
    assert days == sorted(days) and ftp["points"][-1] == [(second - WEEK - DAY).isoformat(), 102]


# REV-10, P38
def test_heart_rate_is_compared_at_a_similar_pace(season: Season) -> None:
    second = _recovery(season, 1)
    changes = []
    day = START
    while day < second:
        heart = 150 if day < second - 4 * WEEK else 141
        run = {"sport": "run", "local_date": day.isoformat(), "duration_s": 3000, "distance_m": 6437, "avg_hr": heart}
        changes.append(put(SWIM | run | {"rpe": 3, "plan_json": json.dumps({"rpe": 3})}))
        day += WEEK
    season.go(second)
    season.phone.push(*changes)
    month = _months(season)[0]
    assert _compared(month, "Heart rate at a similar run pace")["4 weeks ago"] == "Now 6.4% better"
    assert _compared(month, "Heart rate at a similar run pace")["12 weeks ago"] == "Too little history"
    assert {"name": "Biggest gain", "value": "Heart rate at a similar run pace, 6.4% better than 4 weeks ago"} in month[
        "findings"
    ]


# REV-11
def test_training_counts_planned_and_completed_sessions(season: Season) -> None:
    first, second = _recovery(season), _recovery(season, 1)
    season.train(first)
    assert [one["weeks"] for one in _months(season)[0]["training"]] == [4]
    planned = [one for week in range(4) for one in season.planned(first + week * WEEK)]
    season.go(first)
    done = [one for one in planned if one["sport"] == "swim"][1:]
    for one in done:
        fields = {"plan_id": one["id"], "local_date": one["local_date"], "duration_s": one["minutes"] * 60}
        season.phone.apply(put(SWIM | fields))
    season.go(second)
    short, long = _months(season)[0]["training"]
    assert (short["weeks"], long["weeks"]) == (4, 12)
    swim = next(one for one in short["sports"] if one["sport"] == "swim")
    assert (swim["planned"], swim["done"]) == (len(done) + 1, len(done))
    assert short["text"] is not None and short["text"].endswith("than planned.")
    assert swim["done_s"] == sum(one["minutes"] * 60 for one in done)
    assert next(one for one in long["sports"] if one["sport"] == "swim")["planned"] > swim["planned"]


# REV-10, REV-11: chosen in Settings
def test_the_weeks_to_compare_can_be_changed(season: Season) -> None:
    second = _recovery(season, 1)
    season.phone.apply(stat("review_weeks_short", 8, START.isoformat()))
    season.phone.apply(stat("review_weeks_long", 16, START.isoformat()))
    season.train(second)
    assert list(_compared(_months(season)[0], "FTP")) == ["8 weeks ago", "16 weeks ago", "Season start"]
    # The shorter one can't be the longer one. Then both are as usual.
    season.phone.apply(stat("review_weeks_long", 4, second.isoformat()))
    assert list(_compared(_months(season)[0], "FTP")) == ["4 weeks ago", "12 weeks ago", "Season start"]


# REV-12
def test_the_race_outlook_shows_how_far_the_goal_is(season: Season) -> None:
    second = _recovery(season, 1)
    entered = {"goal_time_s": 18_000, "target_swim_s": 2400, "target_bike_s": 10_800, "target_run_s": 7200}
    for name, value in (entered | {"target_transitions_s": 600}).items():
        season.phone.apply(stat(name, value, START.isoformat()))
    weigh(season, START - WEEK, second, 150, 0)
    race = next(key for key, one in season.phone.pull().items() if one.get("priority") == "a")
    # The race of this season has no distances yet.
    season.phone.apply(edit(race, None, **COURSE) | {"type": "race"})
    season.phone.apply(stat("ftp", 110, (second - 2 * WEEK).isoformat()))
    season.train(second)
    outlook = _months(season)[0]["race"]
    assert outlook is not None
    assert outlook["goal_s"] == 18_000
    assert outlook["text"][0].startswith("Your goal is 5:00:00. The estimate is ")
    assert outlook["text"][1] == "Your targets add up to 5:50:00, which is 50 min slower than that."
    assert outlook["text"][2].startswith("The bike moved the estimate most: it is ")
    assert [one["name"] for one in outlook["metrics"]][:2] == ["Finish time", "Swim target"]
    assert " to " in outlook["metrics"][0]["value"]


# REV-13
def test_patterns_count_reasons_and_keep_my_notes(season: Season) -> None:
    second = _recovery(season, 1)
    note = "Left shoe rubbed;  stopped at the bridge."
    day = (second - 10 * DAY).isoformat()
    cut = SWIM | {"local_date": day, "status": "partial", "end_reason": "time"}
    season.train(second)
    season.phone.push(put(cut | {"notes": note}), put(cut), put(cut | {"end_reason": "too_hard"}))
    started = (second - 9 * DAY).isoformat()
    knee = INJURY | {"start_date": started, "location": "knee", "side": "left", "severity": 2}
    season.phone.apply(put(knee, type="injury_illness"))
    month = _months(season)[0]
    assert {"name": "Cut short", "value": "time 2, too hard 1"} in _section(month, "Why sessions")["facts"]
    assert note in [one["text"] for one in _section(month, "Your notes")["notes"]]
    injury = {"day": started, "name": "Injury, left knee", "text": "Not over yet, at worst 2 of 10."}
    assert injury in _section(month, "Pain, illness")["notes"]
    obstacle = {"name": "Most frequent obstacle", "value": "Time, in 2 sessions of the last 12 weeks"}
    assert obstacle in month["findings"]


# REV-13
def test_changes_are_counted_by_sport_and_zone(season: Season) -> None:
    first = _recovery(season)
    monday = season.today
    while season.today < first:
        season.do(season.today, off={"run": 3})
        season.go(season.today + WEEK)
        season.reviews()
    changed = {
        one["title"] for review in season.reviews() for one in review["items"] if one["change"] in ("less", "same")
    }
    assert changed and monday < first
    names = {one["name"] for one in _section(_months(season)[0], "Changes to the plan")["facts"]}
    assert names & changed


# REV-14
def test_the_monthly_review_changes_nothing(season: Season) -> None:
    first = _recovery(season)
    season.train(first)
    season.reviews()
    records, plan = season.phone.pull(), season.phone.get("/plan").json()
    [month] = _months(season)
    assert not {"items", "open", "status"} & set(month)
    assert (season.phone.pull(), season.phone.get("/plan").json()) == (records, plan)


# FUEL-1
def test_food_counts_only_where_i_entered_it(season: Season) -> None:
    first = _recovery(season)
    long = SWIM | {"sport": "outdoor_bike", "local_date": (first - 10 * DAY).isoformat(), "duration_s": 7200}
    season.phone.push(put(long | {"carbs_g": 120}), put(long | {"local_date": (first - 9 * DAY).isoformat()}))
    season.go(first)
    [section] = [one for one in _months(season)[0]["sections"] if one["title"] == "Food on long workouts"]
    assert {"name": "Carbs", "value": "60 g an hour"} in section["facts"]
    assert "Sodium" not in {one["name"] for one in section["facts"]}


# "An extra recovery week makes none": REV-6
def test_an_extra_recovery_week_makes_no_monthly_review(season: Season) -> None:
    planned = _recovery(season)
    lift = put(EXERCISE, type="exercise")
    season.phone.apply(lift)
    for number in range(2):
        monday = START + number * WEEK
        season.do(monday, {"swim": 3, "bike": 3, "run": 3})
        season.lift(lift, monday, 1)
        for day in range(-14 if number == 0 else 0, 7):
            fields = {"local_date": (monday + day * timedelta(days=1)).isoformat(), "deleted": False}
            season.phone.apply(put(fields | {"score": 80 if day < 0 else 50 - 30 * number}, type="sleep_score"))
        season.go(monday + WEEK)
        season.reviews()
    assert season.answer("Recovery week", "approve").status_code == 200
    season.do(season.today)
    season.go(season.today + WEEK)
    assert season.today < planned
    assert _months(season) == []


# "Once more after the A race": REV-6
def test_a_monthly_review_comes_once_more_after_the_a_race(season: Season) -> None:
    race_week = date(2027, 11, 1)
    season.go(race_week)
    before = [one["until"] for one in _months(season)]
    after = race_week + WEEK
    season.go(after)
    assert [one["until"] for one in _months(season)] == [after.isoformat(), *before]
    season.go(after + WEEK)
    assert [one["until"] for one in _months(season)] == [after.isoformat(), *before]
