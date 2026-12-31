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
from test_planner import NORMAL, SCENARIOS, WEEK_1, library, week
from test_shape import OPEN, RACES, ROOM, inputs_of, name

from opeka.clock import SOUTHERN, SOUTHERN_AREAS
from opeka.health import Away, Health, Illness, Injury, Stop
from opeka.library import Library
from opeka.planner import Adjustment, After, Felt, Inputs, Race, Rise, Settling, Week, plan
from opeka.shape import LEVELS, Goal
from opeka.year import plan_year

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


FULL_WEEKS = {
    "sprint": week((2, 2, 2, 3), (56, 156, 87, 90), 90, 50),
    "olympic": week((2, 2, 2, 3), (79, 219, 122, 90), 120, 75),
    "half": week((2, 3, 3, 2), (110, 305, 170, 70), 195, 110),
    "full": week((2, 3, 3, 2), (166, 461, 257, 70), 330, 150),
}
"""What someone trained in the last full week before the A race."""


def after_race(distance: Any, weeks: int | None = None, skipped: bool = False, **more: Any) -> Inputs:
    """The season after an A race. [weeks]: until the next one, or null if there is none."""
    raced, full = date(2027, 11, 7), FULL_WEEKS[distance]
    before = Week(
        full.sessions,
        {sport: one if sport == "strength" else one * 0.75 for sport, one in full.minutes.items()},
        {sport: one * 0.75 for sport, one in full.longest.items()},
    )
    goal = Goal("between", distance, carried=True, last_week=47)
    if weeks is not None:
        goal = Goal("race", distance, carried=True, short_taper=weeks <= 12)
    monday = raced + timedelta(days=1)
    made = replace(
        NORMAL,
        today=monday,
        started=monday,
        before=before,
        races=() if weeks is None else (Race("Next", raced + weeks * WEEK, "a"),),
        ftp_tested=raced - 9 * WEEK,
        goal=goal,
        after=After(distance, raced, monday - 5 * WEEK, full, skipped, run_tested=True),
        available=dict.fromkeys(NORMAL.available, 420.0),
    )
    return replace(made, **more)


AFTER = {f"{distance}, no race": after_race(distance) for distance in FULL_WEEKS}
AFTER |= {f"half, race in {weeks} weeks": after_race("half", weeks) for weeks in (1, 2, 5, 10, 12, 13, 30, 45)}
AFTER |= {f"{distance}, race in 4 weeks": after_race(distance, 4) for distance in ("sprint", "full")}
AFTER["not started"] = after_race("half", skipped=True)
AFTER["not started, race in 20 weeks"] = after_race("olympic", 20, skipped=True)
AFTER["no run test yet"] = replace(
    after_race("olympic"),
    after=replace(after_race("olympic").after, run_tested=False),  # type: ignore[type-var]
)
AFTER["a cut and a break"] = after_race(
    "half",
    adjustments=(Adjustment(date(2027, 12, 13), "bike", "easy", "less"),),
    aways=(Away("run", date(2028, 1, 11), date(2028, 1, 24)),),
)


def opened(goal: Goal, days: int, *felt: tuple[int, str, str], sports: str = "swim bike run", **more: Any) -> Inputs:
    """CAL-25, CAL-26: someone new, this many days before their first Monday. [felt]: the days after the first one."""
    usual = inputs_of(goal, 30)
    assert usual.started is not None
    first = usual.started - timedelta(days=days)
    marks = tuple(Felt(f"{at}", first + timedelta(days=day), sport, kind) for at, (day, sport, kind) in enumerate(felt))
    until = usual.started + 2 * WEEK
    settling = Settling(first, until, tuple(sports.split()), marks) if sports else None
    return replace(usual, today=first, opening=first, settling=settling, **more)


LEVEL_GOALS = {level: Goal("distance", "olympic", level, last_week=59) for level in LEVELS}
FIRST = {f"{level}, {days} days": opened(goal, days) for level, goal in LEVEL_GOALS.items() for days in range(7)}
LITTLE_ROOM = {(False, "morning"): 0, (False, "evening"): 25, (True, "morning"): 60, (True, "evening"): 0}
FIRST |= {
    "knows everything": opened(LEVEL_GOALS["intermediate"], 4, sports=""),
    "knows some": opened(LEVEL_GOALS["advanced"], 5, sports="bike"),
    "to a race": opened(Goal(distance="olympic"), 3),
    "short days": opened(LEVEL_GOALS["intermediate"], 5, available=LITTLE_ROOM),
    "short weekends": opened(
        LEVEL_GOALS["advanced"], 1, available={**ROOM, (True, "morning"): 40, (True, "evening"): 0}
    ),
    "no weekdays": opened(LEVEL_GOALS["beginner"], 5, available={**LITTLE_ROOM, (False, "evening"): 0}),
    "in meters": opened(LEVEL_GOALS["advanced"], 4, metric_pool=True),
    "harder": opened(
        LEVEL_GOALS["intermediate"], 5, (0, "run", "harder"), (3, "run", "much_harder"), (6, "bike", "harder")
    ),
    "harder twice before the next": opened(
        LEVEL_GOALS["advanced"], 5, (0, "swim", "much_harder"), (0, "swim", "harder")
    ),
    "easier": opened(LEVEL_GOALS["advanced"], 6, (3, "run", "easier"), (4, "bike", "easier"), (6, "bike", "harder")),
}
far = opened(Goal(distance="olympic"), 4)
FIRST["to a race far away"] = replace(far, races=tuple(replace(one, day=one.day + 20 * WEEK) for one in far.races))


def room(*minutes: int) -> dict[Any, float]:
    """The mornings and evenings of weekdays, then of the weekend."""
    keys = ((False, "morning"), (False, "evening"), (True, "morning"), (True, "evening"))
    return dict(zip(keys, map(float, minutes), strict=True))


# CAL-27: little time, in many combinations, with and without the user's exercises.
ROOMS = {
    "45 min mornings": room(45, 0, 60, 0), "half hours": room(30, 30, 60, 0), "weekdays only": room(30, 0, 0, 0),
    "15 min": room(15, 0, 15, 0), "weekends only": room(0, 0, 120, 60), "evenings": room(0, 40, 0, 90),
}  # fmt: skip
SETS = {"lower": (3, 3, 4, 3), "upper_a": (3, 3, 3), "upper_b": (4, 3, 2)}
SHORT = {
    f"{title}, {goal.level}, {goal.distance}{', sets' if sets else ''}": replace(
        inputs_of(goal),
        available=available,
        strength_sets=SETS if sets else {},
        strength_minutes={"lower": 33.5, "upper_a": 22.5, "upper_b": 22.5} if sets else {},
    )
    for title, available in ROOMS.items()
    for goal in (Goal(level="beginner", distance="sprint"), Goal(), Goal(level="advanced", distance="olympic"))
    for sets in (False, True)
}
MOVED_UP = Goal(distance="olympic", carried=True, moved_up=True)
SHORT["moved up"] = replace(inputs_of(MOVED_UP, 20), before=week((1, 2, 2, 1), (30, 80, 45, 30), 50, 25))


def years() -> dict[str, Inputs]:
    """CAL-28: a race, and what comes after it."""
    found = {}
    for goal in RACES:
        one = inputs_of(goal)
        assert one.started is not None
        found[name(goal)] = replace(one, until=one.started + 53 * WEEK)
    usual = found["race olympic intermediate"]
    race = usual.races[0]
    after = (Race("Next", race.day + 11 * WEEK, "a", "sprint"), Race("Small", race.day + 5 * WEEK, "c"))
    found["another race soon"] = replace(usual, races=(race, *after))
    found["another race later"] = replace(usual, races=(race, Race("Next", race.day + 40 * WEEK, "a", "full")))
    found["then no race"] = replace(usual, wanted="none")
    found["then a sprint"] = replace(usual, wanted="sprint")
    late = race.day - timedelta(days=race.day.weekday()) - WEEK
    done = After("olympic", race.day, late - 3 * WEEK, FULL_WEEKS["olympic"], run_tested=True)
    found["in the taper"] = replace(usual, today=late, until=late + 53 * WEEK, trained=done)
    found["in the taper, nothing logged"] = replace(usual, today=late, until=late + 53 * WEEK)
    return found


def inputs() -> dict[str, Inputs]:
    few = Week(
        {"swim": 0, "bike": 1, "run": 1, "strength": 0}, {"bike": 40.0, "run": 25.0}, {"bike": 40.0, "run": 25.0}
    )
    found = {f"usual, {title}": one for title, one in SCENARIOS.items()}
    found |= {f"changed, {title}": one for title, one in CHANGED.items()}
    found |= {f"goal, {name(goal)}": inputs_of(goal) for goal in RACES + OPEN}
    found |= {f"late, {name(goal)}": inputs_of(goal, 14) for goal in RACES}
    found |= {f"after, {title}": one for title, one in AFTER.items()}
    found |= {f"meters, {name(goal)}": replace(inputs_of(goal), metric_pool=True) for goal in RACES}
    found |= {f"first, {title}": one for title, one in FIRST.items()}
    found |= {f"short, {title}": one for title, one in SHORT.items()}
    found |= {f"year, {title}": one for title, one in years().items()}
    # Fewer sessions than the level starts with. Before server version 0.30, an advanced athlete got no plan at all
    # here.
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
@pytest.mark.parametrize(
    "kind", ["usual", "changed", "goal", "late", "below", "after", "meters", "first", "short", "year"]
)
def test_the_app_is_compared_with_these_plans(kind: str, library: Library) -> None:
    made = {}
    for title, one in inputs().items():
        if title.startswith(kind + ","):
            result = plan_year(library, one).plan if kind == "year" else plan(library, one)
            made[title] = as_json(
                {"inputs": asdict(one), "workouts": [asdict(w) for w in result.workouts], "notes": result.notes}
            )
    compare(PLANS / f"{kind}.json.gz", made)
