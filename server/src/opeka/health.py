"""Injury, illness and breaks: what they change in the plan (PAIN-1 to PAIN-4, STR-9, P41 and P42).

This module only calculates. absence.py reads the records.
"""

from dataclasses import dataclass
from datetime import date, timedelta
from math import ceil

from opeka.rules import Break
from opeka.rules import Injury as InjuryRule


@dataclass(frozen=True)
class Injury:
    name: str
    """The name in a sentence, as in "because of your left knee"."""
    location: str | None
    ratings: tuple[tuple[date, int], ...]
    """The ratings, oldest first, one a day, from the day it was logged for. A day without a rating keeps the last one.
    """
    stopped: tuple[tuple[str, date], ...] = ()
    """The sports that were cut short because of it, and when."""
    cleared: date | None = None


@dataclass(frozen=True)
class Illness:
    start: date
    well: date | None = None
    fever: bool = False
    """A fever or chest symptoms. Then the user has to be cleared too."""
    cleared: date | None = None


@dataclass(frozen=True)
class Stop:
    """A workout was stopped for an injury or illness that isn't logged yet."""

    sport: str
    day: date
    reason: str


@dataclass(frozen=True)
class Health:
    injuries: tuple[Injury, ...]
    illnesses: tuple[Illness, ...]
    stops: tuple[Stop, ...]
    ahead: date
    """Nobody knows when an open one ends. The plan stays easy until this day, which moves on every week."""


@dataclass(frozen=True)
class Away:
    """A break in one sport: from the first missed workout to the day of the next training, or to today."""

    sport: str
    missed: date
    back: date

    @property
    def days(self) -> int:
        return (self.back - self.missed).days


@dataclass(frozen=True)
class Span:
    kind: str
    """`hard` stops hard workouts, `growth` stops increases, and `test` stops tests."""
    sport: str
    """A sport, or `all`."""
    start: date
    until: date
    """The first day after the span."""
    reason: str

    def covers(self, kind: str, sport: str, first: date, end: date) -> bool:
        return self.kind == kind and self.sport in (sport, "all") and self.start < end and first < self.until


@dataclass(frozen=True)
class Stage:
    """One stage of the way back after a break."""

    sport: str
    start: date
    until: date
    percent: float
    easy: bool
    slower: float


def low_since(injury: Injury, rule: InjuryRule) -> date | None:
    """The day since which it has been low enough without a higher rating. Null if it isn't."""
    found = None
    for day, rating in injury.ratings:
        found = None if rating > rule.healed_at_most else found or day
    return found


def healed(injury: Injury, rule: InjuryRule) -> date | None:
    """The day it had been low for long enough (PAIN-4). This needs a rating on that day or later: an injury never heals
    because nobody answered."""
    found = None
    for day, rating in injury.ratings:
        found = None if rating > rule.healed_at_most else found or day
        if found is not None and (day - found).days >= rule.healed_days:
            return day
    return None


def spans(health: Health | None, rule: InjuryRule | None) -> list[Span]:
    if health is None or rule is None:
        return []
    found = [Span("hard", one.sport, one.day, health.ahead, one.reason) for one in health.stops]
    for ill in health.illnesses:
        end = ill.cleared if ill.fever else ill.well
        found.append(Span("hard", "all", ill.start, end or health.ahead, "your illness"))
    for one in health.injuries:
        over = healed(one, rule)
        high = next((day for day, rating in one.ratings if rating > rule.healed_at_most), None)
        first: dict[str, date] = {}
        for sport, day in one.stopped:
            first[sport] = min(day, first.get(sport, day))
        if high is not None:
            if one.location in rule.other_sport_locations:
                first["run"] = min(high, first.get("run", high))
            found.append(Span("growth", "run", high, over or health.ahead, one.name))
            ready = (low_since(one, rule) or health.ahead) + timedelta(weeks=rule.run_test_weeks)
            found.append(Span("test", "run", high, ready, one.name))
        cleared = one.cleared if over is not None else None
        found += [Span("hard", sport, day, cleared or health.ahead, one.name) for sport, day in first.items()]
    return found


def is_long(away: Away, rule: Break) -> bool:
    return away.days > rule.long_after_days


def is_real(away: Away, rule: Break) -> bool:
    """Whether the break was long enough to change the volume."""
    return away.days > rule.full_volume_days


def slower(away: Away, rule: Break) -> float:
    return max((one for days, one in rule.slower_percent_from_days.items() if days <= away.days), default=0.0)


def stages(away: Away, rule: Break) -> list[Stage]:
    """The stages in "Returning from a break"."""
    if not is_real(away, rule):
        return [Stage(away.sport, away.back, away.back + timedelta(days=away.days), 100, easy=True, slower=0)]
    part = rule.long if is_long(away, rule) else rule.medium
    length = ceil(round(away.days * part.stage_share, 2))
    if is_long(away, rule):
        length = min(length, rule.long.stage_max_weeks * 7)
    result = []
    start = away.back
    for percent in part.volume_percent:
        until = start + timedelta(days=length)
        # After a long break, hard work waits for the test.
        easy = is_long(away, rule) or percent < rule.hard_from_volume_percent
        result.append(Stage(away.sport, start, until, percent, easy, slower(away, rule)))
        start = until
    return result
