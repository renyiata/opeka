"""The monthly review: where the season is going (REV-6, REV-10 to REV-14, P47). It needs no answer and changes nothing.

It is made after each planned recovery week, once the weekly review of that week exists, and after the A race. The
app adds the load of each sport itself, from the same logs and plan as its charts.
"""

import json
import logging
from collections import Counter
from collections.abc import Callable
from contextlib import suppress
from datetime import date, timedelta
from typing import Any, Literal

from pydantic import BaseModel
from sqlalchemy import Engine, select
from sqlalchemy.orm import Session

from opeka import estimate, fitness, plans
from opeka.clock import now
from opeka.health import Injury, healed
from opeka.levels import time_note
from opeka.library import read_stored
from opeka.logged import WEEK, Judge, Rated, average, logged, seconds
from opeka.planned import by_id, rows
from opeka.planner import ENDURANCE, Inputs, SeasonWeeks
from opeka.progress import CALLED, REASONS, Note, Progress, name_of, score_before
from opeka.rules import MonthlyReview as Rule
from opeka.season import time_text
from opeka.shape import goal_of
from opeka.tables import (
    InjuryCheck,
    InjuryIllness,
    MonthlyReview,
    PlannedWorkout,
    PlanVersion,
    SleepScore,
    TrainingReadiness,
    WeeklyAdjustment,
    WeeklyReview,
)
from opeka.units import clock, units

log = logging.getLogger("opeka")
LONG_S = 90 * 60
"""Rides this long are checked for fueling (FUEL-1)."""
BLOCK = 4
"""Weeks from one recovery week to the next (CAL-6). Workouts are compared in blocks of this length."""
TREND = 52
"""How many weeks the trend covers (REV-10)."""
SHORT, LONG = "review_weeks_short", "review_weeks_long"
"""The user stats behind these settings."""
TOO_LITTLE = "too little history"
IN_EFFECT = ("approved", "automatic", "applied")
RUN_THRESHOLD, SWIM_THRESHOLD = "threshold_run_pace_s_per_mi", "threshold_swim_pace_s_per_100yd"
SPORTS = (*ENDURANCE, "strength")

Kind = Literal["watts", "ratio", "pace", "score", "percent", "time"]


class Fact(BaseModel):
    name: str
    value: str


class Section(BaseModel):
    title: str
    facts: list[Fact] = []
    notes: list[Note] = []


class Metric(BaseModel):
    """One value now, and what it was earlier."""

    name: str
    value: str | None = None
    """Null if only the change is known, because workouts are compared with similar ones."""
    kind: Kind
    compared: list[Fact] = []
    """For example "4 weeks ago" and "200 W, now 2.5% better", or that there is too little history."""
    points: list[tuple[str, float]] = []
    """The trend: the last day of each normal week, oldest first. A percentage is relative to the start of the season.
    """


class SportTime(BaseModel):
    sport: str
    planned: int
    """Number of sessions. A brick is one of each sport."""
    done: int
    planned_s: int
    done_s: int


class Window(BaseModel):
    """Planned and completed training of one period (REV-11). Every week counts here, also the easy ones."""

    weeks: int
    first: str
    end: str
    """The first day after the period."""
    sports: list[SportTime]
    text: str | None = None
    """The sport that falls short of its plan the most. Null if none does."""


class Outlook(BaseModel):
    """The race estimate beside the goal (REV-12)."""

    text: list[str]
    metrics: list[Metric]
    goal_s: int | None = None


class Month(BaseModel):
    done_percent: int | None = None
    """Completed time in % of the planned time. Null if nothing was planned."""
    sections: list[Section] = []
    """Without empty sections. Before server 0.26, this was the whole review."""
    until: str | None = None
    """The Monday it was made for. Null in a review from before server 0.26, which was about a calendar month."""
    findings: list[Fact] = []
    metrics: list[Metric] = []
    training: list[Window] = []
    race: Outlook | None = None
    patterns: list[Section] = []
    time_note: str | None = None
    """How the training time limits the plan (CAL-30)."""


def update(engine: Engine, today: date) -> None:
    """Updates the monthly review. Logging and sync work even if this fails."""
    try:
        with Session(engine) as session, session.begin():
            _update(session, today)
    except plans.Missing:
        return
    except Exception as error:
        log.error("The monthly review could not be updated: %s", type(error).__name__)


def _update(session: Session, today: date) -> None:
    current = plans.newest(session, "approved")
    if current is None:
        return
    before = _season_before(session, current)
    if before is not None:
        # Without its race, there is no such season any more.
        with suppress(plans.Missing):
            _update_season(session, before, today, is_over=True)
    _update_season(session, current, today)


def _season_before(session: Session, current: PlanVersion) -> PlanVersion | None:
    """The last plan for the A race before this season. The next season starts on the Monday after the race, when the
    review of the race week is still to be made."""
    query = (
        select(PlanVersion)
        .where(PlanVersion.status == "approved", PlanVersion.a_race_date < current.started)
        .order_by(PlanVersion.seq.desc())
    )
    found = session.scalar(query.limit(1))
    return found if found is not None and goal_of(found.inputs_json).kind == "race" else None


def _update_season(session: Session, current: PlanVersion, today: date, is_over: bool = False) -> None:
    """If the season [is_over], only the review of its race week can still be missing or change."""
    library = read_stored(session, current.library_version_id)
    if library is None or library.rules.rules.monthly_review is None:
        return
    rules = library.rules.rules
    rule = library.rules.rules.monthly_review.values
    started = date.fromisoformat(current.started)
    race = date.fromisoformat(current.a_race_date)
    carried, follows = goal_of(current.inputs_json).carried, plans.Follows.of(current)

    def inputs_of(day: date) -> Inputs:
        return plans.read_inputs(session, min(day, race), rules, started, carried=carried, follows=follows)

    weeks: SeasonWeeks | None = None
    # Reviews from before server 0.26 have a month as their key.
    made = sorted(date.fromisoformat(key) for key in session.scalars(select(MonthlyReview.month)) if len(key) == 10)
    until = race - timedelta(days=race.weekday()) + WEEK if is_over else started + WEEK
    last = min(today, until) if is_over else today
    while until <= last:
        monday, until = until - WEEK, until + WEEK
        if weeks is None:
            weeks = SeasonWeeks(library, inputs_of(today))
        if not weeks.recovers(monday) and not monday <= race < monday + WEEK:
            continue
        end = monday + WEEK
        saved = session.get(MonthlyReview, end.isoformat())
        if saved is None and any(abs((end - one).days) < BLOCK * 7 / 2 for one in made):
            continue  # The A race moved, and the recovery weeks with it. The review of this block already exists.
        if saved is not None and today >= end + timedelta(days=rule.follows_late_logs_days):
            continue
        inputs = inputs_of(end)
        planned = sorted(
            (row for _, found in rows(session) for row in found), key=lambda row: (row.local_date, row.position)
        )
        progress = Progress(session, rules, inputs, end, SeasonWeeks(library, inputs), planned, by_id(planned))
        judge = Judge(session, library, progress.planned)
        content = _Month(session, progress, judge, rule, end, race).make().model_dump_json()
        if saved is None:
            at = now()
            version = current.library_version_id
            session.add(
                MonthlyReview(
                    month=end.isoformat(), library_version_id=version, facts_json=content, created_at=at, updated_at=at
                )
            )
            made.append(end)
        elif saved.facts_json != content:
            saved.facts_json, saved.updated_at = content, now()


class _Month:
    def __init__(
        self, session: Session, progress: Progress, judge: Judge, rule: Rule, end: date, race: date
    ) -> None:  # fmt: skip
        self.session = session
        self.progress = progress
        self.end = end
        self.race = race
        self.first = max(end - BLOCK * WEEK, progress.started)
        self.short, self.long = self.windows(rule)
        self.normal = progress.normal_weeks(TREND)
        """The reviews, newest first."""
        trend = logged(session, end - TREND * WEEK, end)
        self.sessions = [found for row in trend if (found := judge.judge(row)) is not None]
        self.changes: dict[str, tuple[float, str]] = {}
        """How much each metric improved in %, and since when: the longest comparison there is."""

    def windows(self, rule: Rule) -> tuple[int, int]:
        """The weeks chosen in Settings, or the values of P47."""
        found = []
        for name, usual in ((SHORT, rule.short_weeks), (LONG, rule.long_weeks)):
            entered = fitness.history(self.session, name, self.end)
            found.append(int(entered[-1].value) if entered and entered[-1].value else usual)
        return (found[0], found[1]) if 0 < found[0] < found[1] <= TREND else (rule.short_weeks, rule.long_weeks)

    def make(self) -> Month:
        done = self.progress.done_percent(self.first, self.end)
        metrics = self.performance()
        training = self.training()
        patterns = [
            Section(title=f"Changes to the plan, {self.long} weeks", facts=self.adjusted()),
            Section(title=f"Why sessions went differently, {self.long} weeks", facts=self.reasons()),
            Section(title=f"Pain, illness and breaks, {self.long} weeks", notes=self.health()),
            Section(title=f"Your notes, {self.short} weeks", notes=self.notes()),
        ]
        sections = [
            Section(title="Body and recovery", facts=self.body()),
            Section(title="Food on long workouts", facts=self.fuel()),
        ]
        return Month(
            done_percent=None if done is None else round(done),
            sections=[one for one in sections if one.facts],
            until=self.end.isoformat(),
            findings=self.findings(),
            metrics=metrics,
            training=training,
            race=self.outlook(),
            patterns=[one for one in patterns if one.facts or one.notes],
            time_note=time_note(self.progress.rules, self.progress.inputs.goal, self.progress.inputs.available),
        )

    def since(self, weeks: int) -> date:
        return max(self.end - weeks * WEEK, self.progress.started)

    # --- The opening (REV-6) ---

    def findings(self) -> list[Fact]:
        found = []
        stall = self.progress.rules.stall
        flat = 1 if stall is None else stall.values.flat_below_percent
        # FTP already covers the part of W/kg that isn't body weight.
        changes = {name: change for name, change in self.changes.items() if name != "W/kg"}
        if changes:
            best = max(changes, key=lambda name: changes[name][0])
            if changes[best][0] >= flat:
                found.append(Fact(name="Biggest gain", value=self.moved(best)))
            worst = min(changes, key=lambda name: changes[name][0])
            if changes[worst][0] < flat:
                found.append(Fact(name="Lagging", value=self.moved(worst)))
        cut, unusual = self.why()
        # One occurrence is no pattern.
        [*most] = [one for one in (cut + unusual).most_common() if one[1] > 1 and one[0] != NO_REASON]
        if most:
            reason, count = most[0]
            text = f"{reason[0].upper()}{reason[1:]}, in {count} sessions of the last {self.long} weeks"
            found.append(Fact(name="Most frequent obstacle", value=text))
        return found

    def moved(self, name: str) -> str:
        change, since = self.changes[name]
        better = _better(change)
        return f"{name}, {better} {'as' if better == SAME else 'than'} {since}"

    # --- Performance (REV-10) ---

    def performance(self) -> list[Metric]:
        """Normal weeks only: a recovery week makes everything look worse than it is."""
        if not self.normal:
            return []
        scores = self.progress.scores()
        shown = units(self.session)

        def pace(name: str, change: Callable[[float], float]) -> Callable[[date], float | None]:
            on = self.stat(name)
            return lambda day: None if (value := on(day)) is None else change(value)

        found = [
            self.value(CALLED[fitness.FTP], "watts", self.stat(fitness.FTP)),
            self.value("W/kg", "ratio", self.per_kg),
            self.value("Run threshold pace", "pace", pace(RUN_THRESHOLD, shown.run_pace), shown.per_long),
            self.value("Easy run pace", "pace", pace(fitness.EASY_PACE, shown.run_pace), shown.per_long),
            self.similar("Heart rate at a similar run pace", self.run_hr),
            self.value("Swim threshold pace", "pace", pace(SWIM_THRESHOLD, shown.swim_pace), shown.per_short),
            self.similar("Swim speed at a similar effort", self.progress.swim_speed),
            self.value("Strength score", "score", lambda day: score_before(scores, day + timedelta(days=1))),
        ]
        return [one for one in found if one is not None]

    def stat(self, name: str) -> Callable[[date], float | None]:
        entered = fitness.history(self.session, name, self.end)

        def on(day: date) -> float | None:
            return next((one.value for one in reversed(entered) if one.local_date <= day.isoformat()), None)

        return on

    def per_kg(self, day: date) -> float | None:
        """Watts per kg on a day, with the average weight (WT-7)."""
        weight = self.progress.average_weight(day + timedelta(days=1))
        ftp = self.stat(fitness.FTP)(day)
        return ftp / weight if weight and ftp else None

    def run_hr(self, new: list[Rated], old: list[Rated]) -> float | None:
        rules = self.progress.rules
        if rules.similar_hr is None or rules.stall is None:
            return None
        return self.progress.run_hr(new, old, rules.stall.values.least_workouts)

    def references(self) -> list[tuple[str, date | None]]:
        """What to compare with: a name, and the Monday of the newest normal week that is at least that old."""
        newest = self.normal[0]
        found: list[tuple[str, date | None]] = []
        for weeks in (self.short, self.long):
            # The weeks before the plan had no recovery weeks to leave out.
            wanted = newest - weeks * WEEK
            week = next((one for one in self.normal if one <= wanted), wanted)
            found.append((f"{weeks} weeks ago", week))
        return found

    def value(
        self, name: str, kind: Kind, on: Callable[[date], float | None], unit: str = ""
    ) -> Metric | None:  # fmt: skip
        """A metric that is known on every day."""

        def last_day(monday: date) -> date:
            return monday + WEEK - timedelta(days=1)

        current = on(last_day(self.normal[0]))
        if current is None:
            return None
        show = SHOWN[kind]
        compared = []
        at_start = on(self.progress.started - timedelta(days=1)) or on(last_day(self.normal[-1]))
        before = [(name_, None if week is None else on(last_day(week))) for name_, week in self.references()]
        for since, old in [*before, ("Season start", at_start)]:
            if old is None:
                compared.append(Fact(name=since, value=TOO_LITTLE.capitalize()))
                continue
            change = 100 * ((old / current if kind == "pace" else current / old) - 1)
            compared.append(Fact(name=since, value=f"{show(old)}{unit}, now {_better(change)}"))
            if since != "Season start":
                self.changes[name] = (change, since)
        days = [last_day(self.end - number * WEEK) for number in range(TREND, 0, -1)]
        days = [one for one in days if self.progress.weeks.grows(one - timedelta(days=6))]
        points = [(day.isoformat(), round(found, 3)) for day in days if (found := on(day)) is not None]
        return Metric(name=name, value=f"{show(current)}{unit}", kind=kind, compared=compared, points=points)

    def similar(self, name: str, change: Callable[[list[Rated], list[Rated]], float | None]) -> Metric | None:
        """A metric that compares workouts: those of the last block with those of an earlier one."""

        def block(newest: date) -> list[Rated]:
            """The normal weeks of one block, up to the week [newest]."""
            return [
                one
                for one in self.sessions
                if newest - (BLOCK - 1) * WEEK <= (monday := one.day - timedelta(days=one.day.weekday())) <= newest
                and self.progress.weeks.grows(monday)
            ]

        newest = self.normal[0]
        now_ = block(newest)
        start = self.progress.started + (BLOCK - 1) * WEEK
        is_apart = start <= newest - BLOCK * WEEK
        compared = []
        for since, week in [*self.references(), ("Season start", start if is_apart else None)]:
            found = None if week is None else change(now_, block(week))
            compared.append(
                Fact(name=since, value=TOO_LITTLE.capitalize() if found is None else f"Now {_better(found)}")
            )
            if found is not None and since != "Season start":
                self.changes[name] = (found, since)
        if all(one.value.lower() == TOO_LITTLE for one in compared):
            return Metric(name=name, kind="percent", compared=compared) if now_ else None
        first = block(start)
        points = []
        week = newest
        while week > start:
            found = change(block(week), first)
            if found is not None:
                points.append(((week + WEEK - timedelta(days=1)).isoformat(), round(found, 1)))
            week -= BLOCK * WEEK
        points = [((start + WEEK - timedelta(days=1)).isoformat(), 0.0), *reversed(points)] if points else []
        return Metric(name=name, kind="percent", compared=compared, points=points)

    # --- Training (REV-11) ---

    def training(self) -> list[Window]:
        """The longer period only appears once it covers more than the shorter one."""
        firsts = [(self.short, self.since(self.short))]
        if self.since(self.long) < firsts[0][1]:
            firsts.append((self.long, self.since(self.long)))
        return [self.window(weeks, first) for weeks, first in firsts]

    def window(self, weeks: int, first: date) -> Window:
        due = [_parts(row) for row, _ in self.progress.due(first, self.end)]
        done: dict[str, list[float]] = {}
        for row in logged(self.session, first, self.end):
            done.setdefault("bike" if row.sport.endswith("_bike") else row.sport, []).append(seconds(row))
        sports = []
        for sport in SPORTS:
            planned = [parts[sport] for parts in due if sport in parts]
            mine = done.get(sport, [])
            if planned or mine:
                sports.append(
                    SportTime(
                        sport=sport,
                        planned=len(planned),
                        done=len(mine),
                        planned_s=round(60 * sum(planned)),
                        done_s=round(sum(mine)),
                    )  # fmt: skip
                )
        behind = max(sports, key=lambda one: one.planned - one.done, default=None)
        text = None
        if behind is not None and behind.done < behind.planned:
            sessions = _count(behind.planned - behind.done, "fewer session", "fewer sessions")
            text = f"{behind.sport.capitalize()} falls short the most: {sessions} than planned."
        return Window(weeks=weeks, first=first.isoformat(), end=self.end.isoformat(), sports=sports, text=text)

    # --- Race outlook (REV-12) ---

    def outlook(self) -> Outlook | None:
        rules = self.progress.rules
        last = min(self.end - timedelta(days=1), self.race)
        known: dict[date, estimate.Estimate] = {}

        def on(day: date) -> estimate.Estimate:
            if day not in known:
                known[day] = estimate.estimate(self.session, rules, day)
            return known[day]

        current = on(last)
        if current.total is None:
            return None
        goal = self.stat("goal_time_s")(last)
        references = [(f"{weeks} weeks ago", last - weeks * WEEK) for weeks in (self.short, self.long)]
        references.append(("Season start", self.progress.started))
        total = current.total

        def compared(value: Callable[[date], float | None], show: Callable[[date], str]) -> list[Fact]:
            mine = value(last)
            found = []
            for since, day in references:
                old = value(day)
                if old is None or mine is None:
                    found.append(Fact(name=since, value=TOO_LITTLE.capitalize()))
                else:
                    found.append(Fact(name=since, value=f"{show(day)}, now {_faster(old - mine)}"))
            return found

        def expected(day: date) -> float | None:
            found = on(day).total
            return None if found is None else found.expected_s

        def span(day: date) -> str:
            found = on(day).total
            return "" if found is None else f"{clock(found.expected_s)} to {clock(found.poor_s)}"

        days = [min(one + WEEK - timedelta(days=1), last) for one in reversed(self.normal)]
        points = [(day.isoformat(), found) for day in days if (found := expected(day)) is not None]
        metrics = [
            Metric(name="Finish time", value=span(last), kind="time", compared=compared(expected, span), points=points)
        ]
        for sport in ENDURANCE:
            target = self.stat(f"target_{sport}_s")
            now_ = target(last)
            if now_ is not None:
                texts = compared(target, lambda day, target=target: clock(target(day) or 0))  # type: ignore[misc]
                metrics.append(
                    Metric(name=f"{sport.capitalize()} target", value=clock(now_), kind="time", compared=texts)
                )
        text = []
        if goal is not None:
            gap = total.expected_s - goal
            text.append(f"Your goal is {clock(goal)}. The estimate is {_apart(gap)}.")
            targets = [self.stat(f"target_{name}_s")(last) for name in (*ENDURANCE, "transitions")]
            if all(one is not None for one in targets):
                summed = sum(one or 0 for one in targets)
                text.append(f"Your targets add up to {clock(summed)}, which is {_apart(summed - goal)}.")
        for since, day in reversed(references[:2]):
            old = on(day)
            if old.total is None:
                continue
            moves = {sport: old.parts[sport].expected_s - part.expected_s for sport, part in current.parts.items()}
            sport = max(moves, key=lambda one: abs(moves[one]))
            if round(moves[sport] / 60):
                text.append(f"The {sport} moved the estimate most: it is {_faster(moves[sport])} than {since}.")
            break
        return Outlook(text=text, metrics=metrics, goal_s=None if goal is None else round(goal))

    # --- Patterns (REV-13) ---

    def adjusted(self) -> list[Fact]:
        """The changes that took effect, by sport and zone. The usual steps of the plan don't count as changes."""
        query = (
            select(WeeklyAdjustment)
            .join(WeeklyReview, WeeklyReview.id == WeeklyAdjustment.review_id)
            .where(
                WeeklyReview.monday > self.since(self.long).isoformat(),
                WeeklyReview.monday <= self.end.isoformat(),
                WeeklyAdjustment.status.in_(IN_EFFECT),
                WeeklyAdjustment.stat.is_(None),
            )
        )
        counts: dict[str, Counter[str]] = {}
        for row in sorted(self.session.scalars(query), key=lambda one: (SPORTS + ("all",)).index(one.sport)):
            if row.change in CHANGES:
                name = "Strength" if row.sport == "strength" else row.title
                counts.setdefault(name, Counter())[row.change] += 1
        return [
            Fact(name=name, value=", ".join(_count(found[one], *CHANGES[one]) for one in CHANGES if found[one]))
            for name, found in counts.items()
        ]

    def why(self) -> tuple[Counter[str], Counter[str]]:
        """The reasons for workouts that were cut short, and for those that felt far from expected."""
        cut: Counter[str] = Counter()
        unusual: Counter[str] = Counter()
        judged = {one.row.id: one for one in self.sessions}
        for row in logged(self.session, self.since(self.long), self.end):
            if row.status == "partial":
                cut[REASONS.get(row.end_reason or "", row.end_reason or NO_REASON)] += 1
            elif self.progress.unusual_rpe(judged.get(row.id), row):
                unusual[REASONS.get(row.rpe_reason or "", row.rpe_reason or NO_REASON)] += 1
        return cut, unusual

    def reasons(self) -> list[Fact]:
        return [
            Fact(name=name, value=", ".join(f"{reason} {count}" for reason, count in found.most_common()))
            for name, found in zip(("Cut short", "Far from expected"), self.why(), strict=True)
            if found
        ]

    def health(self) -> list[Note]:
        first = self.since(self.long)
        query = select(InjuryIllness).where(
            InjuryIllness.deleted.is_(False), InjuryIllness.start_date < self.end.isoformat()
        )
        found = []
        for row in self.session.scalars(query):
            start = date.fromisoformat(row.start_date)
            ratings = self.ratings(row)
            last = self.last_day(row, ratings)
            if last is not None and last < first:
                continue
            is_over = last is not None and last < self.end
            text = _count(((last or start) - start).days + 1, "day", "days") if is_over else "Not over yet"
            if ratings:
                text += f", at worst {max(ratings.values())} of 10"
            place = " ".join(one for one in (row.side, row.location) if one and one != "other")
            name = row.kind.capitalize() + (f", {place}" if place else "")
            found.append(Note(day=row.start_date, name=name, text=f"{text}."))
        for away in self.progress.inputs.aways:
            if away.back > first and away.missed < self.end:
                text = f"{_count(away.days, 'day', 'days')} from the first missed session."
                found.append(Note(day=away.missed.isoformat(), name=f"Break, {away.sport}", text=text))
        return sorted(found, key=lambda one: (one.day, one.name))

    def ratings(self, row: InjuryIllness) -> dict[date, int]:
        """The ratings of an injury, by day. The later one of a day counts."""
        found = {} if row.severity is None else {date.fromisoformat(row.start_date): row.severity}
        checks = select(InjuryCheck).where(
            InjuryCheck.injury_id == row.id,
            InjuryCheck.deleted.is_(False),
            InjuryCheck.local_date < self.end.isoformat(),
        )
        for one in sorted(self.session.scalars(checks), key=lambda check: (check.local_date, check.id)):
            found[date.fromisoformat(one.local_date)] = one.severity
        return found

    def last_day(self, row: InjuryIllness, ratings: dict[date, int]) -> date | None:
        """An injury ends when its ratings say that it healed (PAIN-4). Null if it isn't over."""
        if row.kind != "injury":
            return None if row.end_date is None else date.fromisoformat(row.end_date)
        rule = self.progress.rules.injury
        if rule is None:
            return None
        return healed(Injury("", row.location, tuple(sorted(ratings.items()))), rule.values)

    def notes(self) -> list[Note]:
        """The user's notes, word for word."""
        first = self.since(self.short)
        found = [
            Note(day=row.local_date or "", name=name_of(row), text=row.notes)
            for row in logged(self.session, first, self.end)
            if row.notes
        ]
        query = select(InjuryIllness).where(
            InjuryIllness.deleted.is_(False),
            InjuryIllness.start_date >= first.isoformat(),
            InjuryIllness.start_date < self.end.isoformat(),
        )
        found += [
            Note(day=row.start_date, name=row.kind.capitalize(), text=row.notes)
            for row in self.session.scalars(query)
            if row.notes
        ]
        return sorted(found, key=lambda one: one.day)

    # --- Body ---

    def body(self) -> list[Fact]:
        """Changes of the body in the last block, compared with the one before."""
        found = []
        before, after = self.progress.average_weight(self.first), self.progress.average_weight(self.end)
        if before is not None and after is not None:
            change = 100 * (after / before - 1)
            sign = "+" if change >= 0 else "−"
            found.append(Fact(name="Weight", value=f"{sign}{abs(change):.1f}%"))
        for name, table in (("Sleep score", SleepScore), ("Training Readiness", TrainingReadiness)):
            now_, was = (
                self.score(table, self.first, self.end),
                self.score(table, self.first - BLOCK * WEEK, self.first),
            )
            if now_ is not None:
                found.append(Fact(name=name, value=f"{now_:.0f}" + ("" if was is None else f", was {was:.0f}")))
        return found

    def score(self, table: type[SleepScore] | type[TrainingReadiness], first: date, end: date) -> float | None:
        query = select(table).where(
            table.deleted.is_(False), table.local_date >= first.isoformat(), table.local_date < end.isoformat()
        )
        # The later one of a day counts.
        found: list[Any] = sorted(self.session.scalars(query), key=lambda row: str(row.id))
        by_day = {row.local_date: row.score for row in found}
        return average(by_day.values())

    def fuel(self) -> list[Fact]:
        """Average fueling, only from workouts where it was entered (FUEL-1)."""
        found = []
        fields = (("Carbs", "carbs_g", "g"), ("Fluids", "fluids_ml", "fl oz"), ("Sodium", "sodium_mg", "mg"))
        long = [row for row in logged(self.session, self.first, self.end) if seconds(row) > LONG_S]
        for name, field, unit in fields:
            known = [row for row in long if getattr(row, field) is not None]
            hours = sum(seconds(row) for row in known) / 3600
            if hours:
                amount = sum(getattr(row, field) for row in known) / hours / (29.5735 if field == "fluids_ml" else 1)
                found.append(Fact(name=name, value=f"{amount:.0f} {unit} an hour"))
        if found:
            total = time_text(sum(seconds(row) for row in long))
            found.insert(0, Fact(name="Workouts over 90 min", value=f"{len(long)}, {total}"))
        return found


NO_REASON = "no reason given"
SAME = "the same"
CHANGES = {
    "more": ("increase", "increases"),
    "same": ("hold", "holds"),
    "less": ("reduction", "reductions"),
    "recovery": ("extra recovery week", "extra recovery weeks"),
    "restart": ("restart", "restarts"),
}
SHOWN: dict[Kind, Callable[[float], str]] = {
    "watts": lambda value: f"{value:g} W",
    "ratio": lambda value: f"{value:.2f}",
    "pace": clock,
    "score": lambda value: f"{value:.0f}",
}


def _parts(row: PlannedWorkout) -> dict[str, float]:
    """The planned minutes by sport."""
    if row.sport != "brick":
        return {row.sport: row.minutes}
    run = sum(step["minutes"] for step in json.loads(row.steps_json) if step["sport"] == "run")
    return {"bike": row.minutes - run, "run": run}


def _count(count: int, one: str, more: str) -> str:
    return f"{count} {one if count == 1 else more}"


def _better(percent: float) -> str:
    size = f"{abs(percent):.1f}".removesuffix(".0")
    return SAME if size == "0" else f"{size}% {'better' if percent > 0 else 'worse'}"


def _faster(seconds_: float) -> str:
    minutes = round(abs(seconds_) / 60)
    return SAME if not minutes else f"{time_text(60 * minutes)} {'faster' if seconds_ > 0 else 'slower'}"


def _apart(seconds_: float) -> str:
    """The difference to the goal time, in words."""
    minutes = round(abs(seconds_) / 60)
    if not minutes:
        return "right at it"
    return f"{time_text(60 * minutes)} {'slower' if seconds_ > 0 else 'faster'} than that"
