"""Raises the level automatically after months of steady training (CAL-30, P63), and checks whether the training time is
enough for the level and the race (CAL-29, P62)."""

import json
from collections.abc import Mapping
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import absence, fitness
from opeka.history import save_revision
from opeka.ids import uuid7
from opeka.library import read_stored
from opeka.logged import logged
from opeka.planned import by_id, rows
from opeka.planner import Part
from opeka.rules import Rules
from opeka.shape import LEVELS, Goal, first_week, goal_of, is_weekend_shorter
from opeka.tables import InjuryIllness, PlanChange, UserStat

WEEK = timedelta(weeks=1)
LEVEL = "level"
LEVEL_UP = "level_up"
"""The user stat that marks an automatic change. Its value is the new level, and the same day also has a new `level`."""

type Available = Mapping[tuple[bool, Part], float]
"""Available training minutes by (is_weekend, part_of_day)."""


@dataclass(frozen=True)
class WeekKept:
    """One finished week."""

    monday: date
    planned: int
    done: int
    away: bool = False
    """The user was ill, injured or travelling in it."""


def good_months(rules: Rules, level: str, weeks: list[WeekKept], since: date, today: date) -> int:
    """How many months count toward the next level so far, at most as many as it needs. A week belongs to the month of
    its Thursday."""
    rule = rules.level_up
    needed = 0 if rule is None else getattr(rule.values.months, level, 0)
    if rule is None or not needed:
        return 0
    first = since - timedelta(days=since.weekday())
    months: dict[tuple[int, int], list[WeekKept]] = {}
    for week in weeks:
        thursday = week.monday + timedelta(days=3)
        months.setdefault((thursday.year, thursday.month), []).append(week)
    count = 0
    for (year, month), found in sorted(months.items()):
        start = date(year, month, 1)
        opens = start + timedelta(days=(3 - start.weekday()) % 7 - 3)
        following = date(year + month // 12, month % 12 + 1, 1)
        closes = following + timedelta(days=(3 - following.weekday()) % 7 - 3)
        if opens < first or closes > today:
            continue
        counted = [week for week in found if not week.away and week.planned]
        missed = sum(week.done * 100 < week.planned * rule.values.trained_percent for week in counted)
        if missed and missed == len(counted) and missed * WEEK == closes - opens:
            count = 0
        elif missed > rule.values.missed_weeks:
            count = max(0, count - 1)
        elif len(counted) - missed >= rule.values.missed_weeks:
            count += 1
    return min(count, needed)


def weekly(available: Available) -> tuple[float, int, float]:
    """The minutes of a week with one rest day (CAL-21), how many workouts fit, and the longest one."""
    shorter = is_weekend_shorter((weekend, minutes) for (weekend, _), minutes in available.items())
    days = {False: 5 if shorter else 4, True: 1 if shorter else 2}
    return (
        sum(days[weekend] * minutes for (weekend, _), minutes in available.items()),
        sum(days[weekend] for (weekend, _), minutes in available.items() if minutes),
        max(available.values(), default=0.0),
    )


def fits(rules: Rules, level: str, available: Available) -> bool:
    """Whether the first week of this level fits the training time."""
    first = first_week(rules, level)
    if first is None:
        return True
    minutes, count, longest = weekly(available)
    needed = sum(first.minutes.values())
    sessions = sum(max(1, one) for one in first.sessions.values())
    return needed <= minutes and sessions <= count and max(first.longest.values()) <= longest


def is_time_short(rules: Rules, goal: Goal, available: Available) -> bool:
    """Whether the time is too short for the highest week or the longest ride of this distance (P62)."""
    if rules.advice is None or rules.distances is None or goal.kind == "none":
        return False
    distance, share = getattr(rules.distances.values, goal.distance), rules.advice.values.least_time_percent / 100
    minutes, _, longest = weekly(available)
    return bool(minutes < share * distance.hours * 60 or longest < share * distance.longest.bike_minutes)


DISTANCE_TEXT = {"sprint": "a Sprint", "olympic": "an Olympic", "half": "a 70.3", "full": "a 140.6"}


def time_note(rules: Rules, goal: Goal, available: Available) -> str | None:
    """How the training time limits the plan, as a note in the monthly review. It has no effect on the plan."""
    if rules.level_up is None:
        return None
    if weekly(available)[1] < 4:
        return "Just so you know: your time to train holds fewer than four workouts a week, so the sports take turns."
    following = next_level(goal.level)
    if following is not None and not fits(rules, following, available):
        return (
            f"Just so you know: your current time to train fits the {goal.level} level. "
            f"The {following} level needs more, so your plan stays at this one."
        )
    if is_time_short(rules, goal, available):
        return (
            f"Just so you know: a full plan for {DISTANCE_TEXT[goal.distance]} has longer weeks than your current "
            "time to train. Yours makes the most of the time you have."
        )
    return None


def next_level(level: str) -> str | None:
    at = LEVELS.index(level) + 1
    return LEVELS[at] if at < len(LEVELS) else None


def update(session: Session, today: date) -> None:
    """Saves the next level once it is reached. The plan follows on the next Monday (CAL-20)."""
    from opeka import plans  # Imported here, because the reviews import this module.

    current = plans.newest(session, "approved")
    library = None if current is None else read_stored(session, current.library_version_id)
    if current is None or library is None or library.rules.rules.level_up is None:
        return
    rules, goal, needed = library.rules.rules, goal_of(current.inputs_json), 0
    said = fitness.history(session, LEVEL, today)
    level = said[-1].text if said else goal.level
    following = next_level(level or goal.level)
    if level is None or following is None or level != goal.level:
        return
    if library.rules.rules.level_up is not None:
        needed = getattr(library.rules.rules.level_up.values.months, level)
    # Entering the same level again changes nothing.
    since = date.fromisoformat(said[-1].local_date) if said else None
    for one in reversed(said):
        if one.text != level:
            break
        since = date.fromisoformat(one.local_date)
    first = min((date.fromisoformat(row.local_date or "") for row in logged(session, date.min, today)), default=None)
    if first is None:
        return
    # An undo on the same day starts the count again too.
    raised = [date.fromisoformat(one.local_date) for one in fitness.history(session, LEVEL_UP, today)]
    since = max([first, *raised, *([] if since is None else [since])])
    if good_months(rules, level, kept(session, rules, since, today), since, today) < needed:
        return
    if not fits(rules, following, available_of(current.inputs_json)):
        return
    for name in (LEVEL, LEVEL_UP):
        values: dict[str, Any] = {"value": None, "weight_unit": None, "deleted": False, "revision_id": ""}
        row = UserStat(id=uuid7(), name=name, local_date=today.isoformat(), text=following, **values)
        session.add(row)
        from opeka.reviews import SERVER_DEVICE, server_device

        server_device(session)
        save_revision(session, row, SERVER_DEVICE, None)
    session.flush()


def available_of(inputs_json: str) -> Available:
    return {(weekend, part): minutes for weekend, part, minutes in json.loads(inputs_json)["available"]}


def kept(session: Session, rules: Rules, since: date, today: date) -> list[WeekKept]:
    """Every whole week from this day on: what was planned, where it was moved, and how much was done."""
    monday = since - timedelta(days=since.weekday())
    end = today - timedelta(days=today.weekday())
    planned = [row for _, found in rows(session) for row in found]
    changes = {row.id: row for row in session.scalars(select(PlanChange).where(PlanChange.deleted.is_(False)))}
    mine: dict[int, PlanChange] = {}
    for key, row in by_id(planned).items():
        if key in changes:
            mine[id(row)] = changes[key]
    due: dict[date, int] = {}
    for row in planned:
        change = mine.get(id(row))
        if row.sport == "race" or change is not None and change.removed:
            continue
        day = date.fromisoformat(change.local_date if change is not None and change.local_date else row.local_date)
        week = day - timedelta(days=day.weekday())
        due[week] = due.get(week, 0) + 1
    done: dict[date, int] = {}
    for log in logged(session, monday, end):
        day = date.fromisoformat(log.local_date or "")
        week = day - timedelta(days=day.weekday())
        done[week] = done.get(week, 0) + 1
    marks = session.scalars(select(InjuryIllness).where(InjuryIllness.deleted.is_(False))).all()
    away = [_span(session, rules, row, today) for row in marks]
    weeks = []
    while monday < end:
        is_away = any(first < monday + WEEK and last >= monday for first, last in away)
        weeks.append(WeekKept(monday, due.get(monday, 0), done.get(monday, 0), is_away))
        monday += WEEK
    return weeks


def _span(session: Session, rules: Rules, row: InjuryIllness, today: date) -> tuple[date, date]:
    """The first and last day that this prevented training. An injury lasts until its ratings say it healed."""
    start = date.fromisoformat(row.start_date)
    if row.kind != "injury":
        return start, today if row.end_date is None else date.fromisoformat(row.end_date)
    day, severity = (absence.ratings(session, row) or [(start, 0)])[-1]
    healed = 0 if rules.injury is None else rules.injury.values.healed_at_most
    return start, today if severity > healed else day
