"""FTP, easy pace and heart rate from the logged training (FTP-1 to FTP-5, TEST-6, P34, P38 to P40). These values are
only offered: the weekly review asks before one applies."""

import json
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date
from math import ceil, floor

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka.planner import Rise
from opeka.rules import FtpSteps, SimilarHeartRate
from opeka.tables import CompletedWorkout, UserStat, WeeklyAdjustment, WorkoutEvent

FTP = "ftp"
THRESHOLD_PACE = "threshold_run_pace_s_per_mi"
EASY_PACE = "easy_run_pace_s_per_mi"


def suggested(session: Session) -> set[str]:
    """The values that came from a review. An FTP among them is no test (FTP-3)."""
    query = select(WeeklyAdjustment.stat_id).where(WeeklyAdjustment.stat_id.is_not(None))
    return {one for one in session.scalars(query) if one is not None}


def history(session: Session, name: str, until: date, without: Iterable[str] = ()) -> list[UserStat]:
    """Oldest first, with the later entry of a day (UI-9)."""
    query = select(UserStat).where(
        UserStat.name == name, UserStat.deleted.is_(False), UserStat.local_date <= until.isoformat()
    )
    left_out = set(without)
    by_day = {
        row.local_date: row
        for row in sorted(session.scalars(query), key=lambda row: (row.local_date, row.id))
        if row.id not in left_out
    }
    return list(by_day.values())


def lowered(session: Session, ride: CompletedWorkout) -> bool:
    """The ride ended below its planned intensity. A ride by feel has none."""
    if without_ftp(ride):
        return False
    query = select(WorkoutEvent).where(WorkoutEvent.workout_id == ride.id, WorkoutEvent.type == "intensity")
    last = max(session.scalars(query), key=lambda event: event.t_ms, default=None)
    try:
        return last is not None and float(json.loads(last.data_json).get("to_pct", 100)) < 100
    except (AttributeError, TypeError, ValueError):
        return False


# --- FTP ---


def rises(session: Session, started: date, today: date) -> tuple[Rise, ...]:
    """Every increase of the FTP this season, also from a test, with the hard blocks finished by then (FTP-4)."""
    values = history(session, FTP, today)
    found = []
    for before, after in zip(values, values[1:], strict=False):
        old, new = before.value or 0, after.value or 0
        if new > old > 0 and after.local_date >= started.isoformat():
            day = date.fromisoformat(after.local_date)
            found.append(Rise(day, old / new, _finished(session, day, new)))
    return tuple(found)


def _finished(session: Session, before: date, ftp: float) -> tuple[tuple[float, float], ...]:
    """The hard blocks of finished rides, newest first: in % of the FTP then, and in % of this one."""
    query = select(CompletedWorkout).where(
        CompletedWorkout.deleted.is_(False),
        CompletedWorkout.sport == "indoor_bike",
        CompletedWorkout.status == "completed",
        CompletedWorkout.workout_json.is_not(None),
        CompletedWorkout.local_date < before.isoformat(),
    )
    rides = sorted(session.scalars(query), key=lambda row: (row.local_date or "", row.started_at or ""), reverse=True)
    found: dict[float, float] = {}
    for ride in rides:
        percents = _blocks(ride.workout_json or "")
        if not percents or not ride.ftp_used or without_ftp(ride) or lowered(session, ride):
            continue
        for percent in sorted(percents, reverse=True):
            found.setdefault(percent, percent * ride.ftp_used / ftp)
    return tuple(found.items())


def without_ftp(ride: CompletedWorkout) -> bool:
    """P55: ridden by feel or as a first test, so `ftp_used` is only what its percentages are of."""
    return '"reference_watts"' in (ride.workout_json or "")


def _blocks(workout_json: str) -> set[float]:
    try:
        content = json.loads(workout_json)
        # A test is an effort that can't be repeated in training.
        steps = [] if content.get("test") else content["steps"]
        flat = [one for step in steps for one in step.get("steps", [step])]
        return {float(one["pct"]) for one in flat if one.get("role") == "work" and "pct" in one}
    except (AttributeError, KeyError, TypeError, ValueError):
        return set()


@dataclass(frozen=True)
class HardRide:
    """A threshold or VO2 max ride on the trainer."""

    day: date
    easier: bool
    """Finished at full intensity, and easier than expected (RPE-4)."""
    failed: bool
    """The ride was cut short or lowered as too hard."""


def new_ftp(rule: FtpSteps, ftp: float, rides: list[HardRide]) -> int | None:
    """Calculates a new FTP in whole watts (FTP-1 to FTP-3). The [rides] since the last change, oldest first."""

    def last(count: int) -> list[HardRide]:
        return rides[-count:] if len(rides) >= count else []

    easier, failed = last(rule.easier_rides), last(rule.failed_rides)
    new = ftp
    if failed and all(one.failed for one in failed):
        new = ceil(round(ftp * (100 - rule.percent) / 100, 6))
    elif easier and all(one.easier for one in easier):
        new = floor(round(ftp * (100 + rule.percent) / 100, 6))
    return None if new == ftp else int(new)


# --- Heart rate ---


@dataclass(frozen=True)
class Effort:
    """One easy workout with a heart rate."""

    day: date
    amount: float
    """Seconds per mile, or average watts."""
    hr: int
    seconds: float


def is_similar(rule: SimilarHeartRate, sport: str, one: Effort, other: Effort) -> bool:
    apart = abs(one.amount - other.amount)
    near = rule.run_pace_s_per_mi if sport == "run" else one.amount * rule.ride_power_percent / 100
    # A much longer workout isn't similar, because the heart rate drifts up over time.
    return apart <= near and one.seconds <= rule.longest_times * other.seconds


def hr_change(rule: SimilarHeartRate, sport: str, efforts: list[Effort], week: date) -> float | None:
    """How much higher the heart rate was in the week from [week], in %, or null if there is too little to compare
    (P38). [efforts] has only one sport, from `earlier_days` before that week to its end."""

    changes = []
    for one in efforts:
        if one.day < week:
            continue
        hrs = [other.hr for other in efforts if other.day < week and is_similar(rule, sport, one, other)]
        if len(hrs) >= rule.least_earlier:
            changes.append(100 * (one.hr / (sum(hrs) / len(hrs)) - 1))
    return sum(changes) / len(changes) if len(changes) >= rule.least_in_week else None
