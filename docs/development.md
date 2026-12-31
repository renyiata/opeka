# Development

How to work on Opeka: the rules every change follows, the tools, the commands and the writing style.

Read these first, as far as your change needs them:

- `docs/requirements.md` says what the app does. Every rule has an ID, for example ADJ-2. If documents disagree, this one wins.
- `docs/architecture.md` covers the structure, database, API, sync and releases.
- `docs/trainer.md` is required reading before any change to Bluetooth or ERG control.
- `docs/screens/` has sketches of the two ride screens. They show hierarchy and controls, not exact pixels.

## Project rules

1. **Training values have a source.** Watts, percentages, paces, durations, RPE bands, limits and formulas come only from `docs/requirements.md` and `library/rules.yaml`. If a value is missing, it has to be decided and added there first.
2. **There is no AI in the app.** Plans, targets and reviews come from fixed rules.
3. **Workouts are never lost.** Ride samples are written to disk as they arrive. The app doesn't delete or overwrite a completed workout on its own. The user can delete one after a confirmation, and the server keeps its data marked as deleted (LOG-9). There are two exceptions. A ride-only device removes its local copy once the server has confirmed the record and the checksum of its samples, and a verified backup has both (SYS-20); unsent and unfinished rides always stay. And the user can replace or erase everything on a device, after a check that nothing is lost or a second confirmation (SYS-22, SYS-24).
4. **Trainer safety comes first.** Follow the limits in `docs/trainer.md`. Every target passes through `TargetGuard` before it is sent.
5. **The app works offline** for everything that section 11 of the requirements lists.
6. **No secrets or personal data in the repository.** That means no keystores, tokens, passwords, database files or exported workouts, and no personal details in code, tests, documents, commits, pull requests or issues. Tests use made-up data. Personal data is always encrypted at rest and in transit (SYS-13 to SYS-15).

## Tech stack

| Part | Choice |
|---|---|
| Android app | Kotlin, Jetpack Compose, Material 3, Coroutines/Flow |
| App storage | Room (SQLite); DataStore for settings |
| Background work | Foreground service for rides, WorkManager for sync |
| Bluetooth | Android BLE APIs behind the project's own `Trainer` interface |
| Network | Ktor client (its mock engine in tests), kotlinx.serialization |
| 3D ride view | Three.js in an Android WebView with `androidx.webkit`, bundled in the APK; TypeScript, Vite and `@types/three` as build tools; tests with Node's own test runner |
| Server | Python 3.13, FastAPI (standard extras, including Uvicorn), Pydantic, SQLAlchemy, Alembic, `argon2-cffi`, PyYAML |
| Server database | SQLite with `journal_mode=DELETE` and `synchronous=FULL`, one server process, on encrypted storage. No WAL, because the storage may be virtiofs |
| Python tooling | uv, Ruff, mypy, pytest, HTTPX (tests only) |
| Deployment | Docker Compose behind a Caddy proxy |

The application ID is `app.opeka`, and the minimum Android version is 15 (API 35). Libraries are current stable versions, pinned in `gradle/libs.versions.toml` and `uv.lock`. Suggest a new dependency in an issue before using it.

## Folders

```
app/                 Android app
  core/              Pure Kotlin: workout model, ride engine, TargetGuard, FTMS, planning
  mobile/            Android UI, Bluetooth, Room, services
server/              FastAPI app with the planner and the rules
docs/                Requirements and design
library/             Rules, workouts and drills
scenarios/           Simulated seasons
world/               3D ride view
.github/             Tests, releases and their scripts
```

`app/core` must not import Android classes, so that the ride engine can be tested without a device.

## Development environment

- JDK 25 with Gradle 9.1 or newer, also in GitHub Actions. The app compiles to Java 17 bytecode.
- Node 22 for the 3D view, and uv for the server.
- Local Android tests use Robolectric. Device tests run on an emulator in GitHub Actions. Don't run instrumented tests on a phone that you train with.

## Commands

Run Android commands from `app/`, server commands from `server/`. If a command changes, update this table in the same pull request.

| Task | Command |
|---|---|
| Unit tests | `./gradlew test` |
| Lint | `./gradlew lint` |
| Debug build | `./gradlew assembleDebug` |
| Install on a connected device | `./gradlew installDebug` |
| Sync against the real server | `../.github/scripts/test-sync.sh` |
| Device tests | `./gradlew connectedDebugAndroidTest` (GitHub Actions only: `device.yml`) |
| Server tests | `uv run pytest` |
| Server tests in four processes | `uv run ../.github/scripts/test-server.py` |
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
| Check the text (from the root) | `.github/scripts/check-text.py` |

Debug builds use the application ID `app.opeka.debug`, so they install beside the released app and leave its data alone.

## Conventions

- Times are stored in UTC as ISO 8601. Planned workouts also store a local date, because "Saturday" has to stay Saturday while traveling.
- IDs are UUIDv7, created by whichever side creates the record.
- Seconds, meters, kilograms and watts are stored. Miles, yards and pounds are for display only. Strength and body weight keep the value and unit as entered, so 135 lb never becomes 134.9.
- Bike targets are stored as % of FTP and rounded to whole watts only for sending or display.
- Missing data is null, not 0.
- Text in the app is short and plain, without streaks, badges or guilt.
- Tests come with the code and name the requirement they check, in the test name or a comment, for example `// RIDE-6`.
- Run the tests and lint before opening a pull request, and say in it what you could not test. Changes to trainer control need a ride on a real trainer.

## Writing style

- Write about "the user", or "the rider" during a ride, and "you" in guides. Don't write as "I", "me" or "my", apart from the app's own answer buttons.
- Use the usual technical term: fps, vertex, texture, frame, automatically, immediately.
- A comment explains why, or what isn't obvious. Outside of tests, no comment is only a rule ID, and none repeats a name.
- Requirements describe what the app does. They don't address the reader or record who decided something.
- Documents describe the finished system, not the phase in which it was built.
- A commit subject covers one topic in under about 65 characters, without rule IDs. An ID can go in the body.
- A change that alters behavior updates the documents, the sketches and `CHANGELOG.md` in the same pull request.
