"""Runs the daily backup and the weekly review inside the server process (SYS-11, REV-1)."""

import asyncio
import logging
from collections.abc import Awaitable, Callable
from datetime import UTC, datetime, time, timedelta

from opeka.backup import DUE_AFTER, LATE_AFTER, backup_age, make_backup
from opeka.clock import home
from opeka.config import Config
from opeka.notify import notify

log = logging.getLogger("opeka")

BACKUP_TIME = time(2, 0)
# All attempts fall before a copy of the storage at about 2:30.
ATTEMPTS = 3
RETRY_AFTER = timedelta(minutes=10)
LONGEST_SLEEP_S = 60.0


def _now() -> datetime:
    return datetime.now(UTC)


def next_backup_time(after: datetime) -> datetime:
    """The next 2:00 AM at home, in UTC. On the night clocks go forward that is 3:00 AM, because 2:00 is skipped."""
    day = after.astimezone(home()).date()
    while True:
        due = datetime.combine(day, BACKUP_TIME, home()).astimezone(UTC)
        if due > after:
            return due
        day += timedelta(days=1)


async def keep_backed_up(
    config: Config,
    now: Callable[[], datetime] = _now,
    sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
) -> None:
    """Never returns. A failure is reported, and the next day is tried as usual."""
    try:
        age = backup_age(config, now())
    except OSError:
        age = None
    if age is None or age >= DUE_AFTER:
        if age is not None and age > LATE_AFTER:
            await asyncio.to_thread(notify, config, "A scheduled backup was missed. Making one now.")
        await _back_up(config, now, sleep)
    while True:
        due = next_backup_time(now())
        # Short sleeps, so a changed clock or a paused machine delays the backup by a minute at most.
        while (left := (due - now()).total_seconds()) > 0:
            await sleep(min(left, LONGEST_SLEEP_S))
        await _back_up(config, now, sleep)


async def daily(
    action: Callable[[], None],
    now: Callable[[], datetime] = _now,
    sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
) -> None:
    """Never returns. Soon after each midnight at home, so the weekly review is there as Monday begins (REV-1)."""
    day = now().astimezone(home()).date()
    while True:
        await sleep(LONGEST_SLEEP_S)
        today = now().astimezone(home()).date()
        if today != day:
            day = today
            await asyncio.to_thread(action)


async def _back_up(config: Config, now: Callable[[], datetime], sleep: Callable[[float], Awaitable[None]]) -> None:
    for attempt in range(1, ATTEMPTS + 1):
        try:
            await asyncio.to_thread(make_backup, config, now())
            return
        except Exception as error:
            log.error("Backup attempt %d of %d failed: %s", attempt, ATTEMPTS, error)
        if attempt < ATTEMPTS:
            await sleep(RETRY_AFTER.total_seconds())
    await asyncio.to_thread(notify, config, "The backup failed. Check the server.")
