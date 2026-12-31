"""How the texts of the server show distances and paces (UI-15). Everything is stored in meters and seconds, and paces
per mile and per 100 yards."""

import re
from dataclasses import dataclass
from math import floor

from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka.tables import UserStat

M_PER_MILE = 1609.344
M_PER_YARD = 0.9144
POOL_M = 25
YARDS = re.compile(r"(\d[\d,]*)(?:(-| and )(\d[\d,]*))? yd")


def clock(value: float) -> str:
    """For example 9:05 or 3:20:00."""
    whole = round(value)
    hours, rest = divmod(whole, 3600)
    return f"{hours}:{rest // 60:02}:{rest % 60:02}" if hours else f"{rest // 60}:{rest % 60:02}"


@dataclass(frozen=True)
class Units:
    metric: bool = False
    """Kilometers instead of miles."""
    metric_pool: bool = False
    """Meters instead of yards, for swims. A pool has its own unit."""

    @property
    def per_long(self) -> str:
        return " per km" if self.metric else " per mile"

    @property
    def per_short(self) -> str:
        return " per 100 m" if self.metric_pool else " per 100 yd"

    @property
    def long_name(self) -> str:
        return "km" if self.metric else "miles"

    @property
    def meters(self) -> float:
        """The length of a kilometer or a mile."""
        return 1000 if self.metric else M_PER_MILE

    def run_pace(self, per_mile: float) -> float:
        return per_mile / M_PER_MILE * 1000 if self.metric else per_mile

    def swim_pace(self, per_100_yd: float) -> float:
        return per_100_yd / M_PER_YARD if self.metric_pool else per_100_yd


def units(session: Session) -> Units:
    """The user's newest choice. Without one, miles and yards."""
    query = select(UserStat).where(UserStat.deleted.is_(False), UserStat.name.in_(("units", "pool")))
    chosen = {row.name: row.text for row in sorted(session.scalars(query), key=lambda row: (row.local_date, row.id))}
    return Units(chosen.get("units") == "metric", chosen.get("pool", "25yd") != "25yd")


def pool_meters(yards: float, whole: int) -> int:
    """As long as these yards, in whole there-and-back lengths (P58). A shorter distance is in single lengths."""
    to = whole if yards >= 100 else POOL_M
    return max(1, floor(yards * M_PER_YARD / to + 0.5)) * to


def in_meters(text: str, whole: int, is_test: bool = False) -> str:
    """A text of the library with its yards as meters. A test has the same numbers."""

    def meters(number: str) -> str:
        yards = int(number.replace(",", ""))
        if is_test:
            return number
        # A race distance doesn't have to be a whole number of lengths.
        return f"{pool_meters(yards, whole) if yards % POOL_M == 0 else round(yards * M_PER_YARD):,}"

    def one(found: re.Match[str]) -> str:
        last = "" if found[3] is None else found[2] + meters(found[3])
        return f"{meters(found[1])}{last} m"

    return YARDS.sub(one, text)
