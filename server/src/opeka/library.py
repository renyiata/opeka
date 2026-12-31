"""The rules, workouts and drills in library/ (LIB-1 to LIB-6). The format is described in library/README.md.

The files are checked as one set. Only a set without any error is stored, and the newest stored set is the one in
use.
"""

import hashlib
import json
import logging
from collections.abc import Iterable, Iterator
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Annotated, Any, Literal

import yaml
from pydantic import AfterValidator, BeforeValidator, Field, ValidationError, model_validator
from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka.config import Config
from opeka.ids import uuid7
from opeka.notify import notify
from opeka.rules import LAST_WEEK, Phases, Rpe, Rules, Strict, Zone
from opeka.tables import LibraryVersion

log = logging.getLogger("opeka")

SPORTS = ("bike", "run", "swim", "brick")
DRILL_SPORTS = ("swim", "run")
POOL_YARDS = 25
MAX_PCT = 150
"""docs/trainer.md: above this, TargetGuard needs a confirmation."""


class Invalid(Exception):
    """The problems in the files, one line for each."""

    def __init__(self, problems: Iterable[str]) -> None:
        self.problems = list(problems)
        super().__init__("\n".join(self.problems))


# --- Values ---


def _as_range(value: object) -> object:
    """A single number is a range that allows only that number."""
    return value if isinstance(value, list | tuple) else (value, value)


def _rising(value: tuple[float, float]) -> tuple[float, float]:
    if value[0] > value[1]:
        raise ValueError("the range must rise")
    return value


def _lengths(value: tuple[int, int]) -> tuple[int, int]:
    if any(yards % POOL_YARDS for yards in value):
        raise ValueError(f"distances must be whole lengths of {POOL_YARDS} yd")
    return value


Id = Annotated[str, Field(pattern=r"^[a-z0-9]+(-[a-z0-9]+)*$")]
Text = Annotated[str, Field(min_length=1)]
Positive = Annotated[float, Field(gt=0)]
MinutesRange = Annotated[tuple[Positive, Positive], BeforeValidator(_as_range), AfterValidator(_rising)]
Pct = Annotated[float, Field(gt=0, le=MAX_PCT)]
PctRange = Annotated[tuple[Pct, Pct], BeforeValidator(_as_range), AfterValidator(_rising)]
Yards = Annotated[int, Field(gt=0)]
YardsRange = Annotated[
    tuple[Yards, Yards], BeforeValidator(_as_range), AfterValidator(_rising), AfterValidator(_lengths)
]
Role = Literal["warmup", "work", "recover", "cooldown", "steady"]
Phase = Literal["base", "build", "peak", "taper", "recovery"]
Seconds = Annotated[int, Field(gt=0)]


# --- Workouts ---


class BikeSteady(Strict):
    type: Literal["steady"]
    role: Role
    minutes: MinutesRange
    pct: PctRange
    grows: bool = False


class BikeRamp(Strict):
    type: Literal["ramp"]
    role: Role
    minutes: MinutesRange
    from_pct: Pct
    to_pct: Pct
    grows: Literal[False] = False


class RunSteady(Strict):
    type: Literal["steady"]
    role: Role
    minutes: MinutesRange
    zone: Zone
    rpe: Rpe
    grows: bool = False


class RunDrills(Strict):
    type: Literal["drills"]
    minutes: MinutesRange
    drills: Literal["current_stage"]


class Stride(Strict):
    type: Literal["stride"]
    role: Role
    seconds: Seconds


class Rest(Strict):
    type: Literal["rest"]
    seconds: Seconds


class SwimStep(Strict):
    """By distance in a pool, by time in open water."""

    type: Literal["swim"]
    role: Role
    yards: YardsRange | Literal["from_sustained_effort_steps"] | None = None
    minutes: MinutesRange | None = None
    rpe: Rpe | Literal["from_sustained_effort_steps"]
    grows: bool = False

    @model_validator(mode="after")
    def _one_length(self) -> "SwimStep":
        if (self.yards is None) == (self.minutes is None):
            raise ValueError("a swim step needs either yards or minutes")
        if (self.yards == "from_sustained_effort_steps") != (self.rpe == "from_sustained_effort_steps"):
            raise ValueError("yards and rpe must both come from the sustained effort steps")
        return self


class SwimDrills(Strict):
    type: Literal["drill"]
    count: Annotated[int, Field(ge=1, le=5)]


class Float(Strict):
    type: Literal["float"]
    role: Role
    minutes: MinutesRange


class Repeat[Step](Strict):
    type: Literal["repeat"]
    count: Annotated[int, Field(ge=2, le=20)]
    steps: Annotated[tuple[Step, ...], Field(min_length=1)]


BikeStep = Annotated[BikeSteady | BikeRamp, Field(discriminator="type")]
RunStep = Annotated[RunSteady | Stride | Rest, Field(discriminator="type")]
PoolStep = Annotated[SwimStep | Rest, Field(discriminator="type")]


class Item(Strict):
    id: Id
    name: Text
    phases: Annotated[tuple[Phase, ...], Field(min_length=1)]
    purpose: Text
    how: Text


class Workout[Step](Item):
    steps: Annotated[tuple[Step, ...], Field(min_length=1)] | Literal["from_rule"]
    test: str | None = None
    """The rule with the steps of a test."""

    @model_validator(mode="after")
    def _test_has_a_rule(self) -> "Workout[Step]":
        if (self.steps == "from_rule") != (self.test is not None):
            raise ValueError("a test needs both `steps: from_rule` and the rule")
        return self


class BikeWorkout(Workout[Annotated[BikeSteady | BikeRamp | Repeat[BikeStep], Field(discriminator="type")]]):
    zone: Zone | Literal["test"]
    places: tuple[Literal["indoor", "outdoor"], ...] = ("indoor",)


class RunWorkout(Workout[Annotated[RunSteady | RunDrills | Repeat[RunStep], Field(discriminator="type")]]):
    zone: Zone | Literal["test"]


class SwimWorkout(
    Workout[Annotated[SwimStep | SwimDrills | Rest | Float | Repeat[PoolStep], Field(discriminator="type")]]
):
    rpe: Rpe | Literal["from_steps", "test"]
    places: tuple[Literal["pool", "open_water"], ...] = ("pool",)


class BrickBike(Strict):
    sport: Literal["bike"]
    workout: Id


class BrickRun(Strict):
    sport: Literal["run"]
    minutes: MinutesRange
    zone: Zone
    rpe: Rpe


class Brick(Item):
    parts: Annotated[tuple[Annotated[BrickBike | BrickRun, Field(discriminator="sport")], ...], Field(min_length=2)]

    @model_validator(mode="after")
    def _ride_then_run(self) -> "Brick":
        if [part.sport for part in self.parts].count("bike") != 1 or self.parts[0].sport != "bike":
            raise ValueError("a brick is one ride and then a run")
        return self


class File(Strict):
    schema_: Annotated[Literal[1], Field(alias="schema")]
    version: Annotated[int, Field(ge=1)]
    status: Literal["approved"]
    """A draft makes the whole set invalid, because it may not be used."""


class BikeFile(File):
    sport: Literal["bike"]
    workouts: tuple[BikeWorkout, ...]


class InjuryLimits(Strict):
    hard_runs_need_rating_at_most: Annotated[int, Field(ge=0, le=10)]


class RunFile(File):
    sport: Literal["run"]
    injury_limits: InjuryLimits
    workouts: tuple[RunWorkout, ...]


class DrillSets(Strict):
    from_: Annotated[Literal["current_stage"], Field(alias="from")]
    rest_seconds: Seconds
    minutes_per_25_yards_of_drill: Positive


class SwimFile(File):
    sport: Literal["swim"]
    drills: DrillSets
    sustained_effort_steps: Annotated[tuple[tuple[Yards, Rpe], ...], Field(min_length=1)]
    workouts: tuple[SwimWorkout, ...]

    @model_validator(mode="after")
    def _one_increase_at_a_time(self) -> "SwimFile":
        steps = self.sustained_effort_steps
        for (yards, rpe), (next_yards, next_rpe) in zip(steps, steps[1:], strict=False):
            if next_yards > yards and next_rpe > rpe:
                raise ValueError(f"{next_yards} yd at RPE {next_rpe:g} raises distance and effort at once (ADJ-3)")
        return self


class BrickFile(File):
    sport: Literal["brick"]
    workouts: tuple[Brick, ...]


# --- Drills ---


class Mistake(Strict):
    wrong: Text
    fix: Text


class Drill(Strict):
    id: Id
    name: Text
    equipment: tuple[Literal["pull buoy", "kickboard"], ...] = ()
    amount: Text
    why: Text
    how: Annotated[tuple[Text, ...], Field(min_length=1)]
    feel: Annotated[tuple[Text, ...], Field(min_length=1)]
    mistakes: Annotated[tuple[Mistake, ...], Field(min_length=1)]
    ready_when: Text | None = None
    sources: Annotated[tuple[Text, ...], Field(min_length=1)]


class Stage(Strict):
    stage: Annotated[int, Field(ge=1)]
    name: Text
    from_week: Annotated[int, Field(ge=0, le=LAST_WEEK)]
    drills: Annotated[tuple[Id, ...], Field(min_length=1)]


class ExtraDrills(Strict):
    drills: Annotated[tuple[Id, ...], Field(min_length=1)]
    from_week: Annotated[int, Field(ge=0, le=LAST_WEEK)]
    reason: Text


class DrillFile(File):
    sport: Literal["swim", "run"]
    rules: tuple[Text, ...]
    stages: Annotated[tuple[Stage, ...], Field(min_length=1)]
    extra: tuple[ExtraDrills, ...] = ()
    drills: tuple[Drill, ...]
    sources: dict[str, Annotated[str, Field(pattern=r"^https://")]]

    @model_validator(mode="after")
    def _complete(self) -> "DrillFile":
        known = {drill.id for drill in self.drills}
        used = {drill for stage in self.stages for drill in stage.drills}
        used |= {drill for extra in self.extra for drill in extra.drills}
        if known != used:
            raise ValueError(f"not both described and used in a stage: {', '.join(sorted(known ^ used))}")
        if [stage.stage for stage in self.stages] != list(range(1, len(self.stages) + 1)):
            raise ValueError("the stages must be numbered from 1")
        weeks = [stage.from_week for stage in self.stages]
        if weeks != sorted(set(weeks)):
            raise ValueError("each stage must start later than the one before")
        unknown = {source for drill in self.drills for source in drill.sources} - set(self.sources) - {"own"}
        if unknown:
            raise ValueError(f"unknown sources: {', '.join(sorted(unknown))}")
        return self


# --- The whole set ---


class RulesFile(Strict):
    schema_: Annotated[Literal[1], Field(alias="schema")]
    version: Annotated[str, Field(pattern=r"^\d+\.\d+\.\d+$")]
    rules: Rules

    @model_validator(mode="before")
    @classmethod
    def _by_id(cls, data: Any) -> Any:
        """The file has a list, which is easier to read. Here each rule is found by its ID."""
        if not isinstance(data, dict) or not isinstance(data.get("rules"), list):
            return data
        rules: dict[object, object] = {}
        for rule in data["rules"]:
            if not isinstance(rule, dict) or not isinstance(rule.get("id"), str):
                raise ValueError("every rule needs an id")
            if rule["id"] in rules:
                raise ValueError(f"{rule['id']} is there twice")
            rules[rule["id"]] = {key: value for key, value in rule.items() if key != "id"}
        return {**data, "rules": rules}


class Workouts(Strict):
    bike: BikeFile
    run: RunFile
    swim: SwimFile
    brick: BrickFile


class Drills(Strict):
    swim: DrillFile
    run: DrillFile


class Library(Strict):
    rules: RulesFile
    workouts: Workouts
    drills: Drills

    @model_validator(mode="after")
    def _fits_together(self) -> "Library":
        problems = list(self._problems())
        if problems:
            raise ValueError("; ".join(problems))
        return self

    def items(self) -> Iterator[BikeWorkout | RunWorkout | SwimWorkout | Brick]:
        workouts = self.workouts
        yield from workouts.bike.workouts
        yield from workouts.run.workouts
        yield from workouts.swim.workouts
        yield from workouts.brick.workouts

    def _problems(self) -> Iterator[str]:
        for sport in SPORTS:
            if getattr(self.workouts, sport).sport != sport:
                yield f"workouts/{sport}.yaml is for another sport"
        for sport in DRILL_SPORTS:
            if getattr(self.drills, sport).sport != sport:
                yield f"drills/{sport}.yaml is for another sport"

        ids = [item.id for item in self.items()]
        ids += [drill.id for sport in (self.drills.swim, self.drills.run) for drill in sport.drills]
        for double in sorted({one for one in ids if ids.count(one) > 1}):
            yield f"{double} is there twice"

        rules = self.rules.rules
        tests = {field.alias for name, field in Rules.model_fields.items() if name.startswith("test_")}
        for item in self.items():
            if isinstance(item, Workout) and item.test is not None and item.test not in tests:
                yield f"{item.id}: {item.test} is not a test rule"

        rides = {ride.id for ride in self.workouts.bike.workouts}
        for brick in self.workouts.brick.workouts:
            for part in brick.parts:
                if isinstance(part, BrickBike) and part.workout not in rides:
                    yield f"{brick.id}: there is no ride {part.workout}"

        zones = rules.zones_bike.values
        ends = [0.0, *(end for end in zones.model_dump().values() if end is not None), float("inf")]
        limits = dict(zip(type(zones).model_fields, zip(ends, ends[1:], strict=False), strict=True))
        for ride in self.workouts.bike.workouts:
            for step in _steps(ride.steps):
                if isinstance(step, BikeSteady) and step.role == "work" and ride.zone != "test":
                    above, highest = limits[ride.zone]
                    if step.pct[0] <= above or step.pct[1] > highest:
                        yield f"{ride.id}: {step.pct[0]:g}-{step.pct[1]:g}% is outside {ride.zone}"

        planned = rules.swim_effort.values.sustained_effort
        steps = self.workouts.swim.sustained_effort_steps
        if steps[0] != (planned.start.yards, planned.start.rpe) or steps[-1] != (planned.end.yards, planned.end.rpe):
            yield "the sustained effort steps don't start and end as in P2-SWIM-EFFORT"

        yield from self._unplannable()

    def _unplannable(self) -> Iterator[str]:
        """Every workout named by a planner rule must exist, and suit the phase of its week."""
        rules = self.rules.rules
        workouts, bricks = rules.workouts.values, rules.bricks.values
        race_week = [getattr(rules.race_week.values, day) for day in type(rules.race_week.values).model_fields]
        planned = [
            *(("bike", week, name) for week, name in workouts.bike_hard.items()),
            *(("run", week, name) for week, name in workouts.run_hard.items()),
            *(("bike", week, name) for week, name in workouts.long_ride.items()),
            *(("swim", week, name) for slot in (workouts.swim_1, workouts.swim_2) for week, name in slot.items()),
            *(("brick", week, name) for week, name in bricks.items()),
            *((session.workout.partition("-")[0], LAST_WEEK, session.workout) for session in race_week),
        ]
        known = {item.id: item for item in self.items()}
        for sport, week, name in planned:
            item = known.get(name)
            if item is None or not name.startswith(sport):
                yield f"week {week}: there is no {sport} workout {name}"
            elif not set(item.phases) & _phases(rules.calendar.values.phases, week):
                yield f"week {week}: {name} is not meant for this phase"

    def versions(self) -> dict[str, str]:
        files = {"rules.yaml": self.rules.version}
        files |= {f"workouts/{sport}.yaml": str(getattr(self.workouts, sport).version) for sport in SPORTS}
        files |= {f"drills/{sport}.yaml": str(getattr(self.drills, sport).version) for sport in DRILL_SPORTS}
        return files


def _phases(phases: Phases, week: int) -> set[str]:
    """The phases of this week, by the names that workouts use."""
    name = next(name for name in type(phases).model_fields if week <= getattr(phases, name)[1])
    names = {"c_race": {"build", "taper"}, "b_race": {"build", "taper"}, "recovery_after_c": {"recovery"}}
    return names.get(name, {name.partition("_")[0]})


def _steps(steps: tuple[Any, ...] | str) -> Iterator[Any]:
    if isinstance(steps, str):
        return
    for step in steps:
        yield from step.steps if isinstance(step, Repeat) else (step,)


# --- Reading ---


class _Loader(yaml.SafeLoader):  # type: ignore[misc]
    """Plain YAML would silently keep only the last of two equal keys."""

    def construct_mapping(self, node: yaml.MappingNode, deep: bool = False) -> dict[Any, Any]:
        keys = [self.construct_object(key, deep=True) for key, _ in node.value]
        for key in keys:
            if keys.count(key) > 1:
                raise yaml.constructor.ConstructorError(None, None, f"{key} is there twice", node.start_mark)
        result: dict[Any, Any] = super().construct_mapping(node, deep)
        return result


def read_library(folder: Path) -> Library:
    """Raises Invalid with every problem found."""
    problems: list[str] = []

    def read(name: str) -> Any:
        try:
            return yaml.load((folder / name).read_text(encoding="utf-8"), _Loader)
        except (OSError, UnicodeDecodeError) as error:
            problems.append(f"{name}: can't be read ({type(error).__name__})")
        except yaml.YAMLError as error:
            problems.append(f"{name}: {' '.join(str(error).split())}")
        return None

    data = {
        "rules": read("rules.yaml"),
        "workouts": {sport: read(f"workouts/{sport}.yaml") for sport in SPORTS},
        "drills": {sport: read(f"drills/{sport}.yaml") for sport in DRILL_SPORTS},
    }
    if problems:
        raise Invalid(problems)
    try:
        return Library.model_validate(data)
    except ValidationError as error:
        raise Invalid(
            f"{'.'.join(str(part) for part in problem['loc']) or 'library'}: {problem['msg']}"
            for problem in error.errors(include_url=False, include_context=False, include_input=False)
        ) from None


# --- Storing ---


@dataclass(frozen=True)
class ActiveLibrary:
    id: str
    """The stored set. Every planned workout will name it, so it can be traced (LIB-4)."""
    content: Library


@dataclass(frozen=True)
class LibraryState:
    active: ActiveLibrary | None
    status: Literal["ok", "rejected", "none"]
    """`rejected`: the files are invalid and the last good set is used. `none`: there is no good set yet."""


def bring_library_up_to_date(config: Config, engine: Engine) -> LibraryState:
    """Never stops the server: logging and sync must work even if the library doesn't."""
    stored = _newest(engine)
    try:
        library = read_library(config.library_dir)
        if stored is not None:
            _check_versions(stored.content, library)
    except Invalid as invalid:
        for problem in invalid.problems:
            log.error("Library: %s", problem)
        if stored is None:
            log.error("There is no valid library yet, so nothing can be planned.")
        else:
            log.error("The library was rejected. The last good one stays in use.")
        notify(config, "The library files are invalid and were not loaded. See the server log.")
        return LibraryState(stored, "none" if stored is None else "rejected")
    if stored is not None and stored.content == library:
        return LibraryState(stored, "ok")
    active = _store(engine, library)
    log.info("Loaded a new library: rules %s", library.rules.version)
    return LibraryState(active, "ok")


def _check_versions(old: Library, new: Library) -> None:
    """A changed file needs a new version, or the version saved with a decision would say nothing (LIB-4)."""
    before, after = old.versions(), new.versions()
    old_files, new_files = _files(old), _files(new)
    same = [name for name in after if before[name] == after[name] and old_files[name] != new_files[name]]
    if same:
        raise Invalid(f"{name}: changed, but still has version {after[name]}" for name in same)


def _files(library: Library) -> dict[str, Strict]:
    files: dict[str, Strict] = {"rules.yaml": library.rules}
    files |= {f"workouts/{sport}.yaml": getattr(library.workouts, sport) for sport in SPORTS}
    files |= {f"drills/{sport}.yaml": getattr(library.drills, sport) for sport in DRILL_SPORTS}
    return files


def _newest(engine: Engine) -> ActiveLibrary | None:
    with Session(engine) as session:
        row = session.scalar(select(LibraryVersion).order_by(LibraryVersion.seq.desc()).limit(1))
        if row is None:
            return None
        try:
            return ActiveLibrary(row.id, Library.model_validate_json(row.content_json))
        except ValidationError:
            # Stored by a server version with another format. The files in the folder replace it.
            log.warning("The stored library has an older format and can't be used.")
            return None


def read_stored(session: Session, version_id: str) -> Library | None:
    """Null if it was stored by a server version with another format."""
    row = session.scalars(select(LibraryVersion).where(LibraryVersion.id == version_id)).one()
    try:
        return Library.model_validate_json(row.content_json)
    except ValidationError:
        return None


def _store(engine: Engine, library: Library) -> ActiveLibrary:
    content = json.dumps(library.model_dump(mode="json", by_alias=True), sort_keys=True)
    row = LibraryVersion(
        id=uuid7(),
        rules_version=library.rules.version,
        sha256=hashlib.sha256(content.encode()).hexdigest(),
        content_json=content,
        loaded_at=datetime.now(UTC).isoformat(),
    )
    with Session(engine) as session, session.begin():
        session.add(row)
        active = ActiveLibrary(row.id, library)
    return active
