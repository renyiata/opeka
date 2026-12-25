"""The app plans by itself without a server (SYS-24), with a copy of the library and a second planner in Kotlin.

The files here are what both must agree on: the library as the server read it, and whole plans made by the server's
planner. The app's PlannerTest makes the same plans from them. After a change to the library or the planner, write them
again with `OPEKA_WRITE_APP_COPY=1 uv run pytest tests/test_app_copy.py`, then change the Kotlin planner too.
"""

import gzip
import json
import os
from dataclasses import asdict, replace
from datetime import date, timedelta
from pathlib import Path
from typing import Any

import pytest
from test_planner import NORMAL, SCENARIOS, WEEK_1, library
from test_shape import OPEN, RACES, inputs_of, name

from opeka.clock import SOUTHERN, SOUTHERN_AREAS
from opeka.health import Away, Health, Illness, Injury, Stop
from opeka.library import Library
from opeka.planner import Adjustment, Inputs, Rise, Week, plan
from opeka.shape import Goal

__all__ = ["library"]

CORE = Path(__file__).parents[2] / "app" / "core" / "src"
LIBRARY = CORE / "main" / "resources" / "app" / "opeka" / "core" / "planning" / "library.json"
PLANS = CORE / "test" / "resources" / "planning"
WRITES = os.environ.get("OPEKA_WRITE_APP_COPY") == "1"
WEEK = timedelta(weeks=1)


def monday(week: int) -> date:
    return WEEK_1 + (week - 1) * WEEK


def adjusted(*changes: tuple[int, str, str, str], detail: tuple[tuple[str, float], ...] = ()) -> Inputs:
    found = tuple(Adjustment(monday(week), sport, zone, change, detail) for week, sport, zone, change in changes)
    return replace(NORMAL, adjustments=found)


KNEE = Injury("your left knee", "knee", ((monday(10), 5), (monday(11), 2), (monday(13), 1)), (("run", monday(10)),))
LITTLE = (("bike", 20.0), ("long_ride", 10.0), ("long_run", 10.0), ("run", 20.0), ("swim", 15.0))
RESTART = (("swim", 40.0), ("bike", 90.0), ("run", 45.0), ("long_ride", 50.0), ("long_run", 25.0))
CHANGED = {
    "more and less": adjusted(
        (6, "run", "easy", "more"), (9, "bike", "easy", "less"), (12, "swim", "easy", "same"),
        (14, "bike", "threshold", "more"), (15, "bike", "threshold", "less"), (16, "all", "all", "same"),
        (18, "run", "tempo", "less"),
    ),
    "a recovery week and a restart": replace(
        NORMAL,
        adjustments=(
            Adjustment(monday(11), "all", "all", "recovery"),
            Adjustment(monday(17), "all", "all", "restart", RESTART),
        ),
    ),
    # Less than the shortest sessions that the library has.
    "a restart from almost nothing": replace(
        NORMAL, adjustments=(Adjustment(monday(9), "all", "restart", "restart", LITTLE),),
    ),
    "a restart from almost nothing at the start": replace(
        inputs_of(Goal(level="beginner"), 30),
        adjustments=(Adjustment(monday(13), "all", "restart", "restart", LITTLE),),
    ),
    "time moved": adjusted(
        (8, "all", "time", "value"), (20, "all", "time", "value"), detail=(("swim", 15.0), ("run", -15.0)),
    ),
    "FTP up": replace(
        NORMAL,
        rises=(
            Rise(monday(14), 0.93, ((95.0, 88.35), (80.0, 74.4))),
            Rise(monday(26), 0.97),
        ),
    ),
    "an injured knee": replace(NORMAL, health=Health((KNEE,), (), (), monday(18))),
    "ill, and a stop": replace(
        NORMAL,
        health=Health(
            (),
            (Illness(monday(9), monday(10)), Illness(monday(22), monday(23), fever=True)),
            (Stop("bike", monday(16), "the ride you stopped"),),
            monday(26),
        ),
    ),
    "short, medium and long breaks": replace(
        NORMAL,
        aways=(
            Away("run", monday(6), monday(6) + timedelta(days=4)),
            Away("bike", monday(10), monday(10) + timedelta(days=12)),
            Away("strength", monday(10), monday(10) + timedelta(days=12)),
            Away("run", monday(15), monday(15) + timedelta(days=35)),
            Away("strength", monday(20), monday(20) + timedelta(days=40)),
        ),
    ),
    "strength minutes": replace(NORMAL, strength_minutes={"lower": 41.5, "upper_a": 33.0, "upper_b": 36.2}),
    "winter in the south": replace(NORMAL, goal=Goal(winter=True, south=True)),
    "no winter": replace(NORMAL, goal=Goal(winter=False)),
    "shorter weekends": replace(
        NORMAL,
        available={(False, "morning"): 150, (False, "evening"): 90, (True, "morning"): 80, (True, "evening"): 60},
    ),
    "a new season": replace(NORMAL, goal=Goal(distance="full", carried=True)),
}  # fmt: skip


def inputs() -> dict[str, Inputs]:
    few = Week(
        {"swim": 0, "bike": 1, "run": 1, "strength": 0}, {"bike": 40.0, "run": 25.0}, {"bike": 40.0, "run": 25.0}
    )
    found = {f"usual, {title}": one for title, one in SCENARIOS.items()}
    found |= {f"changed, {title}": one for title, one in CHANGED.items()}
    found |= {f"goal, {name(goal)}": inputs_of(goal) for goal in RACES + OPEN}
    found |= {f"late, {name(goal)}": inputs_of(goal, 14) for goal in RACES}
    # Fewer sessions than the level starts with. An advanced one of these had no plan at all before version 0.30.
    found |= {f"below, {name(goal)}": replace(inputs_of(goal), before=few) for goal in RACES + OPEN}
    return found


def as_json(value: Any) -> Any:
    if isinstance(value, date):
        return value.isoformat()
    if isinstance(value, dict):
        # The time to train has pairs as its keys.
        keys = {key: "_".join(("weekend" if key[0] else "weekday", key[1])) for key in value if isinstance(key, tuple)}
        return {keys.get(key, key): as_json(one) for key, one in value.items()}
    if isinstance(value, list | tuple):
        return [as_json(one) for one in value]
    return value


def compare(file: Path, content: Any) -> None:
    text = json.dumps(content, indent=1 if file.suffix == ".json" else None, ensure_ascii=False) + "\n"
    if WRITES:
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_bytes(text.encode() if file.suffix == ".json" else gzip.compress(text.encode(), mtime=0))
    there = file.read_bytes()
    assert (there if file.suffix == ".json" else gzip.decompress(there)).decode() == text, "write the app's copy again"


# SYS-24
def test_the_app_has_this_library(library: Library) -> None:
    compare(LIBRARY, library.model_dump(mode="json", by_alias=True))


# SYS-24, CAL-22
def test_the_app_knows_the_same_southern_time_zones() -> None:
    compare(LIBRARY.with_name("southern-zones.json"), sorted({*SOUTHERN, *SOUTHERN_AREAS}))


# SYS-24
@pytest.mark.parametrize("kind", ["usual", "changed", "goal", "late", "below"])
def test_the_app_is_compared_with_these_plans(kind: str, library: Library) -> None:
    made = {}
    for title, one in inputs().items():
        if title.startswith(kind + ","):
            result = plan(library, one)
            made[title] = as_json(
                {"inputs": asdict(one), "workouts": [asdict(w) for w in result.workouts], "notes": result.notes}
            )
    compare(PLANS / f"{kind}.json.gz", made)
