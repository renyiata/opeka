"""Whole seasons as the server answers them, for the app that plans by itself (SYS-24).

Every request and answer is written down. The app's CoachTest does the same with its own copy of the rules and must give
the same answers. After a change to the planner or the reviews, write them again as test_app_copy.py says.
"""

import inspect
import json
import random
from collections.abc import Callable, Iterator
from dataclasses import replace
from datetime import date, timedelta
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import pytest
import test_equipment
import test_first_days
import test_levels
import test_progress
import test_reviews
from conftest import EXERCISE, INJURY, RIDE, SWIM, Phone, edit, log_in, put
from fastapi.testclient import TestClient
from test_app_copy import CORE, compare
from test_plans import REAL, everything, stat
from test_reviews import START, WEEK, Season

from opeka import ids, plans
from opeka.app import create_app
from opeka.config import Config
from opeka.samples import COLUMNS
from opeka.server import open_server

STORIES = CORE / "test" / "resources" / "planning" / "stories"
DAY = timedelta(days=1)
ANSWERS = ("/reviews", "/monthly-reviews", "/estimate", "/equipment")
LEFT_OUT = ("revision_id", "started_at", "ended_at", "events", "samples_sha256")


class Clock:
    """IDs that are the same every time, and still sort by when they were made."""

    def __init__(self) -> None:
        self.count = 1_800_000_000_000

    def time_ns(self) -> int:
        self.count += 1
        return self.count * 1_000_000


class Recorder(Phone):
    """A phone that writes down what it asks and gets."""

    def __init__(self, phone: Phone, clock: Clock) -> None:
        self.__dict__ |= phone.__dict__
        self.clock = clock
        self.steps: list[dict[str, Any]] = []
        self.whole_plan = False

    def request(self, method: str, path: str, headers: dict[str, str] | None = None, **options: Any) -> Any:
        self.clock.count += 1
        today = plans.home_today()
        step = {"clock": self.clock.count, "today": today.isoformat(), "path": path}
        answer = super().request(method, path, headers, **options)
        body = json.loads(options["content"]) if method == "POST" else None
        if path == "/sync/push":
            assert body is not None
            applied = {one["mutation_id"] for one in answer.json()["results"] if one["status"] == "applied"}
            names = ("type", "record_id", "action", "fields", "events")
            step["records"] = [
                {name: one[name] for name in names if name in one}
                for one in body["mutations"]
                if one["mutation_id"] in applied
            ]
        elif path == "/plan":
            step["answer"] = self.shown(answer.json(), today)
        elif path in ANSWERS or path.startswith("/reviews/"):
            step |= {"body": body, "status": answer.status_code}
            step["answer"] = answer.json() if answer.status_code == 200 else None
        elif path == "/sync/pull":
            step["answer"] = {
                one["id"]: {"type": one["type"]} | {k: v for k, v in one["data"].items() if k not in LEFT_OUT}
                for one in answer.json()["changes"]
                if one["type"] in ("exercise", "user_stat", "weight_phase", "equipment")
            }
        elif path.endswith("/samples"):
            step["csv"] = options_csv(options)
        else:
            return answer
        self.steps.append(step)
        return answer

    def shown(self, answer: dict[str, Any], today: date) -> dict[str, Any]:
        """The templates and the far future are only written down now and then."""
        if self.whole_plan:
            return answer
        until = (today + 2 * WEEK).isoformat()
        near = [one for one in answer.get("workouts", []) if today.isoformat() <= one["local_date"] < until]
        shown = {name: answer.get(name) for name in ("breaks", "reach", "started")}
        # Only in the first weeks.
        shown |= {name: answer[name] for name in ("settled",) if answer.get(name)}
        return {"until": until, "workouts": near} | shown


def options_csv(options: dict[str, Any]) -> str:
    import gzip

    return gzip.decompress(options["content"]).decode()


async def _no_daily_update(action: Callable[[], None]) -> None:
    pass


@pytest.fixture
def recorded(ready: Config, monkeypatch: pytest.MonkeyPatch, caplog: pytest.LogCaptureFixture) -> Iterator[Season]:
    clock = Clock()
    monkeypatch.setattr(ids, "time", clock)
    monkeypatch.setattr(ids, "secrets", SimpleNamespace(randbits=lambda bits: 0))
    monkeypatch.setattr(plans, "home_today", lambda: date(2027, 2, 3))
    # Sending another time zone can begin a new day at home, and the daily update would then use up IDs in between.
    monkeypatch.setattr("opeka.app.daily", _no_daily_update)
    config = replace(ready, library_dir=Path(REAL))
    with TestClient(create_app(lambda: open_server(config))) as client:
        yield Season(Recorder(log_in(client, "phone"), clock), monkeypatch)
    assert [one.getMessage() for one in caplog.records if "could not be updated" in one.getMessage()] == []


def recorder(season: Season) -> Recorder:
    assert isinstance(season.phone, Recorder)
    return season.phone


def save(season: Season, name: str) -> None:
    compare(STORIES / f"{name}.json.gz", recorder(season).steps)


# --- The tests of the reviews ---


def _cases(*modules: Any) -> Iterator[Any]:
    """Those that only need a season, with each of their parameters."""
    for module in modules:
        for name, test in vars(module).items():
            if not name.startswith("test_") or not callable(test):
                continue
            wanted = set(inspect.signature(test).parameters) - {"season", "newcomer"}
            marks = [one for one in getattr(test, "pytestmark", []) if one.name == "parametrize"]
            if len(wanted) == len(inspect.signature(test).parameters) or name in REFUSED:
                continue
            if not wanted:
                yield pytest.param(test, {}, id=name)
            elif len(marks) == 1:
                given = marks[0].args[0]
                names = [one.strip() for one in given.split(",")] if isinstance(given, str) else list(given)
                if set(names) != wanted:
                    continue
                for number, values in enumerate(marks[0].args[1]):
                    found = dict(zip(names, values if len(names) > 1 else [values], strict=True))
                    yield pytest.param(test, found, id=f"{name}_{number}")


REFUSED = {"test_incomplete_equipment_is_refused", "test_the_server_is_not_one_of_my_devices"}
"""They are about what the server accepts."""


# SYS-24
@pytest.mark.parametrize(("test", "values"), list(_cases(test_reviews, test_progress, test_equipment)))
def test_a_short_story(recorded: Season, test: Callable[..., None], values: dict[str, Any], request: Any) -> None:
    recorded.phone.push(*everything())
    recorded.go(START)
    test(recorded, **values)
    save(recorded, request.node.callspec.id.removeprefix("test_"))


# SYS-24, CAL-25, CAL-26
@pytest.mark.parametrize(("test", "values"), list(_cases(test_first_days, test_levels)))
def test_a_first_story(recorded: Season, test: Callable[..., None], values: dict[str, Any], request: Any) -> None:
    test(recorded, **values)
    save(recorded, request.node.callspec.id.removeprefix("test_"))


# --- Invented athletes ---


def choice(name: str, text: str, day: str = "2027-02-01") -> dict[str, Any]:
    return put({"name": name, "local_date": day, "text": text, "deleted": False}, type="user_stat")


def race(name: str, day: str, priority: str, **more: Any) -> dict[str, Any]:
    return put({"name": name, "local_date": day, "priority": priority, "deleted": False, **more}, type="race")


HALF = {"swim_m": 1900.0, "bike_m": 90000.0, "run_m": 21100.0, "climb_m": 700.0}
OLYMPIC = {"swim_m": 1500.0, "bike_m": 40000.0, "run_m": 10000.0, "climb_m": 200.0}
TIME = {"available_weekday_morning_s": 7200, "available_weekday_evening_s": 5400}
TIME |= {"available_weekend_morning_s": 14400, "available_weekend_evening_s": 7200}
BASE = {"easy_run_pace_s_per_mi": 610, "pool_pace_s_per_100yd": 118, "target_transitions_s": 420}
TARGETS = {"target_swim_s": 2400, "target_bike_s": 11400, "target_run_s": 7800, "goal_time_s": 22000}
ATHLETES: dict[str, tuple[int, Callable[[], list[dict[str, Any]]]]] = {
    "an intermediate with a half": (
        40,
        lambda: [
            race("Invented half", "2027-11-07", "a", **HALF),
            race("Invented olympic", "2027-08-15", "b", **OLYMPIC),
            race("Invented sprint", "2027-05-30", "c", swim_m=750.0, bike_m=20000.0, run_m=5000.0, climb_m=50.0),
            race("Invented old", "2026-09-06", "b", **HALF, swim_s=2500, t1_s=200, bike_s=11000, t2_s=150, run_s=8000),
            *(stat(name, value) for name, value in (TIME | BASE | TARGETS).items()),
            stat("ftp", 210, "2027-01-20"),
            choice("first_week", "level", "2027-02-02"),
        ],
    ),
    "a beginner without a date": (
        30,
        lambda: [
            *(stat(name, value) for name, value in (TIME | {"available_weekend_morning_s": 5400}).items()),
            choice("level", "beginner"),
            choice("training_for", "sprint"),
            choice("winter", "on"),
        ],
    ),
    "an advanced one with a full": (
        36,
        lambda: [
            race("Invented full", "2027-10-17", "a", swim_m=3800.0, bike_m=180000.0, run_m=42200.0, climb_m=1200.0),
            *(stat(name, value) for name, value in (TIME | BASE | TARGETS | {"review_weeks_long": 16}).items()),
            stat("ftp", 260, "2027-01-20"),
            choice("level", "advanced"),
            choice("winter", "off"),
            choice("first_week", "beginner", "2027-02-02"),
        ],
    ),
    "one without a race in the south": (
        24,
        lambda: [
            *(stat(name, value) for name, value in (TIME | BASE).items()),
            stat("ftp", 180, "2027-01-20"),
            choice("training_for", "none"),
            choice("winter", "on"),
            choice("time_zone", "Australia/Hobart"),
            choice("first_week", "level", "2027-02-02"),
        ],
    ),
    # CAL-16 to CAL-18, UI-15: past the A race, up to the build-up for the next one
    "a metric one with two olympics": (
        34,
        lambda: [
            race("Invented olympic", "2027-06-13", "a", **OLYMPIC),
            race("Invented next olympic", "2028-04-16", "a", **OLYMPIC),
            *(stat(name, value) for name, value in (TIME | BASE | TARGETS).items()),
            stat("ftp", 230, "2027-01-20"),
            choice("first_week", "level", "2027-02-02"),
            choice("units", "metric"),
            choice("pool", "50m"),
        ],
    ),
    # CAL-17: no next race, and "I didn't start"
    "one who did not start a sprint": (
        24,
        lambda: [
            race("Invented sprint", "2027-05-09", "a", swim_m=750.0, bike_m=20000.0, run_m=5000.0, not_started=True),
            *(stat(name, value) for name, value in (TIME | BASE).items()),
            stat("ftp", 190, "2027-01-20"),
            choice("first_week", "level", "2027-02-02"),
        ],
    ),
}
LIFTS: list[dict[str, Any]] = [
    EXERCISE | {"name": "Invented squat", "weight": 95.0, "upper_a_position": None, "lower_position": 0},
    EXERCISE | {"name": "Invented press", "weight": 40.0, "weight_unit": "kg", "step": 2.5},
    EXERCISE
    | {"name": "Invented row", "weight": 60.0, "per_side": True, "upper_a_position": None, "upper_b_position": 0},
    EXERCISE
    | {"name": "Invented pushups", "kind": "bodyweight", "reps": 14, "weight": None, "weight_unit": None}
    | {"upper_a_position": 1},
    EXERCISE
    | {"name": "Invented plank", "kind": "timed", "reps": None, "hold_s": 40, "weight": None, "weight_unit": None}
    | {"upper_a_position": None, "lower_position": 1},
]


class Athlete:
    """Trains, forgets, gets ill and answers by chance, but the same way every time."""

    def __init__(self, season: Season, seed: int) -> None:
        self.season, self.phone = season, recorder(season)
        self.chance = random.Random(seed)
        self.form = 0.0
        self.lifts = [put(one, type="exercise") for one in LIFTS]
        self.shoe = put(test_equipment.SHOE | {"start_m": 200 * 1609.344}, type="equipment")
        self.chain = put(test_equipment.CHAIN | {"start_date": "2027-02-01"}, type="equipment")
        self.phone.push(*self.lifts, self.shoe, self.chain)
        self.ftp = 200

    def maybe(self, chance: float) -> bool:
        return self.chance.random() < chance

    def live(self, weeks: int) -> None:
        away: tuple[int, int] = (0, 0)
        for week in range(weeks):
            monday = START + week * WEEK
            self.season.go(monday)
            self.answer()
            if week % 6 == 1:
                self.phone.whole_plan = True
                self.phone.get("/plan")
                self.phone.whole_plan = False
            if self.maybe(0.08):
                away = (week, week + self.chance.choice([1, 2, 6]))
            self.form = self.chance.choice([-2.0, -1.5, 0.0, 0.0, 0.0, 0.5, 2.0])
            planned = self.season.planned(monday)
            for first, last in ((0, 2), (3, 4), (5, 6)):
                self.season.go(monday + last * DAY)
                records = self.around(monday, first, last)
                for one in planned:
                    day = date.fromisoformat(one["local_date"])
                    if first <= (day - monday).days <= last and not away[0] <= week < away[1]:
                        records += self.done(one, day)
                self.phone.push(*records)
                if last == 4 and self.maybe(0.5):
                    self.reply_to_checks()
            if week % 4 == 3:
                for path in ("/estimate", "/equipment", "/monthly-reviews", "/sync/pull"):
                    self.phone.get(path)

    # --- What the reviews ask ---

    def answer(self) -> None:
        newest = next(iter(self.season.reviews()), None)
        if newest is None or not newest["open"]:
            return
        answers = []
        for one in newest["items"]:
            wanted = self.chance.choice(["approve", "approve", "reject", None])
            if wanted is not None:
                answers.append({"item_id": one["id"], "answer": wanted})
                if wanted == "approve" and one["edit"] and self.maybe(0.3) and one["edit"]["unit"] in ("lb", "kg"):
                    answers[-1]["value"] = one["edit"]["value"] / 2
        if answers:
            self.phone.post(f"/reviews/{newest['id']}/answers", {"answers": answers})
        if newest["stall"]:
            self.phone.post(f"/reviews/{newest['id']}/stall", {"causes": ["sleep", "food"]})

    def reply_to_checks(self) -> None:
        for one in self.season.reviews()[:1]:
            for check in one["equipment"]:
                if check["answer"] is None:
                    good = "good" if self.maybe(0.7) or check["kind"] == "shoe" else "replaced"
                    self.phone.post(f"/reviews/{one['id']}/equipment", {"equipment_id": check["id"], "answer": good})

    # --- What happens besides training ---

    def around(self, monday: date, first: int, last: int) -> list[dict[str, Any]]:
        found = []
        week = (monday - START).days // 7
        for number in range(first, last + 1):
            day = (monday + number * DAY).isoformat()
            base = {"local_date": day, "deleted": False}
            if self.maybe(0.85):
                weight = round(165 + week * self.chance.uniform(-0.1, 0.4) + self.chance.uniform(-1, 1), 1)
                found.append(put(base | {"weight": weight, "weight_unit": "lb"}, type="body_weight"))
            low = 25 if self.form > 1 else 0
            if self.maybe(0.8):
                score = self.chance.randint(60, 90) - low
                found.append(put(base | {"score": score}, type="training_readiness"))
            if self.maybe(0.7):
                found.append(put(base | {"score": self.chance.randint(55, 95) - low}, type="sleep_score"))
        if first == 0 and week % 2 == 0:
            found.append(stat("waist_m", round(0.8 + week * 0.0012, 4), monday.isoformat()))
        day = (monday + last * DAY).isoformat()
        if self.maybe(0.05):
            injury = put(
                INJURY
                | {"start_date": day, "location": self.chance.choice(["knee", "foot", "shoulder", "other"])}
                | {"severity": self.chance.randint(2, 6), "side": self.chance.choice(["left", "right", None])},
                type="injury_illness",
            )
            found.append(injury)
            self.injury = [injury["record_id"], 5]
        elif getattr(self, "injury", None):
            self.injury[1] = max(0, self.injury[1] - self.chance.choice([0, 1, 1, 2]))
            fields = {"injury_id": self.injury[0], "local_date": day, "severity": self.injury[1], "deleted": False}
            found.append(put(fields, type="injury_check"))
            if not self.injury[1] and self.maybe(0.3):
                found.append(edit(str(self.injury[0]), None, cleared_on=day) | {"type": "injury_illness"})
                self.injury = []
        if self.maybe(0.03):
            start = (monday + first * DAY).isoformat()
            ill = {"kind": "illness", "start_date": start, "end_date": day, "fever": self.maybe(0.3), "deleted": False}
            found.append(put(ill, type="injury_illness"))
        if self.maybe(0.02):
            trip = {"kind": "travel", "start_date": day, "end_date": day, "deleted": False}
            found.append(put(trip, type="injury_illness"))
        return found

    # --- Training ---

    def done(self, one: dict[str, Any], day: date) -> list[dict[str, Any]]:
        if self.maybe(0.04):
            change = {"name": one["name"], "local_date": None, "part": None, "removed": True, "deleted": False}
            moved = change | {"removed": False, "local_date": (day + DAY).isoformat()}
            return [
                put(moved if self.maybe(0.5) else change, record_id=one["id"], type="plan_change"),
            ]
        if self.maybe(0.06):
            return []
        if one["sport"] == "strength":
            return self.lift(one, day)
        share = self.chance.choice([1, 1, 1, 0.95, 1.1])
        values: dict[str, Any] = {"plan_id": one["id"], "plan_json": json.dumps(one), "sport": one["sport"]}
        values |= {"local_date": day.isoformat(), "notes": "Invented note" if self.maybe(0.05) else None, "rpe": None}
        if one.get("rpe") and self.maybe(0.95):
            values["rpe"] = max(1, min(10, round(one["rpe"] + self.form + self.chance.uniform(-1, 1))))
        if self.maybe(0.02):
            values |= {"rpe": 9, "rpe_reason": self.chance.choice(["weather", "stress", "injury"])}
        if self.maybe(0.05) or (self.form > 1 and self.maybe(0.4)):
            values |= {"status": "partial", "end_reason": self.chance.choice(["too_hard", "too_hard", "time", "pain"])}
            share = 0.5
        seconds = round(one["minutes"] * 60 * share)
        results = []
        if one.get("test"):
            results = self.result(one["sport"], day)
        if one["sport"] == "indoor_bike" and one.get("ride") and self.maybe(0.8):
            return [self.ride(one, values, day, seconds), *results]
        values |= {"duration_s": max(1, seconds)}
        if one["sport"] == "run":
            pace = self.chance.uniform(595, 625) - (day - START).days * 0.12
            values |= {"distance_m": round(seconds / pace * 1609.344, 1), "avg_hr": self.chance.randint(138, 150)}
            if self.maybe(0.8):
                values["shoe_id"] = self.shoe["record_id"]
        elif one["sport"] == "swim":
            pace = self.chance.uniform(110, 125)
            values |= {"distance_m": round(seconds / pace * 91.44, 1), "water": one.get("place") or "pool"}
        elif one["sport"] == "outdoor_bike":
            values |= {"distance_m": round(seconds * 8.1, 1), "avg_hr": self.chance.randint(125, 140)}
        if seconds > 5400 and self.maybe(0.7):
            values |= {"carbs_g": self.chance.randint(40, 200), "fluids_ml": self.chance.randint(500, 2000)}
        return [put(SWIM | values), *results]

    def result(self, sport: str, day: date) -> list[dict[str, Any]]:
        better = (day - START).days / 280
        if sport == "run":
            return [stat("threshold_run_pace_s_per_mi", round(500 - 25 * better), day.isoformat())]
        if sport == "swim":
            return [stat("threshold_swim_pace_s_per_100yd", round(110 - 8 * better, 1), day.isoformat())]
        self.ftp = round(200 + 40 * better)
        return [stat("ftp", self.ftp, day.isoformat())]

    def ride(self, one: dict[str, Any], values: dict[str, Any], day: date, seconds: int) -> dict[str, Any]:
        count = 40
        values = {name: value for name, value in values.items() if name != "sport"}
        fields = {**RIDE, "workout_json": json.dumps(one["ride"]), "ftp_used": self.ftp, "workout_ms": seconds * 1000}
        fields |= {"status": "completed", "sample_count": count, "avg_hr": self.chance.randint(118, 132)}
        fields |= {"started_at": f"{day}T17:00:00Z", "ended_at": f"{day}T19:00:00Z"} | values
        made = put(fields)
        if self.form > 1 and self.maybe(0.5):
            event = {"type": "intensity", "data_json": json.dumps({"to_pct": self.chance.choice([90, 95, 100, 105])})}
            made["events"] = [{"id": ids.uuid7(), "t_ms": 5000, **event}]
        self.phone.push(made)
        watts = self.chance.randint(110, 150)
        rows = [",".join(COLUMNS)]
        for number in range(1, count + 1):
            power = "" if number % 13 == 0 else str(watts + number % 5)
            state = "paused" if number % 17 == 0 else "riding"
            rows.append(f"{made['record_id']},{number},{number * 1000},{number * 1000},120,{power},80.5,7.25,{state}")
        self.phone.upload(made["record_id"], ("\r\n".join(rows) + "\r\n").encode())
        return made

    def lift(self, one: dict[str, Any], day: date) -> list[dict[str, Any]]:
        now = self.phone.pull()
        exercises = []
        for lift in self.lifts:
            it = now[lift["record_id"]]
            if not any(it[f"{part}_position"] is not None for part in one["strength"]):
                continue
            sets = max(1, it["sets"] - (one.get("fewer_sets") or 0))
            sets = (sets + 1) // 2 if one.get("half_sets") else sets
            short = self.chance.choice([0, 0, 0, 0, 1, 4])
            did = {"reps": it["reps"] and max(1, it["reps"] - short), "weight": it["weight"], "done": True}
            did["hold_s"] = it["hold_s"] and max(1, it["hold_s"] - 5 * short)
            exercises.append(
                {
                    "exercise_id": lift["record_id"], "name": it["name"], "kind": it["kind"],
                    "per_side": it["per_side"],
                    "target_sets": sets, "target_reps": it["reps"], "target_hold_s": it["hold_s"],
                    "target_weight": it["weight"], "weight_unit": it["weight_unit"],
                    "skipped": self.maybe(0.05), "sets": [did] * sets,
                }
            )  # fmt: skip
        values = {"sport": "strength", "local_date": day.isoformat(), "duration_s": 60 * one["minutes"], "rpe": 6}
        plan = {"plan_id": one["id"], "plan_json": json.dumps(one), "sets_json": json.dumps(exercises)}
        return [put(SWIM | values | plan)]


# SYS-24
@pytest.mark.parametrize("name", ATHLETES)
def test_a_whole_season(recorded: Season, name: str) -> None:
    weeks, start = ATHLETES[name]
    recorded.phone.push(*start())
    Athlete(recorded, len(name)).live(weeks)
    save(recorded, name)
