# Opeka

Self-hosted triathlon training app for one user: an Android app that runs indoor bike workouts and logs training, plus a NAS server that plans the season.

## Read before working

- `docs/requirements.md`: what to build. Every rule has an ID (for example ADJ-2). It wins over any other document.
- `docs/architecture.md`: structure, database, API, sync, releases.
- `docs/trainer.md`: read before touching anything Bluetooth or ERG.
- `docs/screens/`: layout sketches. Match the hierarchy and controls, not the exact pixels.

Read only the sections a task needs.

## Current phase

**Phase 6: Virtual ride view.** Build only the stage I approved, in the order of `docs/architecture.md` section 10. Phase 5a is finished; its second part, the monthly review by fixed rules (REV-6, REV-10 to REV-14), is approved and ships with the equipment tracker. Update this line when I confirm that a phase is finished. The build order is in requirements section 12.

## Rules that must not be broken

1. **Never invent training values.** Watts, percentages, paces, durations, RPE bands, limits and formulas come from `docs/requirements.md` (later, `rules.yaml`). If a value is missing, stop and ask.
2. **No AI in the app.** Plans, targets and reviews come only from fixed rules. Never add an LLM or AI feature.
3. **Never lose a workout.** Ride samples are written to disk as they arrive. The app never deletes or overwrites a completed workout by itself. Only I can delete one, after a confirmation, and the NAS keeps its data marked as deleted (LOG-9). One exception: a ride-only device removes its local copy once the server confirmed the record and the checksum of its samples, and a verified backup has both (SYS-20). Never remove unsent or unfinished rides.
4. **Trainer safety comes first.** Follow the limits in `docs/trainer.md`. Never send a target that has not passed through `TargetGuard`.
5. **The app must work offline** for everything listed as "Works offline" in requirements section 11.
6. **Protect secrets and personal data.** Never commit keystores, tokens, passwords, database files or exported workouts. Personal data is always encrypted at rest and in transit (SYS-13 to SYS-15). Use invented data in tests, examples and logs.
   Personal details stay outside this repository. Never copy them into code, tests, docs, commit messages, pull requests or issues. This repository is public: check the diff for personal details before each push.
7. **Never uninstall the app or clear its data on a real device** without asking. Unsynced workouts would be lost.

If two documents conflict, or a requirement seems wrong or unsafe, say so before coding.

## Tech stack

| Part | Choice |
|---|---|
| Android app | Kotlin, Jetpack Compose, Material 3, Coroutines/Flow |
| App storage | Room (SQLite); DataStore for settings |
| Background work | Foreground service for rides, WorkManager for sync |
| Bluetooth | Android BLE APIs behind our own `Trainer` interface |
| Network | Ktor client (its mock engine in tests), kotlinx.serialization |
| 3D ride view (Phase 6) | Three.js in an Android WebView with `androidx.webkit`, bundled in the APK; TypeScript, Vite and `@types/three` as build tools; tests with Node's own test runner |
| Server | Python 3.13, FastAPI (standard extras, including Uvicorn), Pydantic, SQLAlchemy, Alembic, `argon2-cffi`, PyYAML |
| Server database | SQLite with `journal_mode=DELETE` and `synchronous=FULL` (never WAL: the storage may be virtiofs), one server process, under `/srv/opeka/data` on encrypted storage |
| Python tooling | uv, Ruff, mypy, pytest, HTTPX (tests only) |
| Deployment | Docker Compose on the NAS, behind the existing Caddy proxy |

Application ID: `app.opeka`. Minimum Android version: 15 (API 35). Use current stable library versions, pinned in `gradle/libs.versions.toml` and `uv.lock`. Ask before adding a dependency that isn't listed here.

## Layout

```
app/                 Android app
  core/              Pure Kotlin: workout model, ride engine, TargetGuard, FTMS parsing
  mobile/            Android UI, Bluetooth, Room, services
server/              FastAPI app, planning and rules (from Phase 2)
docs/                Requirements and design
library/             Rules, workouts and drills
scenarios/           Simulated seasons (from Phase 3)
world/               3D ride view (from Phase 6)
.github/workflows/   Tests and releases
```

`app/core` must not import Android classes, so the ride engine can be tested without a device.

## Development environment

- Java is JDK 25, so use Gradle 9.1 or newer. Use JDK 25 in GitHub Actions too, and compile to Java 17 bytecode.
- Use Robolectric for local Android tests and an emulator in GitHub Actions for device tests. Never run instrumented tests on real devices.
- Notes about my own computer, network and devices are in `CLAUDE.local.md`, which is not in the repository.

## Commands

Run Android commands from `app/`, server commands from `server/`. If a command here stops being correct, fix this file in the same change.

| Task | Command |
|---|---|
| Unit tests | `./gradlew test` |
| Lint | `./gradlew lint` |
| Debug build | `./gradlew assembleDebug` |
| Install on a connected device | `./gradlew installDebug` |
| Sync against the real server | `../.github/scripts/test-sync.sh` |
| Device tests | `./gradlew connectedDebugAndroidTest` (GitHub Actions only: `device.yml`) |
| Server tests | `uv run pytest` |
| Server checks | `uv run ruff check . && uv run ruff format --check . && uv run mypy .` |
| Server, local, first time | `mkdir -p .dev/{data,backups} && touch .dev/{data,backups}/.opeka-storage && OPEKA_DATA_DIR=.dev/data OPEKA_BACKUP_DIR=.dev/backups uv run python -m opeka init` |
| Server, local | `OPEKA_DATA_DIR=.dev/data OPEKA_BACKUP_DIR=.dev/backups OPEKA_LIBRARY_DIR=../library uv run fastapi dev` |
| 3D view, first time (from `world/`) | `npm ci --ignore-scripts` |
| 3D view checks (from `world/`) | `npm test && npm run build` |
| 3D view for the app (from `world/`, before a debug build) | `npm run build` |
| 3D view preview (from `world/`) | `npm run dev`, then open http://localhost:5173 |
| New sample roads | `OPEKA_WRITE_SAMPLES=1 ./gradlew :core:test --tests '*SampleRoutesTest'` |
| New copies for the app, after a change to `library/` or the planner (then run `:core:test`) | `OPEKA_WRITE_APP_COPY=1 uv run pytest tests/test_app_copy.py tests/test_app_stories.py` |
| Check the library | `OPEKA_LIBRARY_DIR=../library uv run python -m opeka check-library` |

Debug builds use the application ID `app.opeka.debug`, so they install beside the released app and never touch its data.

## How to work

1. For anything larger than a small fix, propose a short plan and list the requirement IDs it covers. Wait for my approval.
2. Work on a branch in small commits.
3. Write tests with the code. Put requirement IDs in test names or comments, for example `// RIDE-6`.
4. Before saying something is done, run the tests and lint, and report the real results. Say plainly what you could not test, especially anything needing the real trainer.
5. For trainer changes, give me a short checklist to run on the real KICKR.
6. Update the docs when behavior changes. Do not change requirements without asking.

## Conventions

- Times are stored in UTC as ISO 8601. Planned workouts also store a local date, because "Saturday" must stay Saturday when I travel.
- IDs are UUIDv7, created by whichever side creates the record.
- Store seconds, meters, kilograms and watts. Convert to miles, yards and pounds only for display. Store the entered value and unit for strength and body weight, so 135 lb never becomes 134.9.
- Store bike targets as % of FTP and round to whole watts only when sending or displaying.
- Missing data is null, never 0.
- User-facing text is short and plain. No streaks, badges or guilt.
- Commit messages: imperative, with IDs when relevant, for example `Add cadence release (RIDE-6)`.
