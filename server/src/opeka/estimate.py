"""How long the A race would take with today's fitness (TIME-1, TIME-2, GOAL-4, RACE-3).

The estimate is only shown: it changes no workout and no plan. The formulas are explained in docs/rules.md, P17 to
P19, P27 and P28.
"""

import json
from collections.abc import Iterable, Mapping
from dataclasses import dataclass, replace
from datetime import date, timedelta
from typing import Literal

from fastapi import APIRouter
from pydantic import BaseModel
from sqlalchemy import select
from sqlalchemy.orm import Session

from opeka import plans
from opeka.auth import DeviceDep, ServerDep
from opeka.rules import RaceTime, Rules
from opeka.tables import BodyWeight, PlannedWorkout, Race, UserStat

router = APIRouter(prefix="/api/v1")

Sport = Literal["swim", "bike", "run"]
SPORTS: tuple[Sport, ...] = ("swim", "bike", "run")
KG_PER_LB = 0.45359237
M_PER_MILE = 1609.344
M_PER_YARD = 0.9144
GRAVITY = 9.81
WEEKS = 4
"""How many of the coming weeks of the plan the ranking looks at (TIME-5)."""


@dataclass(frozen=True)
class Fitness:
    """The user's values on one day. None is unknown."""

    ftp: float | None = None
    run_pace_s: float | None = None
    """Threshold pace in seconds per mile."""
    swim_pace_s: float | None = None
    """Threshold pace in seconds per 100 yd."""
    weight_kg: float | None = None


@dataclass(frozen=True)
class Course:
    swim_m: float | None
    bike_m: float | None
    run_m: float | None
    climb_m: float | None


class Part(BaseModel):
    expected_s: int
    poor_s: int
    """The slower estimate, with heat, poor fueling and less training (GOAL-4)."""
    races: int
    """How many past races correct the estimate."""


class Total(BaseModel):
    expected_s: int
    poor_s: int


class Rank(BaseModel):
    """What more training of one sport would save in the race (TIME-2)."""

    sport: Sport
    saved_s: float
    """Seconds saved by a 1% better threshold."""
    weekly_s: int
    """Planned training time, on average over the next 4 weeks."""


class Check(BaseModel):
    """A result so far from the estimate that it may be a typing mistake."""

    race: str
    local_date: str
    sport: Sport


class Estimate(BaseModel):
    race: str | None = None
    local_date: str | None = None
    missing: list[str] = []
    parts: dict[Sport, Part] = {}
    transitions_s: int | None = None
    total: Total | None = None
    """Null unless every part is known."""
    ranking: list[Rank] = []
    """The sport that saves the most comes first."""
    check: list[Check] = []


def swim_s(rules: Rules, course: Course, fitness: Fitness) -> float | None:
    if course.swim_m is None or fitness.swim_pace_s is None:
        return None
    rule = rules.race_time.values
    known = rule.swim_threshold_distance_yards
    return float(fitness.swim_pace_s * known / 100 * (course.swim_m / M_PER_YARD / known) ** rule.endurance_exponent)


def run_s(rules: Rules, course: Course, fitness: Fitness) -> float | None:
    if course.run_m is None or fitness.run_pace_s is None:
        return None
    rule = rules.race_time.values
    known_s = rule.run_threshold_minutes * 60
    miles = course.run_m / M_PER_MILE
    alone = known_s * (miles / (known_s / fitness.run_pace_s)) ** rule.endurance_exponent
    return float(alone) * (1 + rule.run_after_bike_percent_slower / 100)


def bike_s(rules: Rules, course: Course, fitness: Fitness, percent_of_ftp: float | None = None) -> float | None:
    """The bike time at the effort of P17, unless another one is given."""
    if course.bike_m is None or course.climb_m is None or fitness.ftp is None or fitness.weight_kg is None:
        return None
    rule = rules.race_time.values
    watts = fitness.ftp * (percent_of_ftp or rule.bike_percent_of_ftp) / 100
    return course.bike_m / _speed(rule, fitness.weight_kg, watts, course.climb_m / course.bike_m)


def flat_speed(rule: RaceTime, weight_kg: float, watts: float) -> float:
    """In meters per second, outdoors on a flat road with this power. Also turns indoor rides into miles (GEAR-4)."""
    return _speed(rule, weight_kg, watts, 0)


def _speed(rule: RaceTime, weight_kg: float, watts: float, slope: float) -> float:
    power = watts * (1 - rule.drivetrain_loss_percent / 100)
    rolling = (weight_kg + rule.bike_and_gear_kg) * GRAVITY * (rule.rolling_resistance + slope)
    slow, fast = 0.0, 50.0
    # The power needed only rises with speed, so halving the range finds the one that fits.
    for _ in range(60):
        speed = (slow + fast) / 2
        needed = 0.5 * rule.air_density_kg_m3 * rule.cda_m2 * speed**3 + rolling * speed
        slow, fast = (speed, fast) if needed < power else (slow, speed)
    return fast


TIMES = {"swim": swim_s, "bike": bike_s, "run": run_s}


def poorer(rules: Rules, fitness: Fitness) -> Fitness:
    """Poor conditions (P18), except for the slower run."""
    rule = rules.poor_conditions.values
    left = 1 - rule.fitness_percent_lower / 100
    return replace(
        fitness,
        ftp=None if fitness.ftp is None else fitness.ftp * left * (1 - rule.bike_power_percent_lower / 100),
        run_pace_s=None if fitness.run_pace_s is None else fitness.run_pace_s / left,
        swim_pace_s=None if fitness.swim_pace_s is None else fitness.swim_pace_s / left,
    )


def better(fitness: Fitness) -> Fitness:
    """The time with a 1% better threshold (P19)."""
    return replace(
        fitness,
        ftp=None if fitness.ftp is None else fitness.ftp * 1.01,
        run_pace_s=None if fitness.run_pace_s is None else fitness.run_pace_s * 0.99,
        swim_pace_s=None if fitness.swim_pace_s is None else fitness.swim_pace_s * 0.99,
    )


@dataclass(frozen=True)
class Corrections:
    factor: dict[Sport, float]
    races: dict[Sport, int]
    check: list[Check]


def correct(rules: Rules, results: Iterable[tuple[Race, Fitness]]) -> Corrections:
    """How past races went, compared with the estimate for the fitness on that day (RACE-3). Newest first."""
    rule = rules.race_correction.values
    most = rule.largest_percent / 100
    ratios: dict[str, list[float]] = {name: [] for name in (*SPORTS, "short_bike")}
    checks: dict[str, list[Check]] = {name: [] for name in ratios}
    for race, fitness in results:
        for sport in SPORTS:
            name: str = sport
            percent: float | None = None
            if sport == "bike" and not _same_distance(rules, race):
                name, percent = "short_bike", _shorter_effort(rules, race)
                if percent is None:
                    continue
            real, course = getattr(race, f"{sport}_s"), course_of(race)
            if percent is None:
                expected = TIMES[sport](rules, course, fitness)
            else:
                expected = bike_s(rules, course, fitness, percent)
            if real is None or expected is None or len(ratios[name]) == rule.newest_races:
                continue
            ratio = real / expected
            if abs(ratio - 1) > most:
                checks[name].append(Check(race=race.name, local_date=race.local_date, sport=sport))
            ratios[name].append(min(max(ratio, 1 - most), 1 + most))
    factor = {name: sum(found) / len(found) if found else 1.0 for name, found in ratios.items()}
    if not ratios["bike"]:
        # A short ride doesn't show how well the power can be held for hours, so it corrects less.
        factor["bike"] = 1 + (factor["short_bike"] - 1) * rule.shorter_bike.share_percent / 100
        ratios["bike"], checks["bike"] = ratios["short_bike"], checks["short_bike"]
    return Corrections(
        {sport: factor[sport] for sport in SPORTS},
        {sport: len(ratios[sport]) for sport in SPORTS},
        [check for sport in SPORTS for check in checks[sport]],
    )


def _same_distance(rules: Rules, race: Race) -> bool:
    """P17 gives the effort for one distance only."""
    planned = rules.race_time.values.distances.bike_miles * M_PER_MILE
    return abs((race.bike_m or 0) / planned - 1) <= rules.race_correction.values.bike_distance_percent_apart / 100


def _shorter_effort(rules: Rules, race: Race) -> float | None:
    """The effort in % of FTP. None if no approved effort fits this distance."""
    miles = (race.bike_m or 0) / M_PER_MILE
    efforts = rules.race_correction.values.shorter_bike.efforts
    return next((one.percent_of_ftp for one in efforts if one.miles[0] < miles <= one.miles[1]), None)


def course_of(race: Race) -> Course:
    return Course(race.swim_m, race.bike_m, race.run_m, race.climb_m)


def _fitness(rules: Rules, stats: list[UserStat], weights: list[BodyWeight], day: str) -> Fitness:
    """The values known on that day. Without a weight on the day itself, the newest one before it counts."""
    known = {row.name: row.value for row in stats if row.local_date <= day}
    easy = known.get("easy_run_pace_s_per_mi")
    from_easy = None if easy is None else easy / (rules.pace_before_test.values.easy_run_percent_of_threshold / 100)
    before = [row for row in weights if row.local_date <= day]
    weight = before[-1].weight * (KG_PER_LB if before[-1].weight_unit == "lb" else 1) if before else None
    return Fitness(
        ftp=known.get("ftp"),
        # Tested paces are better than those derived from the entered ones (P28).
        run_pace_s=known.get("threshold_run_pace_s_per_mi") or from_easy,
        swim_pace_s=known.get("threshold_swim_pace_s_per_100yd") or known.get("pool_pace_s_per_100yd"),
        weight_kg=weight,
    )


def _months_before(day: date, months: int) -> str:
    """Comparing text is enough, also for a day that the month doesn't have."""
    year, month = divmod(day.year * 12 + day.month - 1 - months, 12)
    return f"{year:04}-{month + 1:02}-{day.day:02}"


def _missing(race: Race, fitness: Fitness) -> list[str]:
    needed = {
        "the swim distance": race.swim_m,
        "the bike distance": race.bike_m,
        "the bike climb (0 if it is flat)": race.climb_m,
        "the run distance": race.run_m,
        "your FTP": fitness.ftp,
        "your weight": fitness.weight_kg,
        "your easy run pace": fitness.run_pace_s,
        "your pool pace": fitness.swim_pace_s,
    }
    return [name for name, value in needed.items() if value is None]


def _transitions(races: list[Race], stats: list[UserStat]) -> int | None:
    """Both transitions together: the average of the races that count, or the entered target."""
    found = [race.t1_s + race.t2_s for race in races if race.t1_s is not None and race.t2_s is not None]
    if found:
        return round(sum(found) / len(found))
    entered = [row.value for row in stats if row.name == "target_transitions_s" and row.value is not None]
    return round(entered[-1]) if entered else None


def weekly_seconds(session: Session, today: date) -> dict[str, int]:
    """The planned time of the next 4 weeks, on average. The parts of a brick count for their own sport."""
    minutes = dict.fromkeys(SPORTS, 0.0)
    current = plans.newest(session, "approved")
    if current is not None:
        query = select(PlannedWorkout).where(
            PlannedWorkout.plan_version_id == current.id,
            PlannedWorkout.local_date >= today.isoformat(),
            PlannedWorkout.local_date < (today + timedelta(weeks=WEEKS)).isoformat(),
        )
        for one in session.scalars(query):
            if one.sport == "brick":
                run = sum(step["minutes"] for step in json.loads(one.steps_json) if step["sport"] == "run")
                minutes["run"] += run
                minutes["bike"] += one.minutes - run
            elif one.sport in SPORTS:
                minutes[one.sport] += one.minutes
    return {sport: round(total * 60 / WEEKS) for sport, total in minutes.items()}


def _slower(fitness: Fitness, percent: Mapping[str, float]) -> Fitness:
    """Lower fitness after a break (P42)."""
    left = {sport: 1 - percent.get(sport, 0) / 100 for sport in SPORTS}
    return replace(
        fitness,
        ftp=None if fitness.ftp is None else fitness.ftp * left["bike"],
        run_pace_s=None if fitness.run_pace_s is None else fitness.run_pace_s / left["run"],
        swim_pace_s=None if fitness.swim_pace_s is None else fitness.swim_pace_s / left["swim"],
    )


def estimate(session: Session, rules: Rules, today: date, slower: Mapping[str, float] | None = None) -> Estimate:
    """[slower]: by sport, how many percent of fitness a break cost."""
    now = today.isoformat()
    races = list(
        session.scalars(select(Race).where(Race.deleted.is_(False)).order_by(Race.local_date.desc(), Race.id.desc()))
    )
    coming = [race for race in races if race.priority == "a" and race.local_date >= now]
    if not coming:
        return Estimate(missing=["your A race"])
    stats = sorted(
        session.scalars(select(UserStat).where(UserStat.deleted.is_(False), UserStat.local_date <= now)),
        key=lambda row: (row.local_date, row.id),
    )
    weights = sorted(
        session.scalars(select(BodyWeight).where(BodyWeight.deleted.is_(False))),
        key=lambda row: (row.local_date, row.id),
    )
    race = coming[-1]
    fitness = _slower(_fitness(rules, stats, weights, now), slower or {})
    oldest = _months_before(today, rules.race_correction.values.months)
    over = [one for one in races if oldest <= one.local_date <= now and one is not race]
    corrections = correct(rules, [(one, _fitness(rules, stats, weights, one.local_date)) for one in over])

    parts: dict[Sport, Part] = {}
    ranking = []
    weekly = weekly_seconds(session, today)
    for sport in SPORTS:
        time, factor = TIMES[sport], corrections.factor[sport]
        expected = time(rules, course_of(race), fitness)
        poor = time(rules, course_of(race), poorer(rules, fitness))
        faster = time(rules, course_of(race), better(fitness))
        if expected is None or poor is None or faster is None:
            continue
        if sport == "run":
            poor *= 1 + rules.poor_conditions.values.run_percent_slower / 100
        parts[sport] = Part(
            expected_s=round(expected * factor), poor_s=round(poor * factor), races=corrections.races[sport]
        )
        if weekly[sport]:
            saved = (expected - faster) * factor
            ranking.append(Rank(sport=sport, saved_s=round(saved, 1), weekly_s=weekly[sport]))
    ranking.sort(key=lambda one: one.saved_s / one.weekly_s, reverse=True)

    transitions = _transitions([one for one in over if one.t1_s is not None][: _most(rules)], stats)
    missing = _missing(race, fitness)
    if transitions is None:
        missing.append("the target for your transitions")
    total = None
    if len(parts) == len(SPORTS) and transitions is not None:
        total = Total(
            expected_s=sum(part.expected_s for part in parts.values()) + transitions,
            poor_s=sum(part.poor_s for part in parts.values()) + transitions,
        )
    return Estimate(
        race=race.name,
        local_date=race.local_date,
        missing=missing,
        parts=parts,
        transitions_s=transitions,
        total=total,
        ranking=ranking,
        check=corrections.check,
    )


def _most(rules: Rules) -> int:
    return rules.race_correction.values.newest_races


@router.get("/estimate")
def read_estimate(server: ServerDep, device_id: DeviceDep) -> Estimate:
    active = server.library.active
    if active is None:
        return Estimate(missing=["a valid library on the server"])
    with Session(server.engine) as session:
        return estimate(session, active.content.rules.rules, plans.home_today())
