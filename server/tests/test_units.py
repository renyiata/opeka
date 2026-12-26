"""Metric units and pools in meters (UI-15, P58, STR-3). All values are invented."""

from dataclasses import replace

import pytest
from sqlalchemy import create_engine
from sqlalchemy.orm import Session
from test_planner import library

from opeka.library import Library
from opeka.strength import usual_step
from opeka.tables import Base, UserStat
from opeka.units import Units, clock, in_meters, pool_meters, units

__all__ = ["library"]


# P58
@pytest.mark.parametrize(
    ("yards", "meters"), [(25, 25), (50, 50), (75, 75), (100, 100), (200, 200), (300, 250), (400, 350), (3000, 2750)]
)
def test_a_distance_becomes_the_nearest_whole_lengths(yards: int, meters: int) -> None:
    assert pool_meters(yards, 50) == meters


# P58, TEST-3
def test_the_texts_of_the_library_say_meters() -> None:
    assert in_meters("Easy repeats, 6 x 50-150 yd", 50) == "Easy repeats, 6 x 50-150 m"
    assert in_meters("the 140.6 swim distance of 4,224 yd.", 50) == "the 140.6 swim distance of 3,862 m."
    assert in_meters("Swim 25 yd strong, then 75 yd relaxed", 50) == "Swim 25 m strong, then 75 m relaxed"
    assert in_meters("400 and 200 yd test", 50, is_test=True) == "400 and 200 m test"


# UI-15
def test_paces_per_kilometer_and_per_100_meters() -> None:
    metric = Units(metric=True, metric_pool=True)
    assert clock(metric.run_pace(483)) + metric.per_long == "5:00 per km"
    assert clock(metric.swim_pace(110)) + metric.per_short == "2:00 per 100 m"
    assert clock(Units().run_pace(483)) + Units().per_long == "8:03 per mile"
    # A pool has its own unit.
    assert replace(metric, metric_pool=False).per_short == " per 100 yd"


# UI-15: the newest choice counts, and without one nothing changes
def test_the_choices_are_user_stats() -> None:
    engine = create_engine("sqlite://")
    Base.metadata.create_all(engine)
    common = {"revision_id": "r", "deleted": False}
    with Session(engine) as session:
        assert units(session) == Units()
        for number, (name, text, day) in enumerate(
            [("units", "metric", "2027-01-01"), ("pool", "50m", "2027-01-01"), ("units", "us", "2027-01-02")]
        ):
            session.add(UserStat(id=str(number), name=name, text=text, local_date=day, **common))
        session.flush()
        assert units(session) == Units(metric=False, metric_pool=True)
    engine.dispose()


# STR-3
def test_steps_in_kilograms(library: Library) -> None:
    strength = library.rules.rules.strength
    assert strength is not None
    steps = {
        (unit, weight): usual_step(strength.values, unit, weight) for unit in ("kg", "lb") for weight in (24.0, 25.0)
    }
    assert steps == {("kg", 24.0): 1, ("kg", 25.0): 2.5, ("lb", 24.0): 5, ("lb", 25.0): 5}
