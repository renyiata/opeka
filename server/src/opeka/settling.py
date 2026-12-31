"""The first days of a new user (CAL-25, CAL-26, P59), from the first start and the logs. The planner makes a plan of
it."""

from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, timedelta
from math import floor

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import fitness
from opeka.logged import Judge, Rated, average_power, logged, pace
from opeka.planned import by_id, rows
from opeka.planner import ENDURANCE, WEEK, Felt, Settling
from opeka.rules import Rules
from opeka.rules import SettlingIn as Rule
from opeka.tables import UserStat

SETTLING = "settling_in"
"""The sports whose value was unknown at the first start, on that day. `none` if every value was known."""
KEPT = "settling_kept"
"""ID of the logged workout whose plan change the user undid."""
VALUES = {"swim": "pool_pace_s_per_100yd", "bike": fitness.FTP, "run": fitness.EASY_PACE}


@dataclass(frozen=True)
class Newcomer:
    opening: date | None
    """The day of the first start, only for the very first plan (CAL-25)."""
    settling: Settling | None


def newcomer(session: Session, rules: Rules, started: date, carried: bool) -> Newcomer:
    """[started]: the Monday on which the plan begins."""
    answers = fitness.history(session, SETTLING, started)
    if not answers or rules.settling_in is None:
        return Newcomer(None, None)
    rule, since = rules.settling_in.values, date.fromisoformat(answers[-1].local_date)
    monday = since + timedelta(days=-since.weekday() % 7)
    until = monday + rule.weeks * WEEK
    opening = since if monday == started and not carried else None
    if until <= started:
        return Newcomer(opening, None)
    # A value that was entered in these weeks ends them. One that was entered later doesn't change them.
    unknown = (answers[-1].text or "").split()
    last = until - timedelta(days=1)
    sports = tuple(one for one in ENDURANCE if one in unknown and not fitness.history(session, VALUES[one], last))
    if not sports:
        return Newcomer(opening, None)
    kept = {
        row.text for row in session.scalars(select(UserStat).where(UserStat.name == KEPT, UserStat.deleted.is_(False)))
    }
    judge = Judge(session, rules, by_id(row for _, planned in rows(session) for row in planned))
    rated = [one for row in logged(session, since, until) if (one := judge.judge(row)) is not None]
    return Newcomer(opening, Settling(since, until, sports, tuple(felt(rule, rated, sports, kept))))


def felt(rule: Rule, rated: list[Rated], sports: Iterable[str], kept: set[str | None]) -> Iterable[Felt]:
    """What the workouts change, by sport. A workout without a rating changes nothing."""
    for sport in sports:
        easier = 0
        for one in rated:
            if one.sport != sport or one.difference is None:
                continue
            easier = easier + 1 if one.difference < -rule.easier.difference else 0
            if one.difference > rule.much_harder.difference:
                kind = "much_harder"
            elif one.difference > rule.harder.difference:
                kind = "harder"
            elif easier == rule.easier.in_a_row:
                kind = "easier"
            else:
                continue
            if one.row.id not in kept:
                yield Felt(one.row.id, one.day, sport, kind)


# --- The values after the first weeks ---


def _as_expected(rule: Rule, sessions: list[Rated], sport: str, new: Settling) -> list[Rated]:
    return [
        one
        for one in sessions
        if one.sport == sport
        and one.zone == "easy"
        and not one.brick
        and new.since <= one.day < new.until
        and one.difference is not None
        and one.difference <= rule.harder.difference
    ]


def first_pace(rule: Rule, sessions: list[Rated], new: Settling) -> float | None:
    """Seconds per mile: the slowest easy run that didn't feel harder than expected."""
    found = [mine for one in _as_expected(rule, sessions, "run", new) if (mine := pace(one.row)) is not None]
    return round(max(found)) if found else None


def first_ftp(session: Session, rule: Rule, sessions: list[Rated], new: Settling) -> tuple[int, int] | None:
    """The FTP in whole watts, and the average power it comes from. A steady ride that feels easy is at most at the top
    of the easy zone, so the real FTP is probably higher."""
    rides = [one for one in _as_expected(rule, sessions, "bike", new) if one.row.sport == "indoor_bike"]
    found = [power for one in rides if (power := average_power(session, one.row.id)) is not None]
    best = floor(max(found, default=0))
    return (floor(best * 100 / rule.ftp_from_percent), best) if best else None
