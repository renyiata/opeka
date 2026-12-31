import re
import shutil
from dataclasses import replace
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import func, select
from sqlalchemy.orm import Session

from opeka import library as library_module
from opeka.app import create_app
from opeka.config import Config
from opeka.library import Invalid, Library, LibraryState, read_library
from opeka.server import open_server
from opeka.tables import LibraryVersion

REPOSITORY = Path(__file__).parents[2]
REAL = REPOSITORY / "library"


@pytest.fixture
def folder(tmp_path: Path) -> Path:
    """A copy of the real library, to break."""
    return Path(shutil.copytree(REAL, tmp_path / "library"))


def change(folder: Path, file: str, old: str, new: str) -> None:
    path = folder / file
    text = path.read_text()
    assert old in text
    path.write_text(text.replace(old, new, 1))


def start(config: Config, folder: Path) -> LibraryState:
    with open_server(replace(config, library_dir=folder)) as server:
        return server.library


def stored(config: Config) -> int:
    with open_server(config) as server, Session(server.engine) as session:
        return session.scalar(select(func.count()).select_from(LibraryVersion)) or 0


@pytest.fixture(scope="module")
def real() -> Library:
    return read_library(REAL)


# LIB-1, LIB-6
def test_the_real_library_is_valid(real: Library) -> None:
    assert len(list(real.items())) == 34
    assert len(real.drills.swim.drills) == 17


# LIB-5
def test_every_rule_has_evidence_and_real_requirements(real: Library) -> None:
    evidence = set(re.findall(r"^\| (E-[A-Z-]+)", (REPOSITORY / "docs/evidence.md").read_text(), re.MULTILINE))
    requirements = set(re.findall(r"\b[A-Z]+-\d+\b", (REPOSITORY / "docs/requirements.md").read_text()))
    rules = real.rules.rules
    for name in type(rules).model_fields:
        rule = getattr(rules, name)
        assert rule.evidence in evidence, name
        assert set(rule.requirements) <= requirements, name


# LIB-7: a plan made before a rule existed still needs its own library
def test_a_library_from_before_the_heart_rate_rule_is_readable(real: Library) -> None:
    assert real.rules.rules.zones_bike_hr is not None
    content = real.model_dump(mode="json", by_alias=True)
    for name in ("P29-ZONES-BIKE-HR", "P30-POOL-PACE", "P31-MAX-HR-ESTIMATE"):
        del content["rules"]["rules"][name]
    old = Library.model_validate(content).rules.rules
    assert (old.zones_bike_hr, old.pool_pace, old.max_hr_estimate) == (None, None, None)


def test_the_milestones_match_the_requirements(real: Library) -> None:
    text = (REPOSITORY / "docs/requirements.md").read_text()
    for week, goal in real.rules.rules.milestones.values.items():
        if week > 1:
            sessions = "/".join(str(count) for count in goal.sessions)
            minutes = " / ".join(f"{part:g}" for part in goal.minutes)
            assert re.search(rf"^\| {week} \| {sessions} \| [\d.]+ \| {re.escape(minutes)} \|", text, re.MULTILINE), (
                week
            )


# LIB-6
@pytest.mark.parametrize(
    ("file", "old", "new", "problem"),
    [
        ("rules.yaml", "    status: decided", "    status: proposed", "status"),
        ("rules.yaml", "endurance: 75", "endurance: 95", "zones must rise"),
        ("rules.yaml", "endurance: 129", "endurance: 100", "zones must get faster"),
        ("rules.yaml", "10: 140", "11: 140", "STRESS-PER-HOUR"),
        ("rules.yaml", "run_after_bike_percent_slower: 5", "run_after_bike_percent_slowr: 5", "slowr"),
        ("rules.yaml", "build: [17, 22]", "build: [18, 22]", "build must start in week 17"),
        ("rules.yaml", "bike: [1, 13,", "bike: [4, 13,", "no test may fall in a recovery week"),
        ("rules.yaml", "bike: [1, 13,", "bike: [5, 13,", "only one test in a week"),
        ("rules.yaml", "id: LIMITS", "id: LIMIT", "LIMITS"),
        ("rules.yaml", "id: LIMITS", "id: CALENDAR", "CALENDAR is there twice"),
        ("rules.yaml", "10: bike-tempo-3", "10: bike-tempo-9", "week 10: there is no bike workout bike-tempo-9"),
        (
            "rules.yaml",
            "10: bike-tempo-3",
            "10: bike-threshold-3",
            "week 10: bike-threshold-3 is not meant for this phase",
        ),
        ("rules.yaml", "swim: 1, bike: 2, run: 2", "swim: 1, swim: 3, bike: 2, run: 2", "swim is there twice"),
        ("rules.yaml", "no_extra: 2, hold_all: 3", "no_extra: 3, hold_all: 3", "more warnings"),
        ("rules.yaml", "rules:", "rules: [", "rules.yaml"),
        ("workouts/bike.yaml", "status: approved", "status: draft", "status"),
        ("workouts/bike.yaml", "pct: [76, 84]", "pct: [76, 95]", "76-95% is outside tempo"),
        ("workouts/bike.yaml", "pct: [95, 105]", "pct: [95, 160]", "less than or equal to 150"),
        ("workouts/bike.yaml", "minutes: [20, 45]", "minutes: [45, 20]", "the range must rise"),
        ("workouts/bike.yaml", "id: bike-long", "id: bike-longer", "there is no ride bike-long"),
        ("workouts/bike.yaml", "id: bike-long", "id: run-long", "run-long is there twice"),
        ("workouts/run.yaml", "test: P5-TEST-RUN", "test: LIMITS", "LIMITS is not a test rule"),
        ("workouts/swim.yaml", "yards: [50, 300]", "yards: [50, 310]", "whole lengths of 25 yd"),
        ("workouts/swim.yaml", "[600, 3], [700, 3]", "[600, 3], [700, 4]", "distance and effort at once"),
        ("workouts/swim.yaml", "[[500, 3], [600", "[[550, 3], [600", "P2-SWIM-EFFORT"),
        ("drills/swim.yaml", "drills: [bobs, front-float,", "drills: [front-float,", "in a stage: bobs"),
        ("drills/swim.yaml", "sources: [usms-pull]", "sources: [not-a-source]", "unknown sources: not-a-source"),
    ],
)
def test_a_mistake_is_found(folder: Path, file: str, old: str, new: str, problem: str) -> None:
    change(folder, file, old, new)
    with pytest.raises(Invalid) as found:
        read_library(folder)
    assert problem in str(found.value)


def test_a_missing_file_is_found(folder: Path) -> None:
    (folder / "workouts/run.yaml").unlink()
    with pytest.raises(Invalid, match="workouts/run.yaml: can't be read"):
        read_library(folder)


# LIB-4
def test_the_library_is_stored_once(ready: Config, folder: Path) -> None:
    first = start(ready, folder)
    second = start(ready, folder)
    assert first.status == second.status == "ok"
    assert first.active is not None and second.active is not None
    assert first.active.id == second.active.id
    assert first.active.content == second.active.content == read_library(folder)
    assert stored(ready) == 1


# LIB-6: "An invalid rules file is rejected and the last good version stays active."
def test_an_invalid_file_keeps_the_last_good_library(
    ready: Config, folder: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    alerts: list[str] = []

    def notify(_: Config, message: str) -> bool:
        alerts.append(message)
        return True

    monkeypatch.setattr(library_module, "notify", notify)
    good = start(ready, folder)
    assert alerts == []
    change(folder, "rules.yaml", "percent: 5,", "percent: five,")
    change(folder, "workouts/bike.yaml", "version: 5", "version: 6")
    rejected = start(ready, folder)
    assert rejected.status == "rejected"
    assert rejected.active == good.active
    assert len(alerts) == 1
    assert stored(ready) == 1


def test_a_new_version_replaces_the_old_one_and_both_are_kept(ready: Config, folder: Path) -> None:
    first = start(ready, folder)
    change(folder, "workouts/bike.yaml", "version: 5", "version: 6")
    change(folder, "workouts/bike.yaml", "minutes: [20, 45]", "minutes: [20, 40]")
    second = start(ready, folder)
    assert second.status == "ok"
    assert first.active is not None and second.active is not None
    assert first.active.id != second.active.id
    assert second.active.content.workouts.bike.version == 6
    assert stored(ready) == 2


# LIB-4: a version always means the same content
def test_a_change_without_a_new_version_is_rejected(ready: Config, folder: Path) -> None:
    first = start(ready, folder)
    change(folder, "workouts/bike.yaml", "minutes: [20, 45]", "minutes: [20, 40]")
    second = start(ready, folder)
    assert second == LibraryState(first.active, "rejected")


def test_a_comment_needs_no_new_version(ready: Config, folder: Path) -> None:
    start(ready, folder)
    change(folder, "rules.yaml", "schema: 1", "# A test comment\nschema: 1")
    assert start(ready, folder).status == "ok"
    assert stored(ready) == 1


def test_the_server_works_without_a_library(ready: Config, tmp_path: Path) -> None:
    state = start(ready, tmp_path / "missing")
    assert state == LibraryState(None, "none")


@pytest.mark.parametrize("broken", [False, True])
def test_health_shows_the_library(ready: Config, folder: Path, broken: bool) -> None:
    start(ready, folder)
    if broken:
        (folder / "rules.yaml").write_text("")
    with TestClient(create_app(lambda: open_server(replace(ready, library_dir=folder)))) as client:
        answer: Any = client.get("/api/v1/health")
    assert answer.status_code == 200
    assert answer.json()["library"] == ("rejected" if broken else "ok")


def test_check_library(folder: Path, capsys: pytest.CaptureFixture[str], monkeypatch: pytest.MonkeyPatch) -> None:
    from opeka.__main__ import main

    monkeypatch.setenv("OPEKA_LIBRARY_DIR", str(folder))
    monkeypatch.setattr("sys.argv", ["opeka", "check-library"])
    assert main() == 0
    change(folder, "rules.yaml", "    status: decided", "    status: proposed")
    assert main() == 1
    assert "ZONES-BIKE.status" in capsys.readouterr().err


# CAL-7, CAL-9, CAL-11: the layout of a full week
def test_the_week_layout_protects_the_legs(real: Library) -> None:
    layout = real.rules.rules.week_layout.values
    names = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    days = [[slot for slot in (getattr(layout, name).morning, getattr(layout, name).evening) if slot] for name in names]
    order = ("run", "bike", "ride", "swim", "body")
    heavy = {"run_hard", "run_3_easy", "long_run", "bike_hard", "long_ride_or_brick", "lower_body"}
    for number, day in enumerate(days):
        ranks = [next(rank for rank, sport in enumerate(order) if sport in slot) for slot in day]
        assert ranks == sorted(ranks), names[number]
        if {"run_hard", "long_run"} & set(day):
            assert not heavy & set(days[number - 1]), names[number]
    # CAL-21, CAL-7: a full rest day, and a day between the hard run and the hard ride
    assert days[0] == []
    hard = [next(at for at, day in enumerate(days) if slot in day) for slot in ("run_hard", "bike_hard")]
    assert hard[1] - hard[0] >= 2


# CAL-6, CAL-7
def test_no_hard_workout_is_planned_in_a_plain_recovery_week(real: Library) -> None:
    rules = real.rules.rules
    calendar = rules.calendar.values
    allowed = {23, 28, 36}  # P24 and P8: short sharpening
    easy = (set(calendar.recovery_weeks) | {29}) - allowed
    assert not easy & set(rules.workouts.values.long_ride)
    for slot, tests in (
        (rules.workouts.values.bike_hard, calendar.test_weeks.bike),
        (rules.workouts.values.run_hard, (*calendar.test_weeks.run, *calendar.test_weeks.bike)),
    ):
        assert not (easy | set(tests)) & set(slot)
        assert all(slot[week].endswith("-sharpen") for week in allowed)
    assert (
        sum(getattr(rules.race_week.values, day).minutes for day in ("tuesday", "wednesday", "thursday", "friday"))
        == 145
    )


# LIB-8: the reader is an athlete, who knows nothing about how the app is built or planned
def test_the_text_for_the_athlete_never_talks_about_the_project(real: Library) -> None:
    texts = [text for item in real.items() for text in (item.name, item.purpose, item.how)]
    for file in (real.drills.swim, real.drills.run):
        texts += file.rules
        for drill in file.drills:
            texts += [drill.name, drill.amount, drill.why, drill.ready_when or "", *drill.how, *drill.feel]
            texts += [text for one in drill.mistakes for text in (one.wrong, one.fix)]
    words = r"requirement|example workout|planner|the plan\b|the app|\brule|milestone|\bphase|\b[ABC] race|[A-Z]{2,}-\d"
    assert len(texts) > 300
    assert not [text for text in texts if re.search(words, text)]
