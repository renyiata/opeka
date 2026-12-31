"""The logged workouts as the reviews read them: each swim, ride and run compared with its expected effort (RPE-1 to
RPE-4), and the strength workouts of each week."""

import csv
import io
import json
from collections.abc import Callable, Iterable
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any

from pydantic import TypeAdapter
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import fitness
from opeka.library import Library
from opeka.planned import rows
from opeka.planner import zone_of
from opeka.records import ExerciseDone
from opeka.rules import Rules
from opeka.samples import Unreadable, unpack
from opeka.season import expand, expected_rpe
from opeka.strength import WeekDone
from opeka.tables import BodyWeight, CompletedWorkout, PlannedWorkout, RideSampleBlob

WEEK = timedelta(weeks=1)
KG_PER_LB = 0.45359237
MILE_M = 1609.344
_done = TypeAdapter(list[ExerciseDone])


@dataclass(frozen=True)
class Rated:
    """One swim, ride or run, compared with its expected effort (RPE-4)."""

    day: date
    sport: str
    zone: str | None
    """`easy` or a hard zone. Null if a custom workout doesn't say."""
    expected: float | None
    rated: int | None
    cut: bool
    """The workout was cut short or lowered as too hard."""
    brick: bool
    row: CompletedWorkout

    @property
    def difference(self) -> float | None:
        return None if self.expected is None or self.rated is None else self.rated - self.expected


def as_object(text: str | None) -> dict[str, Any]:
    try:
        found = json.loads(text or "")
    except ValueError:
        return {}
    return found if isinstance(found, dict) else {}


def seconds(row: CompletedWorkout) -> float:
    return (row.duration_s or 0) if row.workout_ms is None else row.workout_ms / 1000


def logged(session: Session, first: date, end: date) -> list[CompletedWorkout]:
    """Oldest first, without the day [end]."""
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.local_date >= first.isoformat(),
        CompletedWorkout.local_date < end.isoformat(),
    )
    return sorted(session.scalars(query), key=lambda row: (row.local_date or "", row.started_at or "", row.id))


class Judge:
    def __init__(self, session: Session, library: Library | Rules, planned: dict[str, PlannedWorkout]) -> None:
        """With only the [Rules], the zone of a planned workout stays unknown."""
        self.session = session
        self.rules = library.rules.rules if isinstance(library, Library) else library
        self.items = {item.id: item for item in library.items()} if isinstance(library, Library) else {}
        self.planned = planned

    def judge(self, row: CompletedWorkout) -> Rated | None:
        if row.sport == "strength" or row.local_date is None:
            return None
        sport = "bike" if row.sport in ("indoor_bike", "outdoor_bike") else row.sport
        copy = as_object(row.plan_json)
        content = as_object(copy.get("template_json")) or copy
        test = bool(content.get("test"))
        name = str(content.get("id"))
        planned = self.planned.get(row.plan_id or "")
        if planned is not None and "template_json" not in copy:
            name = planned.workout
        zone = zone_of(self.items[name]) if name in self.items and not test else None
        if content.get("brick"):
            zone = "easy"
        expected = content.get("rpe", copy.get("target_rpe"))
        if row.workout_json and not test and not content.get("brick") and not fitness.without_ftp(row):
            expected, zone = self.ridden(row) or (expected, zone)
        if zone is None and expected is not None and expected < self.rules.rpe_base.values.midpoint.tempo - 0.5:
            zone = "easy"
        return Rated(
            date.fromisoformat(row.local_date),
            sport,
            "easy" if sport == "swim" and not test else zone,
            None if test else expected,
            row.rpe,
            (row.status == "partial" and row.end_reason == "too_hard") or fitness.lowered(self.session, row),
            planned is not None and planned.sport == "brick" or bool(content.get("brick")),
            row,
        )

    def ridden(self, row: CompletedWorkout) -> tuple[float, str] | None:
        """The expected RPE of the part that was ridden (RPE-1 to RPE-3, RPE-8). If that part has no main set, of the
        whole ride."""
        try:
            steps = [
                (
                    step["seconds"] / 60,
                    step["role"],
                    step.get("pct", (step.get("from_pct", 0) + step.get("to_pct", 0)) / 2),
                )
                for step in expand(as_object(row.workout_json)["steps"])
            ]
        except (KeyError, TypeError):
            return None
        left = (row.workout_ms or 0) / 60_000
        done = []
        for minutes, role, pct in steps:
            if left > 0:
                done.append((min(minutes, left), role, pct))
            left -= minutes
        return self.effort(done) or self.effort(steps)

    def effort(self, steps: list[tuple[float, str, float]]) -> tuple[float, str] | None:
        zones = self.rules.zones_bike.values
        names = list(type(zones).model_fields)

        def zone(pct: float) -> str:
            return next(one for one in names if (top := getattr(zones, one)) is None or pct <= top)

        main = [(minutes, zone(pct)) for minutes, role, pct in steps if role in ("work", "steady")]
        rpe = expected_rpe(self.rules, main, sum(minutes for minutes, _, _ in steps))
        if rpe is None:
            return None
        total = {one: sum(minutes for minutes, found in main if found == one) for _, one in main}
        most = max(total, key=lambda one: (total[one], names.index(one)))
        return rpe, "easy" if most in ("recovery", "endurance") else most


_powers: dict[str, float | None] = {}


def average_power(session: Session, ride_id: str) -> float | None:
    """Average power while riding, without pauses. Null without samples or power. Samples never change, so it is
    calculated once."""
    stored = session.get(RideSampleBlob, ride_id)
    if stored is None:
        return None
    if stored.sha256 not in _powers:
        try:
            rows = csv.DictReader(io.StringIO(unpack(stored.data).decode(), newline=""))
            powers = [float(row["power_w"]) for row in rows if row["state"] == "riding" and row["power_w"]]
        except (Unreadable, ValueError, KeyError):
            powers = []
        _powers[stored.sha256] = sum(powers) / len(powers) if powers else None
    return _powers[stored.sha256]


def average(values: Iterable[float]) -> float | None:
    found = list(values)
    return sum(found) / len(found) if found else None


def strength_weeks(session: Session, monday: date, grows: Callable[[date], bool]) -> list[WeekDone]:
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.sets_json.is_not(None),
        CompletedWorkout.local_date < monday.isoformat(),
    )
    by_week: dict[date, list[tuple[date, tuple[ExerciseDone, ...]]]] = {}
    for row in session.scalars(query):
        day = date.fromisoformat(row.local_date or "")
        done = tuple(_done.validate_json(row.sets_json or "[]"))
        by_week.setdefault(day - timedelta(days=day.weekday()), []).append((day, done))
    # Also counts a workout with only one part of the body, because the time was short (P60). `fewer_sets` says how many
    # sets were left out.
    whole_body = {
        day - timedelta(days=day.weekday()): one.fewer_sets or 0
        for _, planned in rows(session)
        for one in planned
        if one.sport == "strength" and one.half_sets and ("+" in one.workout or one.fewer_sets is not None)
        for day in [date.fromisoformat(one.local_date)]
    }
    weeks = []
    first = min(by_week, default=monday)
    while first < monday:
        weeks.append(
            WeekDone(first, grows(first), tuple(by_week.get(first, [])), first in whole_body, whole_body.get(first, 0))
        )
        first += WEEK
    return weeks


def pace(row: CompletedWorkout) -> float | None:
    """Seconds per mile."""
    if row.duration_estimated:
        return None
    return seconds(row) / (row.distance_m / MILE_M) if row.distance_m and seconds(row) else None


def back(week: date, first: date) -> Iterable[date]:
    while week >= first:
        yield week
        week -= WEEK


def and_text(names: list[str]) -> str:
    return names[0] if len(names) == 1 else f"{', '.join(names[:-1])} and {names[-1]}"


def weights(session: Session, first: date, end: date) -> dict[date, float]:
    """In kg, by day, without the day [end]. The later one of a day counts."""
    query = select(BodyWeight).where(
        BodyWeight.deleted.is_(False),
        BodyWeight.local_date >= first.isoformat(),
        BodyWeight.local_date < end.isoformat(),
    )
    return {
        date.fromisoformat(row.local_date): row.weight * (KG_PER_LB if row.weight_unit == "lb" else 1)
        for row in sorted(session.scalars(query), key=lambda row: row.id)
    }
