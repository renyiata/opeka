# Opeka architecture

Version 0.5 · 2026-12-24. Covers Phases 1 and 2 in detail and later phases in outline. † = starting default.

## 1. Overview

```
Tablet / Pixel                         NAS (Docker)
┌───────────────────────┐   HTTPS     ┌──────────────────────────┐
│ Compose UI            │  home LAN   │ Caddy → FastAPI          │
│ Ride engine (core)    │◄───────────►│         planning, rules  │
│ Room DB + outbox      │   or VPN    │         SQLite           │
└─────────┬─────────────┘             └──────────────────────────┘
          │ Bluetooth FTMS
     KICKR CORE 2
```

| Data | Who owns it |
|---|---|
| Plan, targets, rules, approvals | Server |
| FTP, until Phase 4 | Either device adds a dated entry, also offline; the newest date applies. Completed rides keep the FTP they used |
| Completed workouts, samples, injury, weight | Whichever device logged them, until synced; then the server keeps every version |

The app never calculates a plan. It converts cached % FTP targets to watts and applies the user's mid-ride changes.

## 2. Decisions

| Decision | Reason |
|---|---|
| SQLite on the server, not PostgreSQL | One user, small data, one file to back up and restore |
| The storage may be a shared folder of a virtual machine (virtiofs) | SQLite therefore runs without WAL, and `init` tests the storage before creating a database (section 7) |
| Live database and backups both under `/srv/opeka` | Matches the other services, sits on encrypted storage and is covered by the NAS backups. the off-site copy may copy the live database too, but only `/backups` is ever restored. Tradeoff: after a reboot, the server stays down until storage is unlocked. The app keeps working offline meanwhile |
| Own thin FTMS layer, not a vendor SDK | Small, standard protocol, testable with a fake trainer |
| Private GitHub repository, with no personal data in it | Race dates and home network details are still better kept private. Health data stays out completely |
| Server deployed by `git pull` and rebuild | No registry login to maintain |

## 3. Phase 1: the ride app

Phase 1 needs no server. Personal values are never bundled. FTP is entered in User stats (default none).

### Modules

| Part | Job |
|---|---|
| `core/workout` | Workout model, % FTP to watts, expanding repeats |
| `core/load` | Expected RPE, stress, difficulty, effort graphs, strength estimates, fitness and best power |
| `core/strength` | Exercises with their sets, and the strength score |
| `core/ride` | `RideEngine`: a state machine driven by a clock and trainer events; no Android code |
| `core/ftms` | Encode commands, decode notifications |
| `core/guard` | `TargetGuard`: the only route to a trainer target (see `trainer.md`). Only it can create a `SafeTarget` |
| `core/trainer` | The `Trainer` interface, which accepts only a `SafeTarget` |
| `mobile/ble` | Scanning, connection, command queue; implements `Trainer` |
| `mobile/ride` | Foreground service that owns the engine and recorder |
| `mobile/data` | Room, settings |
| `mobile/ui` | Compose screens |

The service, not the screen, owns the ride. Closing or rotating the screen must not affect it.

### Workout format

JSON, also used by the server later:

```json
{
  "schema": 1,
  "id": "sample-threshold-3x10",
  "version": 1,
  "name": "Threshold 3 x 10",
  "sport": "bike",
  "steps": [
    {"type": "ramp", "role": "warmup", "seconds": 600, "from_pct": 50, "to_pct": 75},
    {"type": "repeat", "count": 3, "steps": [
      {"type": "steady", "role": "work", "seconds": 600, "pct": 95},
      {"type": "steady", "role": "recover", "seconds": 300, "pct": 55}
    ]},
    {"type": "ramp", "role": "cooldown", "seconds": 600, "from_pct": 60, "to_pct": 45}
  ]
}
```

`role` is `warmup`, `work`, `recover`, `cooldown`, `steady` or `test`. RPE rules use it to find the main set. `test` is a minute of the ramp test (`docs/trainer.md` section 6).

A file with an unknown field, type or role, a step of 0 seconds, a negative percentage or a repeat inside a repeat is rejected.

Without an FTP, `reference_watts` (100 or 200) says what the percentages are of (`docs/trainer.md` section 5). Such a ride stores the reference as its `ftp_used`, so anything that reads an FTP from a ride must leave it out.

Phase 1 bundles three workouts taken from the requirements: the threshold example above, and the starting week's rides as steady steps: 45 min at 61% (85 W at FTP 140) and 60 min at 63% (88 W at FTP 140). The requirements give these rides as 57-64% and 57-68% of FTP; the values are the midpoints of those ranges in watts at the sample FTP, rounded.

### Recording and crash recovery

- One sample per second: time, workout position, target watts, power, cadence, speed, trainer state. A missing reading is null.
- Insert each sample into Room as it arrives. Do not hold more than 1 second in memory.
- Save engine state (step, position, intensity adjustment, pause state) in the same transaction.
- On start, look for a ride without an end time. Offer **Resume** or **Finish and save**; never discard it silently. **Finish and save** uses the time of the last sample as the end time.
- After a resume, re-request trainer control and ramp to the target. Mark the gap; do not fill it.
- Record events separately: pause, resume, skip, extend, intensity change, cadence release, disconnect, reconnect, continue without trainer, app restart.
- If saving fails, for example because storage is full, keep the data in memory, warn the rider and try again every second. The trainer is still released at the end of the ride.
- Android may kill the app. The ride service does not restart by itself; the ride is offered again when the app is next opened. A new ride can't start until the unfinished one is resumed or saved.

### Phase 1 tables (Room)

| Table | Main columns |
|---|---|
| `workout_def` | id, version, json, source |
| `ride` | id, workout_id, workout_version, ftp_used, started_at, ended_at, status (`active`, `completed`, `partial`), end_reason, rpe, avg_hr, max_hr, notes, engine_state |
| `ride_sample` | ride_id, seq, t_ms, workout_ms, target_w, power_w, cadence_rpm, speed_mps, state |
| `ride_event` | id, ride_id, t_ms, type, data_json |

`t_ms` counts from the start of the ride, pauses included. `workout_ms` is how long the workout clock has run, without pauses or skipped parts. `target_w` is the target last sent, or null while none can be sent.

`(ride_id, seq)` is unique. `ftp_used` never changes after the ride starts. The schema of each version is kept in `app/mobile/schemas`. Room migrations are required from the first release; never use destructive migration.

Rides cannot be deleted. After a ride is saved, only a blank RPE, average HR, note or, for a ride cut short, reason can be filled in. An answer already saved is never replaced; corrections (LOG-3) come in Phase 2 with revision history.

### Phase 1 screens

As built then. Later screens are in `docs/screens/app.html`.

1. Workout list, with trainer status
2. Ride (`docs/screens/ride.html`)
3. Finish: summary, RPE, average HR, notes, and the reason if stopped early
4. Ride history and detail
5. Settings: FTP, trainer, export

- The app opens on the workout list. The first start is a short guide (UI-14); it is over once `introduced` is set in the settings file or there is an FTP. A ride in progress always takes over the screen, and the finish screen follows it.
- The shape of the window, not the device, decides the ride layout, so every orientation works. There are no buttons except the choices of a message, which is a popup while the workout stands still. If a message needs room, the power figure shrinks first. The screen stays on only during a ride.
- The ride is saved before the finish screen opens. All its questions can be skipped and answered later from the history.
- Average power and cadence cover the seconds the workout clock ran. Seconds without a reading are left out, not counted as 0.
- The graph in ride detail breaks at gaps and missing readings.

Until app version 0.4, the app could export its rides to a file. The export command on the NAS replaced that (SYS-8).

Not in Phase 1: workout editing (RIDE-10), and prompts about unusual RPE (LOG-7, LOG-8).

### Phase 2 changes to the app database

Version 2 adds, without changing what version 1 stored:

- `outbox`: changes the server has not confirmed, each kept exactly as it is sent, so a repeat is identical (SYS-4).
- `sync_state`: one row, made by the first login: `server_id`, cursor, last sync and the last problem.
- `conflict`: conflicts I still have to settle.
- `ride`: `upload` (`ask`, `yes` or `never`), `revision_id`, what is known about its samples on the server, and the workout itself for a ride from another device.

Version 3 adds, again without changing anything stored:

- `log_record`: workouts logged by hand, custom workouts, and injury, illness and travel. All types share one table: ID, type, day, `deleted`, `revision_id`, and the fields as JSON, exactly as the server knows them.
- `earlier_version`: what a record or a ride's answers were before I corrected or deleted them here. It is never emptied, because a ride I chose not to upload has no other history.
- `ride`: the local date, the custom workout it was ridden for (`plan_id`, `plan_json`), the reason or confirmation for an unusual RPE, fueling and `deleted`.

Upgrading to version 3 also resets the pull cursor, because version 2 skipped the records it couldn't show.

A ride or record and its outbox entry are saved in one transaction. Ending a ride queues the whole ride; a correction or deletion queues only the fields that changed.

Version 4 adds `ride_metric`: stress, normalized power and best power of each ride, calculated from its samples. It is only a copy, is never sent, and is calculated again when `RideMetricRow.FORMULA` changes. `log_record` also holds exercises, body weight and sleep scores. The pull cursor is reset again, because version 3 skipped those.

Version 5 changes no table: `log_record` also holds user stats and weight phases. The pull cursor and the time of the last sync are cleared. FTP moves from the settings file to User stats. A device keeps using its old FTP until one whole sync is done, or at once without a server. Then it adds its FTP if there is none, does nothing if the other device has the same, and otherwise asks which one is right.

Version 6 changes no table either: `log_record` also holds races and the training before the plan. The pull cursor is reset again, because version 5 skipped those.

Version 7 changes no table either: `log_record` also holds Training Readiness. The pull cursor is reset again.

Version 10 adds `season_plan`, the last plan from the server. The pull cursor is reset again, for `replaces_id`.

Version 11 changes no table: `log_record` also holds changes to the plan. The pull cursor is reset again.

Version 13 adds `reason_needed` to `ride` (SYS-21). The pull cursor is reset again.

Version 14 adds `reviews_json` to `sync_state`: every weekly review, as the server last sent them. Answers need the server and are never queued.

Version 15 adds `months_json` beside it: every monthly review.

Version 16 adds `ride_world`, the world of the 3D view of a ride (section 10). It never syncs, and a ride-only device removes it together with its ride.

Version 17 adds `equipment_json` to `sync_state`: the miles of each part, as the server last sent them. It also reads everything from the server once more, because earlier versions skipped the equipment.

Version 18 adds `own_part` and `own_shown`, for a device without a server (section 7, "Planning in the app").

Version 19 changes no table: `log_record` also holds `series`, and changes to the plan have a `place`. The pull cursor is reset again, because earlier versions skipped both.

`workout_json` of a custom workout holds the steps of an indoor ride, or the exercises of a strength workout with their targets. Every version of the steps gets a new workout ID, so a ride always keeps the steps it was ridden with.

`template_json` of a custom workout is a copy of the template it was made from (CUST-2), in the format of a planned workout without a day. It gives the instructions, paces, drills and test values. For an indoor ride the steps are only in `workout_json`.

## 4. Phase 2: server

### Tables

This is the full list. Create a table only in the phase that first uses it: the plan and review groups come in Phases 3-5.

| Group | Tables |
|---|---|
| Profile | `user_stat`, `race`, `training_week`, `goal`, `test_result` |
| Plan | `plan_version`, `planned_workout`, `plan_change`, `series`, `library_version` |
| Log | `completed_workout`, `custom_workout`, `ride_sample_blob`, `workout_event`, `exercise`, `body_weight`, `sleep_score`, `training_readiness`, `weight_phase`, `injury_illness`, `injury_check`, `equipment` |
| Review | `strength_break`, `weekly_adjustment`, `weekly_review`, `monthly_review` |
| System | `server_state`, `device`, `applied_mutation`, `change_log`, `record_revision`, `conflict` |

Important constraints:

- `completed_workout.planned_workout_id` is optional, and a completed workout stores a **copy** of what was planned. A later plan change therefore cannot alter it (SYS-5).
- Every edit to a log record adds a `record_revision`. Nothing is overwritten without a trace.
- Recorded ride samples never change, and no workout is ever erased. Answers can be corrected (LOG-3), and every earlier version is kept. When I delete a workout (LOG-9), it is only marked as deleted: devices stop showing and counting it, and the export says so.
- A workout logged by hand has a local date and a duration, but no time of day. A recorded ride has its times and, from version 3 of the app database, also the local date.
- `custom_workout` holds what I add for one day (CUST-1 to CUST-7). A log made for it points to it with `plan_id` and has its own copy in `plan_json`. `distance_m` is set for a swim or run that I entered by distance. One whose day passed without a log is treated as gone by every device; the server needs no job for that.
- The sets of a strength workout are one field, `sets_json`, of `completed_workout`, with a copy of each exercise and its target. So a workout never arrives without its sets. The export writes them to `strength_sets.csv`, one row for each set.
- An `exercise` holds its current target and its place in each of my three workouts. Without a place it is only a substitute, or no longer done.
- `exercise.step` is how much it changes at a time, in its own unit (STR-10). Null is the default of its kind, and 0 is never.
- Permanent exercise changes don't use the outbox (STR-2). The app syncs, pushes the change directly and pulls it back; if that fails, nothing changed on the device. An exercise typed in for one workout is an ordinary record and works offline.
- `body_weight`, `sleep_score` and `training_readiness` can have two records for a day, one from each device. The one with the later ID counts.
- A `user_stat` is one value from one day on (UI-9), with `name` saying which. Its name also says the unit, except for a weight, which keeps the unit it was entered in. The newest day applies, and the later entry of a day. A new value is a new record, so older ones stay. FTP, paces and the four limits for the time I can train are here too, without tables of their own. Only those limits may be zero.
- The stats `units` (`us`, `metric`) and `pool` (`25yd`, `25m`, `50m`) decide what is shown (UI-15). Everything is stored in meters, seconds, and paces per mile and per 100 yards, whatever they say. `units.py` and `TextUnits.kt` write the texts of reviews and plans in them; `Shown.kt` holds them for the screens. A swim is planned in yards and turned into whole lengths at the very end (P58), so the training is the same in both.
- `weight_phase` holds the weekly change without a sign; `kind` says the direction. Only the app checks for overlaps and for a cut too close to an A race (WT-6).
- A `race` has a priority, and its distances and bike climb stay blank until I know them. A season ends on the day of its A race; the app allows one coming A race at a time (CAL-16). After the race it also holds the five times (RACE-1), or `not_started` if I was not at the start, which skips the recovery (CAL-17). The five `last_...` user stats are no longer shown, but stay stored.
- `training_week` is no longer used. The table stays, because app versions before 0.7 may still send one.
- `injury_illness` also holds travel (LOG-4). `kind` says which it is. The `end_date` of an illness is the day I was well again. An injury has none: it is over once its ratings were low for a week (PAIN-4). `cleared_on` and `not_cleared_on` are my answers to whether I am cleared to train hard.
- An `injury_check` is the rating of one injury on one day. If a day has two, from two devices, the one with the later ID counts.
- Breaks are not stored. They follow from the plan and the logs each time, so a workout logged late corrects them. Only the weights a break made lighter are kept, in `strength_break`, with the weights before (STR-9).
- A ride cut short for injury keeps the stored reason `pain`, because rides from before server 0.4.0 have it. The app shows "Injury".
- A `plan_version` is one whole plan, with its rows in `planned_workout`. It is never changed or deleted. The newest approved one applies from its `first_day`; days before that belong to the plan of that time (SYS-5).
- `library_version` holds each set of rules, workouts and drills that was in use, complete. Every generated workout and adjustment stores the ID of its set and, for a workout, the ID of the library item.
- A `weekly_review` is one Monday, with the facts it was decided from in `facts_json`. Its rows in `weekly_adjustment` are the changes, also those the page doesn't show (REV-4): a strength increase is `applied`, everything else is `waiting` until I answer. When Monday is over, a waiting change becomes `automatic` if it makes the week easier, or else `not_applied`. A new FTP or easy run pace (`stat`) always becomes `not_applied`; once approved, `stat_id` is the user stat it made.
- Exercises that the review changes get a `record_revision` like any other change, from a `device` with the role `server`. No token fits it, and `GET /devices` leaves it out.
- An `equipment` is a shoe, a chain, tires or brakes (GEAR-1). `start_m` is its wear when I entered it, and `checked_m` its wear when I last said that it is still good. The wear itself is never stored: it follows from `completed_workout.shoe_id`, the distances and the power of indoor rides. Deleting one also erases its fields in `record_revision`, which no other record allows. `weekly_review.equipment_json` holds the checks of a week with my answers.
- Ride samples are stored as one compressed blob per ride, plus summary columns.

### API

All routes are under `/api/v1` and use JSON. All but `/health`, `/certificate`, `/login` and `/enroll` need a device token. Routes under `/ride` are only for ride-only devices, and all others only for full ones. A test goes through every route, so a new one fails until it belongs to a role.

| Route | Purpose |
|---|---|
| `GET /health` | Version, database check, and whether the newest backup is `ok`, `late` or missing (`none`) |
| `GET /certificate` | The proxy's public root certificate (PEM), if `OPEKA_ROOT_CERTIFICATE` is set. For the first connection of a device (SYS-22) |
| `POST /login` | Password → token of a full device; rate limited |
| `POST /devices/code` | A code to enroll a ride-only device (SYS-19) |
| `POST /enroll` | Code → token of a ride-only device. The device sends its earlier token along, which ends with it |
| `POST /backup` | Make a verified backup now, before a device removes old data (SYS-20) |
| `GET /devices` | List devices, also revoked ones |
| `DELETE /devices/{id}` | Revoke a device |
| `POST /sync/push` | Send queued changes |
| `GET /sync/pull?cursor=` | Get changes since the cursor |
| `PUT /rides/{id}/samples` | Upload compressed samples with a SHA-256 checksum |
| `GET /rides/{id}/samples` | Download them, for the ride graph on the other device |
| `GET /conflicts`, `POST /conflicts/{id}/resolve` | Show and settle conflicts |
| `GET /estimate` | The race estimate, calculated anew each time. The app asks after each sync and keeps the last answer to show offline |
| `GET /export` | Everything as CSV in a zip. The same as the `export` command, which only reads and runs beside the server |
| `GET /plan` | The whole plan, written out for the app: steps, effort, instructions and drills. The answer has an `ETag`; if the app sends the same one, the answer is an empty 304 |
| `GET /reviews` | Every weekly review, newest first, with only the changes that ask me, notable workouts, a stall, the weight trend and moved race targets |
| `POST /reviews/{id}/stall` | What may explain a stall, or null to take it back (PROG-6) |
| `GET /equipment` | The miles of each shoe, the chain and the tires today (GEAR-3) |
| `POST /reviews/{id}/equipment` | `good`, `replaced` or `discarded` for one part (GEAR-6). The answer is every review. 409 if it was answered already or the week is over |
| `GET /monthly-reviews` | Every monthly review, newest first (REV-9) |
| `POST /reviews/{id}/answers` | `approve`, `reject` or `none` (takes an answer back) for any number of changes, all or none. The answer is every review. 409 if Monday is over or the review changed; after Monday, `reject` still undoes what applied without my answer, until the week ends |

For ride-only devices (SYS-18):

| Route | Purpose |
|---|---|
| `GET /ride/upcoming` | The indoor rides of today and the next 14 days, with my changes applied, and FTP |
| `PUT /ride/rides/{id}` | The whole ride with RPE and heart rates. Sent again as often as needed. The answer has the checksum of the stored samples and whether a verified backup has everything |
| `PUT /ride/rides/{id}/samples` | As above, for rides from a ride-only device |

- The server adds the copy of what was planned (`plan_json`), which such a device never gets in full.
- Recorded facts must be the same each time. Answers only fill in what is empty, so they never replace one from the Pixel and never cause a conflict.
- For any ride that a full device recorded, the answer is the same as for different facts, so it reveals nothing.
- `reason_needed` is set for a ride that stopped early or has an unusual RPE. The Pixel clears it with the answer.

### What a push contains

Each outbox entry has a `mutation_id`, `type`, `record_id`, `action`, `base_revision` and `fields`:

- `put` is the whole record as the device has it: new, or sent again after a restore. A recorded ride also has its `events`. Fields that only match what the device had pulled count as unchanged.
- `edit` holds only the fields I changed. Null means blank; a field that is left out is not mentioned.
- `base_revision` is the newest revision the device had **pulled** when the change was made, even if it has queued other changes since. It is null for a record it never pulled. The server knows which later revisions came from the same device.

The answer for each entry is `applied`, with any new conflicts, or `rejected` with a reason. After `rejected` nothing was saved and the device keeps the entry. One bad entry does not hold up the others.

A pull returns each changed record once, as it is now, and the conflicts, open or settled.

Samples are a gzipped CSV with the columns of the app's `samples.csv`. The checksum, in the `X-Content-SHA256` header, is of the CSV before compression, because the gzip file may differ between app versions. The same samples may be sent again; different ones for the same ride are refused. Requests are limited to 8 MB.

## 5. Sync

1. Every local change writes the record and an **outbox** entry in one transaction. Each entry has its own `mutation_id` and the `base_revision` it was made from.
2. WorkManager syncs after a change, when the network returns, when the app opens and every 6 hours†. If the server can't be reached, it tries again after 10 minutes†, then at growing intervals. Syncing waits while a ride is open.
3. Push first. The server handles each mutation in a transaction and stores its result under `mutation_id`. A repeat returns the stored result and does nothing else (SYS-4).
4. The app removes an outbox entry only after the server confirms it.
5. Pull next, page by page, saving the cursor with each page.
6. Upload ride samples last. The local copy stays until the checksum matches.

### Conflicts

| Case | Result |
|---|---|
| Same record edited from the same base on two devices, different fields | Merge |
| Same field, different values | Keep both; create a `conflict` for me to settle; show the server's value until then |
| One device deletes, the other edits | Conflict; the record stays |
| Workout logged offline while its plan changed | Keep the log and its planned copy; apply the new plan to workouts not yet done |
| Planned workout deleted while completed offline | Keep the completed workout as unplanned |
| Device's plan is old | Server plan replaces the cached future plan only |

Deletes are markers, not removals.

- Revisions have unique IDs, not numbers. After a restore, a number could mean two different versions.
- A deletion (LOG-9) can't be undone by a device: `deleted: false` in a push is only an old copy and is ignored. If another device changed the record without knowing of the deletion, the record is shown again until I decide.
- After a restore, a device that knew of a deletion repeats it without a conflict.
- If the server doesn't know the `base_revision`, it fills in answers that were always blank and accepts a new value for one the same device set last. Otherwise it keeps both and creates a conflict.
- Several offline edits on one device never conflict with each other. A later one replaces that device's open conflict for the same field.
- To settle a conflict, the app sends which value to keep and the revision that was on the screen. If the record changed since, I must choose again.

### Changes to the plan

- `plan_change` has one record for each planned workout that I moved or removed. Its ID is the ID of that workout, or of the whole brick, so two devices change the same record and a clash shows as a conflict (SYS-6). To undo, `removed` becomes false: the record itself is never deleted.
- The app applies the changes when it shows the plan. The planner doesn't know them. If a new plan has another workout in that place (same day, sport and number), the change applies to it. If it has none, the change does nothing.
- The warnings are made in the app (`PlanChange.kt`), so they work offline. `hard` and `long_run` come from the server, and so does `weeks`: for each week of the newest plan the most hard workouts, and why a test doesn't belong there.
- Adding to a later day and editing use `custom_workout`.
- `place` in a `plan_change` is my own order in a day (CAL-4). A workout I added has no planned one, so its place is in a record whose ID follows from its own.
- A `series` is a change for every week (CAL-31): `add` a workout, or `change` or `remove` all of one sport on one weekday. `local_date` is the first day, `custom_json` the workout, and `conflicts` what happens on days that have one (`add`, `replace` or `skip`). The server only stores it. If all of them only move, `custom_json` of a `change` is `{"moved_to": day, "part": part}` instead: the day of the first one, and the others move by as many days. Versions before 1.2.0 leave such a series alone.
- The app turns a series into ordinary `custom_workout` and `plan_change` records (`WeeklySeries.kt`), and does so again whenever the plan gets a new week. Their IDs follow from the series and the day, so two devices make the same record. One that I deleted or changed myself stays that way. Never while a ride is open.
- `share` in `weeks` says how long such a workout is in that week, in percent: null is a normal week, and 0 is none, as in the week of an A race. The values are in `library/rules.yaml`.

### Tests

- The server sends the values that a result needs in `test_values`, so the app has none of its own. They are also in the copy that the log keeps.
- The ride records the events `test_start` and `test_end`. The new FTP comes from the best minute between them.
- Accepted results are user stats: `ftp`, `threshold_run_pace_s_per_mi`, `threshold_hr_run` and `threshold_swim_pace_s_per_100yd`. What I typed is in the notes of the log. The race estimate prefers the tested paces.

### The plan in the app

- After each sync the app asks for `/plan` and keeps the last answer in `season_plan`, whole, to show offline. It never calculates or changes it. Watts come from its % of FTP and my FTP in the app.
- The server puts the plan together from all its versions: each day comes from the plan of its time, so missed workouts stay as they were.
- A workout's ID is a UUIDv5 of its day, its sport and which one of that day it is. So it stays the same when a new plan is made, and a workout that is done never comes back. A log keeps the ID in `plan_id` and a full copy in `plan_json`.
- `/plan` also has `templates`: every library workout except bricks, as in CUST-2, with the ID of the library and no day. A ride that may be outdoors is there twice. The values come from the planner's own code (`Filler`), so a template never leaves the range of the library.
- A brick is sent as a ride and a run with the same `brick`. Each part has its own log and rating. Both use the length of the whole brick for the expected RPE.
- A custom workout with `replaces_id` hides that planned workout for the day. If nothing was logged by midnight, the planned one is back, as missed.
- Drills take turns within the stage the plan has reached. A run has all drills of its stage.
- For the graph only, drills, strides and floating are drawn at RPE 2 to 5, because the library gives them no RPE.

### After a restore

A restored database lacks whatever was synced after that backup, but the devices think it was delivered. So:

1. The database holds a `server_id`. Every restore gives it a new one.
2. The server returns the ID with every push and pull.
3. When the ID differs from the one a device last saw, the device queues all synced records and ride samples again and pulls from the start. That includes records from another device, in case that device is gone.
4. Records keep their IDs, so what the server already has is not duplicated (SYS-4).

A ride-only device sends what it still has. What it removed was in a verified backup, and the Pixel sends its own copy too. If the restored backup is from before the tablet was enrolled, enroll it again.

### Phase 2 logging limits

- With no plan yet, every workout is a custom one (CUST-1 to CUST-7), so none can be logged for a past day. The templates come with the plan.
- The prompts for unusual RPE (LOG-7, LOG-8) cover indoor rides only, using RPE-1 to RPE-5. Other sports follow in Phase 3.
- Strength sets and exercises are logged. Weight changes (STR-3, STR-4) and the skipped-exercise flag (STR-16) come in Phase 4.
- There is no import of earlier workouts. Rides recorded on a device before its first connection are always kept. The app asks once whether to upload them. Declining is final: they stay on that device and are never offered again, not even after a new login or a restore. Every later ride syncs without asking.
- This version of the app skips records it can't show, such as workouts entered by hand. The version that adds them must reset the cursor to 0 in its migration, to pull them.

## 6. Security

- Reach the server only on the home network or through a VPN into it. Never forward a port to it.
- I enter the server's address at login or enrollment (SYS-22). The app accepts only HTTPS and only a name with an optional port. A new address needs a new login, and a token is only ever sent to the server it came from.
- Certificates that Android trusts, such as those of Let's Encrypt, work at once. Certificates installed on the device are never trusted.
- For a proxy with its own certificate authority, such as Caddy's `tls internal`, the app asks once for the root certificate: the last one the server shows, or `GET /certificate`, because Caddy shows only its intermediate one, which changes every few days. The app checks that the server's own certificate comes from it and shows the SHA-256 fingerprint. That first connection is not protected, so it carries nothing of mine. After I confirm, `RootCertificate.kt` trusts only this root, for this address, and Android still checks the name. Never disable certificate checks anywhere else, and never give the server `root.key`.
- The root certificate of the first server, `brickyard.home.arpa`, is bundled and trusted only for that name, so devices that use it need no confirmation. `.github/caddy-root.sha256` holds its fingerprint, and CI fails 180 days before it ends. If that Caddy gets a new root, release the app with it first, or enter the address again on each device and confirm the new fingerprint.
- A token has the role `full` or `ride` (SYS-18). Anything else is refused. Tokens from before server 0.20.0 are full, because they came from my password.
- An enrollment code is kept only in memory: a restart ends it, and it is in no backup.
- After 5 wrong passwords, logins wait 1 minute†, doubling up to 15†. The limit counts all logins together, because behind Caddy they share one address. Devices that are logged in keep working.
- A restore also brings back the device list, so a device revoked since that backup works again. `docs/operations.md` says to check it.
- The password is hashed with Argon2id. Device tokens are random, stored hashed on the server and encrypted with an Android Keystore key in the app.
- Do not log tokens, passwords, notes, weight or injury details. ntfy messages say only that something succeeded or failed.
- **At rest, NAS:** personal data exists only under `/srv/opeka`. Nothing personal goes in the image, `.env`, container logs or the VM's own disk. Use memory (`tmpfs`) for `/tmp`, and SQLite `temp_store=MEMORY`.
- **At rest, devices:** app-private storage, protected by Android's file encryption. Set `allowBackup="false"` and exclude everything in the data extraction rules, including device transfer.
- **Backup file (SYS-23):** `BackupCrypt.kt` compresses the database and encrypts it with AES-256-GCM in parts of 1 MiB. The key comes from the password with PBKDF2-HMAC-SHA256 (600,000 rounds, a new salt for each file). Parts can't be changed, moved or cut off unnoticed. A restored database is checked in a file of its own and takes the place of the empty one at the next start; if something was logged in between, it is dropped instead.
- **In transit:** HTTPS only.
- The container runs as non-root user 10080 with a read-only filesystem except `/data`, `/backups` and a `tmpfs` at `/tmp`.

### Ride-only device

- The file `ride-only.db` makes a device ride-only. It holds only upcoming rides, the FTP and rides the server doesn't have in a backup yet. The server enforces the role in any case.
- Before the switch (`RideOnlySwitch`) the app syncs, asks the server for every record again, compares each one and the checksum of each ride's samples with its own, and makes a backup. Unfinished, unsent, refused, declined or different data stops it. Then it asks me. The old database is deleted at the next start, after the server accepted the code.
- `RideOnlySync` removes a ride only if the record was accepted, the checksum is the same, a verified backup has both, and the ride ended over an hour ago, so the finish screen can't lose its ride. A refusal (404, 409, 413 or 422) never counts as delivered.
- Only `RideOnlyDao` can erase a ride. The DAOs of a full device have no way to do it.
- The window has `FLAG_SECURE`, and is excluded from autofill and content capture. Dialogs take the flag over; ride mode has none. Numbers are entered on `NumberPad`, never on the keyboard, which is another app. What is entered is marked as sensitive for accessibility services.
- These protect against other apps, not against someone who has the unlocked tablet or controls Android itself.

### What the released app may do

`.github/scripts/check-release.py` compares the release with this list in CI and before each release.

| Permission | Why |
|---|---|
| `BLUETOOTH_SCAN` (never for location), `BLUETOOTH_CONNECT` | Find and control the trainer |
| `INTERNET` | Sync with the server |
| `ACCESS_NETWORK_STATE` | Sync when the network returns |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | Keep a ride going when the screen is off or another app is open |
| `POST_NOTIFICATIONS` | The notification that Android requires for that service, and the reminders of workouts (UI-19) |
| `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` | WorkManager: finish a sync, and continue after a restart. The reminders are set again after a restart |
| `USE_EXACT_ALARM` | The reminders at 8:00 and 18:00 (UI-19). Without it, Android may be up to an hour late. Android grants it without asking |
| `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | Added by AndroidX. It keeps the app's own receivers closed to other apps |

Exported: `MainActivity`, so that the launcher can open it, and WorkManager's `SystemJobService`, which only Android can start (`BIND_JOB_SERVICE`). The receiver of the reminders is not exported: only the app's own alarm and Android reach it. No deep links, file providers or widgets.

The manifest turns off the usage statistics and the address checks (Safe Browsing) of Android's web view, which the 3D view uses. The script checks both, and that the 3D view is in the app.

`.github/release-dependencies.txt` lists every library in the release with its version:

| Libraries | Why |
|---|---|
| `androidx.compose`, `material3`, `activity`, `lifecycle`, `savedstate`, `navigationevent`, `window`, `graphics`, `autofill`, `emoji2`, `customview`, `interpolator`, `profileinstaller` | The screens. Only Compose and Activity are used directly; they bring the rest |
| `androidx.room`, `room3`, `sqlite` | The database |
| `androidx.datastore`, `okio` | Settings |
| `androidx.webkit` | The 3D view: bundled files and messages (section 10) |
| `androidx.work`, `startup`, `concurrent`, `guava` (only `listenablefuture`) | Sync in the background |
| `io.ktor`, `slf4j` (without a backend, so it logs nothing) | HTTPS to the server |
| `kotlinx` coroutines and serialization, `kotlin`, `jspecify`, `annotations`, `androidx.core`, `annotation`, `arch.core`, `collection`, `tracing`, `versionedparcelable` | The language and the basis of the above |

## 7. Deployment (Phase 2)

Opeka follows the same conventions as the other stacks on the NAS.

| Item | Value |
|---|---|
| Hostname | `brickyard.home.arpa`: Caddy entry plus a DNS entry on the home network for `192.0.2.10` |
| Stack | `/opt/opeka`; code and settings only |
| Container | Service `server`, so its full name is `opeka-server-1`; port 8000 on the external network `proxy`; no published port |
| Live database | `/srv/opeka/data` → `/data` (`opeka.db`) |
| Backups | `/srv/opeka/backups` → `/backups` |
| Settings | `/opt/opeka/.env`, not in git; no personal data |
| User | 10080, which owns both data folders |

`compose.yaml` is at the repository root. It has a health check and `restart: unless-stopped`. The long mount form is used, so Docker never creates a missing folder on the unencrypted system disk:

```yaml
volumes:
  - type: bind
    source: /srv/opeka/data
    target: /data
    bind: {create_host_path: false}
  - type: bind
    source: /srv/opeka/backups
    target: /backups
    bind: {create_host_path: false}
  - type: bind
    source: ./library
    target: /library
    read_only: true
    bind: {create_host_path: false}
```

### Storage checks at startup

1. `/data/.opeka-storage` and `/backups/.opeka-storage` must both exist. If either is missing, exit with "Encrypted storage is not available" and write nothing.
2. Take the server lock (`/data/.opeka-server.lock`) and keep it while running. If another process holds it, exit.
3. If `opeka.db` is missing, exit. Only the separate `init` command (`docker compose run --rm server init`) may create a database, and it refuses to replace one.
4. Set `journal_mode=DELETE` and `synchronous=FULL` on every connection, read both back, and exit if either differs.
5. Repeat check 1 before every backup.

The markers prove that the right folder is mounted, not that it is encrypted. Encryption itself is checked on the virtual machine host (see `setup.md`).

### Loading the library

At every start, after the database is open, the server reads `library/` (LIB-6):

1. All files are checked as one set: fields, ranges, zones, and references between files. A draft, a rule still marked `proposed` or an unknown field makes the whole set invalid.
2. A file whose content changed must have a new version. A changed comment doesn't count.
3. A valid set that differs from the one in use is stored in `library_version` and used from then on. No set is ever deleted.
4. An invalid set is not stored. The last good one stays in use, the log lists every problem, an alert is sent, and `/api/v1/health` shows `"library":"rejected"`. The server still starts, because logging and sync don't need the library.

`python -m opeka check-library` checks the files without loading them.

### Making the plan

The server plans at every start, soon after midnight, and after each sync that changes a record it depends on, and only if a value the plan depends on is different. A new day alone makes no new plan.

- A new plan replaces only today and later. The build-up is counted from the day the season's plan began, so changing a value never starts it over.
- The first start saves the stat `settling_in`: the sports whose value I don't know (`none`, or `swim`, `bike` and `run` in this order, separated by spaces), on the day of the first start. With it, the plan begins that day (`opening`, CAL-25), and those sports start carefully (`settling`, CAL-26, `settling.py` and `Settling.kt`). The stat `settling_kept` has the ID of a logged workout whose change I took back. `settled` in the season says which next workouts changed and why. An existing user has none of these, and their plan is the same as before.
- Without it, the first plan begins on the next Monday, from the workouts logged in the week before it (CAL-12). Until then every log updates it.
- Until the A race or what I train for, the four limits for the time to train are entered, and one swim, ride or run is logged that week or I answered how I trained (CAL-24), there is no plan. A beginner needs neither. The `plan` command lists what is missing; the log only says that something is, because logs must not hold personal values.
- If new library files would change a workout, the new plan is `proposed` and the old one stays in use, with its old library, until `plan --approve` (LIB-7). If they change no workout, they apply at once.
- If planning fails, sync and logging go on, and the last plan stays.
- The planner has a number, `PLANNER` in `plans.py`. Raise it when a change to the code would plan otherwise: the next start then makes a new plan for today and later.
- The plan always reaches 52 weeks ahead, and each finished week adds one (CAL-28). After an A race come the recovery (CAL-17, CAL-18) and the next season (`year.py`): to the next A race, or for the same distance without a date.
- The level can go up by itself (CAL-30, `levels.py` and `LevelPath.kt`). That is the user stat `level_up` beside a new `level`, both dated that Monday. Undo writes the level before, and the months count from then on.
- These rules only hold for a library that has them, so a plan stays as it was until I approve the new one (LIB-7).
- My level, what I train for without an A race, and winter are user stats with a fixed set of texts (CAL-19, CAL-20, BIKE-4). `shape.py` changes the approved rules to match, and the planner stays the same. The goal is saved with the plan's input, but left out if it is the first one there was (a 70.3 at the intermediate level), so those plans don't change.
- Another level, distance or kind of goal starts a new plan on the next Monday, once a workout is logged that week. It uses the newest library without asking, because I asked for the change. A plan without a race day has its last day in `a_race_date`.
- The phone sends its time zone as the user stat `time_zone` when it changes (CAL-22), only to a server of version 0.28 or newer. It decides when a day begins, also for backups. `OPEKA_TIMEZONE` counts until then.

### Making the weekly review

The review of a week is made soon after midnight as Monday begins, and again after each sync until Monday is over (REV-1). `reviews.py` decides, `review_api.py` shows it and takes my answers.

- It compares every swim, ride and run with its expected RPE, by sport and zone (P37), counts the warning signs (P34) and judges each strength exercise (P36).
- Only what I approved, or what applied without my answer, becomes an `Adjustment` of the planner. The plan is then made again from the start of the season with all of them, so every limit still holds.
- A change is offered only if the plan would differ with it. If ADJ-1 or ADJ-2 leaves no room for a larger step, there is none.
- What a review decides ignores its own answers. Otherwise an approved recovery week would remove the reason for itself.
- The last week that built up is judged. The week before a recovery week is therefore judged after it.
- After Monday nothing moves, except that a workout logged late can still raise a weight (STR-14).
- An exercise I changed myself after the review keeps my value.
- `fitness.py` calculates a new FTP (P39), the heart rate comparison (P38) and every FTP increase of the season. The planner restarts the hard rides from those increases (FTP-4, FTP-5), also after a test.
- An approved FTP or pace is saved as a normal user stat dated that Monday, and Undo marks it as deleted. If I entered another value since, mine stays. An FTP from a review doesn't move the next test.
- The first review waits for a Monday, so nothing applies without a day to answer.
- Every 4 weeks and after a test, it compares what an hour of each sport saves and can offer to move time (TIME-5, P35). Under 60% of the planned time in 2 normal weeks, it offers to restart from what I did instead of anything else (P42).

### Stalls, weight, race targets and months

`progress.py` calculates them, `logged.py` reads the workouts for all reviews, and `monthly.py` makes the monthly review. None of them changes a workout.

- **Notable workouts and stalls** are part of the facts of a review. What I said about a stall is in `stall_json`, and the badge never waits for it.
- **A stall** compares normal weeks only, so the first one is possible after 6 of them.
- **A weight phase** is offered like a new FTP: only my answer starts it. It ends the phase of today the day before, and Undo restores that one. A no is respected for 4 weeks. Without an entered weekly change, a gain may be anything from 0 to its limit.
- **A race target** moves in the review after the FTP or pace behind it changed. The new target is a normal user stat with the status `applied`, so the pool swim pace follows it and the history stays. A target I enter later counts from then on.
- **The strength score** exists twice, in `StrengthScore.kt` for the chart and in `progress.py` for the reviews. Change both together.
- **A monthly review** is made with the first sync or daily update after a planned recovery week, right after the weekly review, and once more after the A race. After 7 days it stays as it is. If the A race moves and the recovery weeks with it, no second review is made within 2 weeks of an earlier one.
- Its key is the Monday it was made for. Reviews from before server 0.26 have a month as their key, and the app shows them as they were.
- The server compares and counts. The app adds the planned and completed load from its own logs and plan, so it is the same as in Analytics.
- The 4 and 12 weeks are the user stats `review_weeks_short` and `review_weeks_long`, set in Settings. They sync like the others and apply from the day they are set.

### Injuries and breaks

- `absence.py` reads them from the logs, `health.py` turns them into spans and stages without a database, and the planner follows those. A new plan is made right away, because these rules don't wait for Monday (PAIN-1).
- A span holds hard workouts, increases or tests of one sport until a day. While an injury or illness is open, that day is the end of next week and moves on every Monday.
- An open break counts as if I train today, so the plan always shows the way back. A single missed workout within 5 days is no break. A workout I removed was not missed, and one I replaced was.
- With an injury and a break at once, the more careful one decides, because both hold.
- After a break of more than 28 days, hard rides or runs wait for a new test, in the first week that suits one. If none is left before the race, they don't wait.
- A workout that differs for one of these reasons says so in `note`.
- The app asks its questions by itself, so they work offline. `data/Health.kt` follows the same rules, with the limits that `GET /plan` sends.

### Planning in the app

Without a server the app does the same (SYS-24). `core/planning` is the planner and the reviews in Kotlin, without Android classes, and `server/src/opeka` stays the reference. Change both together.

| Kotlin | Python |
|---|---|
| `Planner.kt`, `Filler.kt`, `Shape.kt`, `Health.kt` | `planner.py`, `shape.py`, `health.py` |
| `Coach.kt` with its `Book`, `Plans.kt`, `SeasonText.kt` | `plans.py`, `planned.py`, `season.py` |
| `Judge.kt`, `StrengthRules.kt`, `Reviews.kt`, `Fitness.kt`, `Absence.kt` | `reviews.py`, `review_api.py`, `strength.py`, `fitness.py`, `absence.py` |
| `Progress.kt`, `Monthly.kt`, `Estimate.kt`, `Garage.kt` | `progress.py`, `monthly.py`, `estimate.py`, `equipment.py` |
| `LevelPath.kt` | `levels.py` |

- **The values** exist once, in `library/`. `library.json` in the app is a copy of it that `test_app_copy.py` writes and checks.
- **The same answers:** the server's tests write what it plans for many athletes (`test_app_copy.py`) and record whole seasons with every request and answer (`test_app_stories.py`). `PlannerTest` and `CoachTest` in the app have to reach the same. If the server changes, write them again with `OPEKA_WRITE_APP_COPY=1`, then change the Kotlin code until its tests pass.
- `OwnPlanner` in the app reads my records, lets the `Coach` work outside of any transaction, and saves everything in one step, only if no record changed meanwhile. Otherwise it starts again. It never runs during a ride, and never once `sync_state` has a row.
- It runs at the start of the app, after every change, on a new day and after a ride. `PlanWorker` does it in the background, so a week that I don't open the app is reviewed too. If it fails, the last plan stays, the log goes on, and Home says so.
- Table `own_part` holds what was decided, in small parts: each plan, review, month and break, and the library that a plan was made with. `own_shown` holds what the screens show, with the names of the server's answers, so they read both. The plan is in `season_plan` with a blank tag, so the first one from a server replaces it.
- What a review changes in an exercise, a value or a part is an ordinary change of my log: it has a history and is queued for a later server.
- A later version has to read what an earlier one saved. New fields need default values. `NewRulesTest` reads a state that version 0.5.0 saved; never write that file again.
- New rules, or a raised `Coach.PLANNER`, work as on the server. The changes wait on Home instead of in the `plan` command.

### File system

The storage may reach a virtual machine through virtiofs.

- Never use WAL. It needs shared memory between processes, which virtiofs may not provide.
- Run one server process. `init` and `restore` take the same server lock, so they refuse to run beside the server.
- With `cache=always`, the VM may not notice a change made on the virtual machine host. **Only the VM may write to the Opeka folders, never the host**, also during a restore or when fetching backups from the off-site copy.
- Unlock the storage before starting the VM. Whether a VM that is already running sees storage unlocked later is **not tested**.
- Locks may not reach beyond the VM. Only this VM may open the live database: never the virtual machine host, another VM or a file share.
- A power cut is not tested. The UPS shuts the VM down safely when its battery runs low; verified backups and the devices' own copies cover the rest.

### The `init` command

In this order, stopping at the first failure:

1. Check both markers.
2. Take the server lock.
3. Refuse if `opeka.db` or a journal belonging to it exists.
4. Test `/data` with a temporary database: write, close, reopen and compare, run an integrity check, and confirm that a **separate process** is locked out during a write. SQLite tracks locks itself within one process, so a second connection there would prove nothing about the storage. Remove the temporary files afterwards.
5. Ask for the password, at least 12 characters†, and store only its Argon2id hash.
6. Create the database under a temporary name, check it, then rename it to `opeka.db`.

### Backups

- Daily at 2:00 AM, in the time zone of my phone (CAL-22), or of `OPEKA_TIMEZONE` until it sent one: SQLite online backup, then an integrity check on the copy. Never copy the live file directly. On the night clocks go forward, 2:00 AM doesn't exist and the backup runs at 3:00 AM.
- Write to a temporary name and rename only after the check passes. Only a renamed file counts as a backup.
- If a backup fails, try again after 10 and 20 minutes†, so all tries come before the off-site copy. If the third fails, send an alert and wait for the next night.
- If no backup was verified in the last 24 hours, make one at startup. A backup is late after 26 hours: two nights can be 25 hours apart when clocks go back.
- Keep 14 daily, 8 weekly and 12 monthly copies†. Never delete the newest verified one.
- Copy the storage off-site every night after 2:30 AM, encrypted before upload, and the `backups` folder to an encrypted offline drive every week (SYS-11, SYS-13).
- An off-site copy includes the live database, which may be caught halfway through a write. **Never restore from it.** Restore only from a verified file in `/backups`. If the NAS is lost, fetch the `backups` folder from the off-site copy first, then restore a file from it as usual.
- Report failed or missed backups to ntfy, without personal details. A stopped server can't send alerts, so an uptime monitor watches it from outside: a keyword monitor on `/api/v1/health` that expects `"backup":"ok"`.
- A late backup keeps the status at 200, because Docker's health check uses the same route and must not fail over it. Only an unusable database or missing storage returns 503.
- Migrations run at startup after an automatic verified backup. If a migration fails, the server does not start.

### Restore

`docker compose run --rm server restore FILE`, with the server stopped:

1. Check both markers and take the server lock.
2. Accept only a file in `/backups`, and check it again.
3. Copy it into `/data` under a temporary name, give it a new `server_id` and check it.
4. Move the current database **and its journal** into a new folder, `/data/before-restore-TIME`. Never delete them. SQLite needs the journal to undo an unfinished write.
5. Rename the copy to `opeka.db`.

If it is interrupted, the server refuses to start without a database, and running the same command again finishes the restore. Without a file name, `restore` lists the backups.

Two more commands run the same way: `set-password` replaces a lost password (server stopped), and `test-alert` sends a test message through ntfy. `docs/operations.md` has the step-by-step instructions, and `.github/scripts/test-container.sh` runs them in CI on the real `compose.yaml`.

## 8. Releases

Private repository, released through GitHub Actions.

| Workflow | Runs on | Does |
|---|---|---|
| `ci.yml` | Every push, only the parts that differ from `main` | Tests, lint, debug build, what the release may do (SYS-22) |
| `device.yml` | A push that changes the 3D view or the ride | The 3D view on an emulator |
| `release.yml` | Tag `vX.Y.Z` | Tests, what the release may do, signed release APK, GitHub Release with `opeka-vX.Y.Z.apk` |

- GitHub counts the minutes of every job. After a merge, `main` is not checked again if it is exactly what a pull request brought in and that passed (`.github/scripts/what-to-check.sh`). The release always runs all of its own checks.
- Repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`. The key uses the same password as the keystore.
- `versionName` is the tag without `v`. `versionCode` = major × 10000 + minor × 100 + patch, so minor and patch stop at 99.
- The tag must be on `main`.
- Two jobs: one tests and builds without any secrets, the other only signs and publishes. The build tools and dependencies never see the key.
- CI fails if a key file is ever committed.
- Attach exactly one APK, so Obtainium never has to choose.
- Fail the release if the APK's certificate does not match the repository variable `SIGNING_CERT_SHA256`. A different key would force an uninstall, which deletes unsynced data.
- The server must support the previous app version as well as the current one, because devices update at different times.

## 9. Testing

| Level | What |
|---|---|
| Unit | Ride engine with a fake clock, FTMS bytes, TargetGuard, repeats and ramps |
| Fake trainer | Drops, late and missing data, rejected commands, cadence collapse |
| Database | Every migration from every released version |
| Sync | Repeated pushes, lost responses, all conflict cases; the app's sync code against the real server (`.github/scripts/test-sync.sh`) |
| Emulator, on GitHub | The real 3D view starts, crashes during a ride and loses no sample. Not how smooth it is: the emulator has no graphics chip, so only a pause of 10 seconds or more fails |
| Real device | Checklist in `trainer.md` section 9. After a change to the 3D view, the ride engine or Bluetooth: a ride in 3D on the tablet with a simulated trainer, in which no two samples are 3 seconds or more apart |

## 10. Phase 6: virtual ride view

Stages 1 to 4 are built: the road, a browser preview, the view in the app, all 8 worlds, and automatic detail reduction. Of Stage 5, rain and snow are built, and a 15-minute ride on the tablet, extended to 90, replaced the final 90-minute test. The rules are VIEW-1 to VIEW-17, and the overlay is sketched in `docs/screens/virtual-ride.html`.

### Structure

```
RideEngine ──► ride state ──► Compose overlay (numbers, controls, warnings)
                   │
                   └────────► route + position ──► WebView with Three.js
                                                   │
                              ready, error, frame times
```

| Part | Job |
|---|---|
| `core/route` | Pure Kotlin. Turns the expanded workout, intensity, seed and theme into a route: stretches, slopes, curves, start and finish |
| `world/` | New top-level folder: TypeScript and Three.js, built with Vite. Draws the route it is given and decides nothing about the workout |
| `mobile/world` | Hosts the WebView, sends it state and falls back to the standard screen |
| `mobile/ui` | The overlay, which calls the same engine actions as the standard screen |

The ride service still owns the engine and the recorder. The view is part of the screen, so losing it loses nothing of the ride. `TargetGuard` and `docs/trainer.md` don't change.

### Messages

| Direction | Message | Content |
|---|---|---|
| To the view | `world` | Theme, time of day, weather, the preset, the parts that are turned off, and how much detail to leave out at least because the tablet is warm |
| To the view | `route` | The whole road with its seed and generator version; sent again after a skip, an extension or an intensity change |
| To the view | `state` | Position in the workout, moving or stopped, on target yes or no |
| From the view | `ready`, `error`, `performance` | Nothing else is accepted. `performance` has the speed, detail, size and drawing work of the last seconds |

`ViewFeed` in `core/route` writes and reads all of them. The app calculates "on target" itself: the average power of the last 3 seconds, only while riding at the planned target. Watts, FTP, heart rate, names and dates never reach the view. It moves smoothly between two `state` messages and then follows the next one, so small errors don't add up.

### The road

- `RouteGenerator` makes the whole road from the steps, the position of the workout clock, the intensity and the seed. After a skip, an extension or a change of the intensity, the app makes a new one and sends it.
- A place on the road is the workout clock times the speed of the theme. The clock leaves out pauses and skipped parts, so a skip goes on where the vehicle is and nothing has to jump.
- Bends and scenery come only from the seed and the distance. A change during the ride moves none of them.
- The view blends a new road in over 2 seconds. The height under the vehicle stays the same meanwhile.
- After a pause the vehicle rolls on for about 12 m. When the clock runs again, it waits until the workout has caught up, and never drives backwards.
- All visual defaults are in `app/core/src/main/resources/app/opeka/core/route/view.json`. The generator and the view read the same file.
- `VERSION` in `RouteGenerator` must go up when an unchanged workout would get another road (VIEW-13).

### In the app

- `npm run build` in `world/` writes the page `app.html` to `world/dist/app`, which Gradle bundles. Without it the app builds too, but shows only the standard screen.
- Every ride starts in 3D, except the first one after the app closed during 3D. The switch is on the ride screen, and the choice is kept until the end of the ride. `WorldViewModel` watches whether I am on target in both views. The world, its time of day and its weather are picked at random, never the same world as in the last ride, and can be changed until the ride starts.
- `WorldViewModel` decides whether 3D is shown and in which world. `WorldHost` holds the locked-down web view. Neither can reach the engine.
- `WebViewStart` loads the web view when the app opens on a tablet, unless a ride is active. Loading it blocks the main thread for a moment, and the ride engine runs there.

### Browser preview

`world/preview` rides without a trainer and has a button for every ride state. The browser can't run Kotlin, so `world/preview/generator.ts` repeats the generator, only for the preview. `SampleRoutesTest` writes invented rides with their roads to `world/preview/samples.json`, and a test in `world/` compares both generators with them.

`?workout=<name>&at=<seconds>&theme=<theme>&time=<time of day>&weather=<weather>&seed=<number>&still` shows one moment, for screenshots. `&preset=low` and `&off=<parts>` work there too.

### Isolation

- Load the bundled files with `WebViewAssetLoader`. Block network loads, file access and content access, and refuse every other address.
- Exchange messages through one `androidx.webkit` message listener, limited to the bundled page. Check every message against the table above.
- On `onRenderProcessGone`, a load failure, a lost WebGL context, no `ready` within 10 seconds† or no frame times for 20 seconds (the page reports them only while it really draws), remove the WebView and show the standard screen.
- A GPU driver fault may still close the whole app. A mark on the device says that a ride is shown in 3D. It goes when 3D is turned off or the ride ends. If it is still there when the app starts, 3D is turned off, so Resume opens on the standard screen.

### Saved world

A new Room table `ride_world`: ride_id, theme, time, weather, seed, generator_version. It is written when the ride starts, also if 3D is off then, and never syncs. A route is rebuilt with the generator version it was started with.

### The worlds

| File in `world/src` | Job |
|---|---|
| `themes.ts` | What grows and stands in each of the 4 sceneries of a theme, and its times of day and weather (the app has the same lists in `ViewFeed.kt`) |
| `land.ts` | The height of the land. Beside the road it is always below it (VIEW-6). On the coast the sea is always on the right, about 35 m away. In 4 worlds the road stands on a deck above the land |
| `chunk.ts` | 100 m of road, land and plants. While a new road blends in, only heights change |
| `plants.ts`, `vehicle.ts`, `textures.ts` | Shapes and surfaces made in code |
| `models.ts`, `models/models.glb` | Shapes from the asset packs, see below |
| `surface.ts` | Windows and lamps that shine at night, the wind in grass and grain, snow on all that looks up, and the wet road with its puddles. Nothing is a real mirror: the shader works out, as seen from the camera, where a mirrored ray meets the sky, the 12 nearest lamps and the lit walls. The forest track gets dark mud instead. It also lifts the land with the sea, so the shore meets the water however the road climbs |
| `air.ts` | Haze and a light color grade for each world, inside the materials |
| `soft.ts` | Soft dark spots under things, light under lamps and halos around them, in one drawing for each 100 m |
| `bake.ts` | Used by `tools/make-models.ts`: soft shade in corners and one number for each window pane, saved in the models |
| `cue.ts` | What flies off each vehicle while I am on target (VIEW-10): flames, blue jets, leaves, stars, sparks, rings or dust, in one drawing |
| `gates.ts` | Start, finish and the arrows on the kart track |
| `falling.ts` | Rain and snow in one drawing, moved by the graphics chip. A slow or warm tablet gets fewer drops first |
| `far.ts`, `sky.ts` | Distant mountains, the sea, the sky, clouds, light and weather |
| `options.ts`, `quality.ts` | The presets and debug switches; how much detail is drawn |
| `pacer.ts`, `gpu.ts` | Even steps at 60 pictures a second or less; GPU time where the browser tells it |

### Assets

- `node tools/make-models.ts <folder of the packs>` in `world/` writes `models/models.glb` with the models listed in `tools/models.ts`. It puts the packs' colors into the corners of the models, so there are no pictures to load and one material and one light serve all worlds. The packs are in `docs/assets.md`.
- Download and unpack the packs outside the repository, and never run anything found in them. If a site is blocked or needs an account or payment, stop and ask me to download it.
- Commit only the converted models that are used (GLB), because GitHub Actions builds the app from the repository. GitHub refuses files over 100 MB.
- Report the size of the APK after each stage. 500 MB added is the hard limit (VIEW-15).
- One main pack for each theme, with shared colors and light so they look alike.

### Performance

- Draw the 3D view below the tablet's own resolution; the overlay stays sharp.
- In the city, the neon city and the platformer, the ground near the road climbs with the road. Only far to the side does it blend into the slow rise of the country and the sea. Otherwise the houses would rise beside the road during a climb.
- What is far away fades in over the last third of the view, through a second set of materials that only the far sections use.
- The vehicle and the camera follow the middle of a few places on the road, because it is straight for 4 m at a time.
- Use instancing, less detail far away, and fog. Create no objects per frame.
- Keep particles near the camera, glow instead of many real lights, and faked reflections. No volumetric clouds.
- At most 60 pictures a second, evenly spaced, also on a 120 Hz display. Movement goes by time, not by pictures. All shaders are compiled before the ride, in small steps. On a slow graphics chip, a new picture waits until the last one is done: the app draws with the same chip, and a queue of pictures would keep it from listening to the trainer.

| Preset | Longer side | Shadow map | Draw distance | Grass | Rain or snow | Anisotropy |
|---|---|---|---|---|---|---|
| High | 2200 | 2048², 92 m | 400 m | yes | 1300 | 8 |
| Low | 1280 | none, a soft spot under the vehicle | 300 m | no | 325 | 2 |

- Each preset has 5 levels of detail (VIEW-14): everything; without particles and with half of the rain or snow; also without shadows and grass; and then at 75% and 55% of the resolution. It goes down a level after about 4 seconds of slow or uneven pictures, and up again after a good minute. If the higher level was too much, the next try waits twice as long, at most 15 minutes.
- Android's thermal status sets the least reduction: level 1 from "light", 2 from "moderate", 4 from "severe". After heat, more detail comes back after 3 minutes at the earliest.
- Settings can turn off the cap and each part of the look, to see what it costs.
- Each ride writes `ride-NNNN.csv` with its speed, detail and heat, without dates or anything about the training. The last 20 stay. Read them with `adb pull /sdcard/Android/data/app.opeka/files/performance`.
- A test counts drawing calls and triangles in every world, only to notice a jump. They are no limit: the tablet drew 456,000 triangles at 60 pictures a second.
- A development computer without GPU acceleration shows only behavior and appearance. Speed and heat are judged only on the real tablet.

### Stages

I check each stage before the next one starts.

| Stage | Contents |
|---|---|
| 0 | These documents |
| 1 | `core/route` with tests, and a browser preview with a fake ride, a speed-up control, every ride state and the time of day. Simple shapes |
| 2 | On the tablet: WebView, overlay, switching, saved world and fallback. Still simple shapes. Checked on the real KICKR |
| 3 | Mountain and Sunset coast at full quality, and automatic detail reduction. No more themes until a 90-minute ride passes |
| 4 | The other six themes, one at a time, with cloudy and fog |
| 5 | Rain and snow, and the final 90-minute test |
