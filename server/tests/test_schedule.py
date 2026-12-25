import asyncio
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from threading import Thread

import pytest

from opeka import schedule
from opeka.backup import Backup, list_backups, make_backup
from opeka.clock import home as zone
from opeka.config import Config
from opeka.notify import notify
from opeka.schedule import daily, keep_backed_up, next_backup_time


def home(*parts: int) -> datetime:
    return datetime(*parts, tzinfo=zone()).astimezone(UTC)  # type: ignore[arg-type,misc]


# SYS-11
@pytest.mark.parametrize(
    ("after", "expected"),
    [
        (home(2027, 1, 10, 1, 59), datetime(2027, 1, 10, 8, 0, tzinfo=UTC)),
        (home(2027, 1, 10, 2, 0), datetime(2027, 1, 11, 8, 0, tzinfo=UTC)),
        (home(2027, 7, 1, 12, 0), datetime(2027, 7, 2, 7, 0, tzinfo=UTC)),
        # March 14, 2027: 2:00 is skipped, so it runs at 3:00 CDT.
        (home(2027, 3, 13, 12, 0), datetime(2027, 3, 14, 8, 0, tzinfo=UTC)),
        (home(2027, 3, 14, 3, 0), datetime(2027, 3, 15, 7, 0, tzinfo=UTC)),
        # November 7, 2027: 1:00 to 2:00 happens twice, 2:00 once.
        (home(2027, 11, 6, 12, 0), datetime(2027, 11, 7, 8, 0, tzinfo=UTC)),
        (home(2027, 11, 7, 2, 0), datetime(2027, 11, 8, 8, 0, tzinfo=UTC)),
    ],
)
def test_the_next_backup_is_at_2_am_at_home(after: datetime, expected: datetime) -> None:
    assert next_backup_time(after) == expected


class Stop(BaseException):
    """Ends the endless schedule."""


class Clock:
    def __init__(self, start: datetime, end: datetime) -> None:
        self.time = start
        self.end = end

    def now(self) -> datetime:
        return self.time

    async def sleep(self, seconds: float) -> None:
        self.time += timedelta(seconds=seconds)
        if self.time > self.end:
            raise Stop


def run_schedule(
    config: Config, monkeypatch: pytest.MonkeyPatch, start: datetime, end: datetime, make: Callable[..., Backup]
) -> list[str]:
    alerts: list[str] = []
    monkeypatch.setattr(schedule, "notify", lambda config, message: alerts.append(message))
    monkeypatch.setattr(schedule, "make_backup", make)
    clock = Clock(start, end)
    with pytest.raises(Stop):
        asyncio.run(keep_backed_up(config, clock.now, clock.sleep))
    return alerts


def test_one_backup_a_day_across_both_clock_changes(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    for start in (home(2027, 3, 12, 12, 0), home(2027, 11, 5, 12, 0)):
        for found in list_backups(ready):
            found.path.unlink()
        make_backup(ready, start - timedelta(hours=1))
        alerts = run_schedule(ready, monkeypatch, start, start + timedelta(days=4), make_backup)
        times = [found.made_at.astimezone(zone()) for found in reversed(list_backups(ready))][1:]
        assert [time.date() for time in times] == [(start + timedelta(days=n)).date() for n in range(1, 5)]
        assert {time.hour for time in times} <= {2, 3}
        assert alerts == []


def test_a_missed_backup_is_made_and_reported_at_startup(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    start = home(2027, 1, 10, 12, 0)
    make_backup(ready, start - timedelta(days=3))
    alerts = run_schedule(ready, monkeypatch, start, start + timedelta(hours=1), make_backup)
    assert list_backups(ready)[0].made_at == start
    assert alerts == ["A scheduled backup was missed. Making one now."]


def test_a_recent_backup_is_not_repeated_at_startup(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    start = home(2027, 1, 10, 12, 0)
    make_backup(ready, start - timedelta(hours=10))
    assert run_schedule(ready, monkeypatch, start, start + timedelta(hours=1), make_backup) == []
    assert len(list_backups(ready)) == 1


def test_a_failure_is_retried_before_the_storage_is_copied(ready: Config, monkeypatch: pytest.MonkeyPatch) -> None:
    start = home(2027, 1, 10, 1, 0)
    make_backup(ready, start - timedelta(hours=1))
    attempts: list[datetime] = []

    def fail_twice(config: Config, now: datetime) -> Backup:
        attempts.append(now)
        if len(attempts) < 3:
            raise OSError("invented failure")
        return make_backup(config, now)

    assert run_schedule(ready, monkeypatch, start, start + timedelta(hours=3), fail_twice) == []
    assert [time.astimezone(zone()).strftime("%H:%M") for time in attempts] == ["02:00", "02:10", "02:20"]


def test_after_a_failed_night_there_is_one_alert_and_the_next_night_works(
    ready: Config, monkeypatch: pytest.MonkeyPatch
) -> None:
    start = home(2027, 1, 10, 1, 0)
    make_backup(ready, start - timedelta(hours=1))

    def fail_first_night(config: Config, now: datetime) -> Backup:
        if now < start + timedelta(hours=12):
            raise OSError("invented failure")
        return make_backup(config, now)

    alerts = run_schedule(ready, monkeypatch, start, start + timedelta(hours=30), fail_first_night)
    assert alerts == ["The backup failed. Check the server."]
    assert list_backups(ready)[0].made_at == home(2027, 1, 11, 2, 0)


def test_an_alert_reaches_ntfy(config: Config) -> None:
    received: list[tuple[str, str | None, bytes]] = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self) -> None:
            body = self.rfile.read(int(self.headers["Content-Length"]))
            received.append((self.path, self.headers["Authorization"], body))
            self.send_response(200)
            self.end_headers()

        def log_message(self, format: str, *args: object) -> None:
            pass

    with HTTPServer(("127.0.0.1", 0), Handler) as ntfy:
        Thread(target=ntfy.handle_request).start()
        url = f"http://127.0.0.1:{ntfy.server_port}/invented-topic"
        assert notify(Config(config.data_dir, config.backup_dir, url, "invented-token"), "The backup failed.")
    assert received == [("/invented-topic", "Bearer invented-token", b"The backup failed.")]


def test_a_failed_alert_is_only_logged(config: Config, caplog: pytest.LogCaptureFixture) -> None:
    unreachable = Config(config.data_dir, config.backup_dir, "http://127.0.0.1:1/secret-topic", "secret-token")
    assert not notify(unreachable, "The backup failed.")
    assert not notify(config, "The backup failed.")
    assert "secret" not in caplog.text
    assert "secret-token" not in repr(unreachable)


def test_settings_come_from_the_environment() -> None:
    assert Config.from_env({}) == Config(Path("/data"), Path("/backups"))
    assert Config.from_env({"OPEKA_NTFY_URL": ""}).ntfy_url is None


# REV-1: soon after midnight at home, across both clock changes
@pytest.mark.parametrize("start", [home(2027, 3, 12, 12, 0), home(2027, 11, 5, 12, 0)])
def test_the_review_runs_once_as_each_day_begins(start: datetime) -> None:
    clock = Clock(start, start + timedelta(days=4))
    times: list[datetime] = []
    with pytest.raises(Stop):
        asyncio.run(daily(lambda: times.append(clock.now().astimezone(zone())), clock.now, clock.sleep))
    assert [time.date() for time in times] == [(start + timedelta(days=n)).date() for n in range(1, 5)]
    assert all(time.hour == 0 for time in times)
