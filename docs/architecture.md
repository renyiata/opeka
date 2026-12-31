# Opeka architecture

How the app, the server and the 3D view are built. The rules they follow are in `requirements.md`. † marks a default that may still be tuned.

## 1. Overview

```
Tablet / phone                         Server (Docker, optional)
┌───────────────────────┐   HTTPS     ┌──────────────────────────┐
│ Compose UI            │  home LAN   │ Caddy → FastAPI          │
│ Ride engine, planner  │◄───────────►│         planning, rules  │
│ Room DB + outbox      │   or VPN    │         SQLite           │
└─────────┬─────────────┘             └──────────────────────────┘
          │ Bluetooth FTMS
     KICKR CORE 2
```

| Data | Who owns it |
|---|---|
| Plan, targets, rules, approvals | The server if there is one, otherwise the app (SYS-24) |
| FTP and other user stats | Either device adds a dated entry, also offline; the newest date applies. Completed rides keep the FTP they used |
| Completed workouts, samples, injury, weight | Whichever device logged them, until synced; then the server keeps every version |

With a server, the app shows the plan it last received, converts its % FTP targets to watts and applies the user's changes. Without one, it calculates the plan itself with the same rules (section 7, "Planning in the app").

## 2. Decisions

| Decision | Reason |
|---|---|
| SQLite on the server, not PostgreSQL | One user, small data, one file to back up and restore |
| The storage may be a shared folder of a virtual machine (virtiofs) | SQLite therefore runs without WAL, and `init` tests the storage before creating a database (section 7) |
| Live database and backups both under `/srv/opeka` | One encrypted place that the machine's own backups cover. An off-site copy may include the live database too, but only `/backups` is ever restored. The tradeoff: after a reboot, the server stays down until the storage is unlocked. The app keeps working offline meanwhile |
| Own thin FTMS layer, not a vendor SDK | Small, standard protocol, testable with a fake trainer |
| Public GitHub repository, with no personal data in it | Anyone can use, check and build the app. Race dates, home network details and health data stay out (SYS-17) |
| Server deployed by `git pull` and rebuild | No registry to maintain |
| The planner exists in Python and in Kotlin | The app works without a server. Recorded plans and seasons prove that both give the same results |

## 3. The app

Personal values are never bundled. They are entered in the app, and none of them has a default.

### Modules

| Part | Job |
|---|---|
| `core/workout` | Workout model, % FTP to watts, expanding repeats |
| `core/load` | Expected RPE, stress, difficulty, effort graphs, strength estimates, fitness and best power |
| `core/strength` | Exercises with their sets, and the strength score |
| `core/planning` | The planner, the reviews and everything else that a device without a server calculates (section 7) |
| `core/ride` | `RideEngine`: a state machine driven by a clock and trainer events; no Android code |
| `core/ftms` | Encode commands, decode notifications |
| `core/guard` | `TargetGuard`: the only route to a trainer target (see `trainer.md`). Only it can create a `SafeTarget` |
| `core/trainer` | The `Trainer` interface, which accepts only a `SafeTarget` |
| `core/route` | The road of the 3D view, and the messages to and from it (section 10) |
| `core/backup` | Encryption of the backup file (section 6) |
| `mobile/ble` | Scanning, connection, command queue; implements `Trainer` |
| `mobile/ride` | Foreground service that owns the engine and recorder |
| `mobile/data` | Room, settings, and `OwnPlanner`, which runs `core/planning` |
| `mobile/sync` | Server connection, sync, certificates and the ride-only role |
| `mobile/remind` | Reminders of workouts |
| `mobile/world` | The web view that shows the 3D view |
| `mobile/ui` | Compose screens |
| `world/` | The 3D view itself, in TypeScript with Three.js |

The service, not the screen, owns the ride. Closing or rotating the screen must not affect it.

### Workout format

JSON, shared with the server:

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

### Recording and crash recovery

- One sample per second: time, workout position, target watts, power, cadence, speed, trainer state. A missing reading is null.
- Each sample goes into Room as it arrives. No more than 1 second is held in memory.
- The engine state (step, position, intensity adjustment, pause state) is saved in the same transaction.
- On start, the app looks for a ride without an end time and offers **Resume** or **Finish and save**. It never discards one silently. **Finish and save** uses the time of the last sample as the end time.
- After a resume, the app requests trainer control again and ramps to the target. The gap is marked, not filled.
- Events are recorded separately: pause, resume, skip, extend, intensity change, cadence release, disconnect, reconnect, continue without trainer, app restart. Skips and extensions exist only in rides from earlier versions.
- If saving fails, for example because storage is full, the data stays in memory, the rider gets a warning, and the app tries again every second. The trainer is still released at the end of the ride.
- Android may kill the app. The ride service doesn't restart automatically; the ride is offered again when the app is next opened. A new ride can't start until the unfinished one is resumed or saved.

### App database (Room)

The app started with database version 1, and the first Opeka release had version 17. The schema of each version is in `app/mobile/schemas`. Every version has a migration that keeps all data; destructive migration is never used.

| Table | What it holds |
|---|---|
| `workout_def` | id, version, json, source |
| `ride` | One row for each ride: workout, FTP used, times, status (`active`, `completed`, `partial`), end reason, answers, engine state, and what is known about its upload. `workout_json` is the workout itself for a ride from another device |
| `ride_sample` | ride_id, seq, t_ms, workout_ms, target_w, power_w, cadence_rpm, speed_mps, state |
| `ride_event` | id, ride_id, t_ms, type, data_json |
| `ride_metric` | Stress, normalized power and best power of each ride, calculated from its samples. It is only a copy, is never sent, and is calculated again when `RideMetricRow.FORMULA` changes |
| `ride_world` | The world of the 3D view of a ride (section 10). It never syncs |
| `log_record` | Everything else that is logged or entered: workouts logged by hand, custom workouts, injuries, illness, travel, exercises, body weight, sleep, Training Readiness, user stats, weight phases, races, equipment, changes to the plan and weekly series. All types share one table: ID, type, day, `deleted`, `revision_id`, and the fields as JSON, exactly as the server knows them |
| `earlier_version` | What a record or a ride's answers were before they were corrected or deleted here. It is never emptied, because a ride that isn't uploaded has no other history |
| `outbox` | Changes the server hasn't confirmed, each kept exactly as it is sent, so a repeat is identical (SYS-4) |
| `sync_state` | One row, made by the first login: `server_id`, cursor, last sync, the last problem, and the estimate, reviews, months and equipment as the server last sent them |
| `conflict` | Conflicts that wait for the user |
| `season_plan` | The last plan, from the server or from the app's own planner |
| `own_part`, `own_shown` | What a device without a server decided and shows (section 7) |

- `t_ms` counts from the start of the ride, pauses included. `workout_ms` is how long the workout clock has run, without pauses or skipped parts. `target_w` is the target last sent, or null while none can be sent.
- `(ride_id, seq)` is unique. `ftp_used` never changes after the ride starts.
- A ride or record and its outbox entry are saved in one transaction. Ending a ride queues the whole ride; a correction or deletion queues only the fields that changed.
- A version that can show a new kind of record sets the pull cursor back to 0 in its migration, because earlier versions skipped those records.
- FTP was in the settings file before database version 5. `FtpStore` moves it to User stats: a device keeps using its old FTP until one whole sync is done, or immediately without a server. Then it adds its FTP if there is none, does nothing if the other device has the same, and otherwise asks which one is right.
- `workout_json` of a custom workout holds the steps of an indoor ride, or the exercises of a strength workout with their targets. Every version of the steps gets a new workout ID, so a ride always keeps the steps it was ridden with.
- `template_json` of a custom workout is a copy of the template it was made from (CUST-2), in the format of a planned workout without a day. It gives the instructions, paces, drills and test values. For an indoor ride the steps are only in `workout_json`.

### Screens

- The first start is a short guide (UI-14). It is over once `introduced` is set in the settings file or there is an FTP. A ride in progress always takes over the screen, and the finish screen follows it.
- The shape of the window, not the device, decides the ride layout (`docs/screens/ride.html`), so every orientation works. There are no buttons except the choices of a message, which is a popup while the workout stands still. If a message needs room, the power figure shrinks first. The screen stays on only during a ride.
- The ride is saved before the finish screen opens. All its questions can be skipped and answered later.
- Average power and cadence cover the seconds the workout clock ran. Seconds without a reading are left out, not counted as 0.
- The graph of a finished ride breaks at gaps and missing readings.

## 4. The server

### Tables

| Group | Tables |
|---|---|
| Profile | `user_stat`, `race`, `training_week` |
| Plan | `plan_version`, `planned_workout`, `plan_change`, `series`, `library_version` |
| Log | `completed_workout`, `custom_workout`, `ride_sample_blob`, `workout_event`, `exercise`, `body_weight`, `sleep_score`, `training_readiness`, `weight_phase`, `injury_illness`, `injury_check`, `equipment` |
| Review | `strength_break`, `weekly_adjustment`, `weekly_review`, `monthly_review` |
| System | `server_state`, `device`, `applied_mutation`, `change_log`, `record_revision`, `conflict` |

**Workouts and logs**

- `completed_workout.planned_workout_id` is optional, and a completed workout stores a **copy** of what was planned. A later plan change therefore can't alter it (SYS-5).
- Every edit to a log record adds a `record_revision`. Nothing is overwritten without a trace.
- Recorded ride samples never change, and no workout is ever erased. Answers can be corrected (LOG-3), and every earlier version is kept. A deleted workout (LOG-9) is only marked: devices stop showing and counting it, and the export says so.
- A workout logged by hand has a local date and a duration, but no time of day. A recorded ride has its times and, from version 3 of the app database, also the local date.
- `custom_workout` holds what the user adds for one day (CUST-1 to CUST-7). A log made for it points to it with `plan_id` and has its own copy in `plan_json`. `distance_m` is set for a swim or run entered by distance. Every device treats one whose day passed without a log as gone; the server needs no job for that.
- The sets of a strength workout are one field, `sets_json`, of `completed_workout`, with a copy of each exercise and its target. So a workout never arrives without its sets. The export writes them to `strength_sets.csv`, one row for each set.
- A ride cut short for injury has the stored reason `pain`, a name from before server 0.4.0. The app shows "Injury".
- Ride samples are stored as one compressed blob per ride, plus summary columns.

**Exercises, readings and user stats**

- An `exercise` holds its current target and its place in each of the three workouts. Without a place it is only a substitute, or no longer done. `step` is how much it changes at a time, in its own unit (STR-10): null is the default of its kind, and 0 turns changes off.
- Permanent exercise changes don't use the outbox (STR-2). The app syncs, pushes the change directly and pulls it back; if that fails, nothing changed on the device. An exercise typed in for one workout is an ordinary record and works offline.
- `body_weight`, `sleep_score` and `training_readiness` can have two records for a day, one from each device. The one with the later ID counts. The same goes for `injury_check`, the rating of one injury on one day.
- A `user_stat` is one value from one day on (UI-9), with `name` saying which. Its name also says the unit, except for a weight, which keeps the unit it was entered in. The newest day applies, and the later entry of a day. A new value is a new record, so older ones stay. FTP, paces and the four limits for the time to train are here too. Only those limits may be zero.
- The stats `units` (`us`, `metric`) and `pool` (`25yd`, `25m`, `50m`) decide what is shown (UI-15). Everything is stored in meters, seconds, and paces per mile and per 100 yards, whatever they say. `units.py` and `TextUnits.kt` write the texts of reviews and plans in them; `Shown.kt` holds them for the screens. A swim is planned in yards and turned into whole lengths at the very end (P58), so the training is the same in both.
- `weight_phase` holds the weekly change without a sign; `kind` says the direction. Only the app checks for overlaps and for a cut too close to an A race (WT-6).

**Races, injuries and breaks**

- A `race` has a priority, and its distances and bike climb stay blank until they are known. A season ends on the day of its A race; the app allows one coming A race at a time (CAL-16). After the race it also holds the five times (RACE-1), or `not_started`, which skips the recovery (CAL-17). The five `last_...` user stats are no longer shown, but stay stored.
- `training_week` is no longer used. The table stays, because apps from before Opeka 0.1.0 may still send one.
- `injury_illness` also holds travel (LOG-4). `kind` says which it is. The `end_date` of an illness is the day the user was well again. An injury has none: it is over once its ratings were low for a week (PAIN-4). `cleared_on` and `not_cleared_on` are the answers to whether the user is cleared to train hard.
- Breaks are not stored. They follow from the plan and the logs each time, so a workout logged late corrects them. Only the weights a break made lighter are kept, in `strength_break`, with the weights before (STR-9).

**Plans, reviews and equipment**

- A `plan_version` is one whole plan, with its rows in `planned_workout`. It is never changed or deleted. The newest approved one applies from its `first_day`; days before that belong to the plan of that time (SYS-5).
- `library_version` holds each set of rules, workouts and drills that was in use, complete. Every generated workout and adjustment stores the ID of its set and, for a workout, the ID of the library item.
- A `weekly_review` is one Monday, with the facts it was decided from in `facts_json`. Its rows in `weekly_adjustment` are the changes, also those the page leaves out (REV-4): a strength increase is `applied`, everything else is `waiting` for an answer. When Monday is over, a waiting change becomes `automatic` if it makes the week easier, or else `not_applied`. A new FTP or easy run pace (`stat`) always becomes `not_applied`; once approved, `stat_id` is the user stat it made.
- Exercises that the review changes get a `record_revision` like any other change, from a `device` with the role `server`. No token fits it, and `GET /devices` leaves it out.
- An `equipment` is a shoe, a chain, tires or brakes (GEAR-1). `start_m` is its wear when it was entered, and `checked_m` its wear when it was last found to be good. The wear itself is not stored: it follows from `completed_workout.shoe_id`, the distances and the power of indoor rides. Deleting one also erases its fields in `record_revision`, which no other record allows. `weekly_review.equipment_json` holds the checks of a week with their answers.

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
| `POST /logout` | End the login of the device that sends it. The only route for both roles |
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
| `GET /reviews` | Every weekly review, newest first, with only the changes that need an answer, notable workouts, a stall, the weight trend and moved race targets |
| `POST /reviews/{id}/answers` | `approve`, `reject` or `none` (takes an answer back) for any number of changes, all or none. The answer is every review. 409 if Monday is over or the review changed; after Monday, `reject` still undoes what applied without an answer, until the week ends |
| `POST /reviews/{id}/stall` | What may explain a stall, or null to take it back (PROG-6) |
| `GET /equipment` | The miles of each shoe, the chain and the tires today (GEAR-3) |
| `POST /reviews/{id}/equipment` | `good`, `replaced` or `discarded` for one part (GEAR-6). The answer is every review. 409 if it was answered already or the week is over |
| `GET /monthly-reviews` | Every monthly review, newest first (REV-9) |

For ride-only devices (SYS-18):

| Route | Purpose |
|---|---|
| `GET /ride/upcoming` | The indoor rides of today and the next 14 days, with the user's changes applied, and FTP |
| `PUT /ride/rides/{id}` | The whole ride with RPE and heart rates. Sent again as often as needed. The answer has the checksum of the stored samples and whether a verified backup has everything |
| `PUT /ride/rides/{id}/samples` | As above, for rides from a ride-only device |

- The server adds the copy of what was planned (`plan_json`), which such a device never gets in full.
- Recorded facts must be the same each time. Answers only fill in what is empty, so they never replace one from the phone and never cause a conflict.
- For any ride that a full device recorded, the answer is the same as for different facts, so it reveals nothing.
- `reason_needed` is set for a ride that stopped early or has an unusual RPE. The phone clears it with the answer.

### What a push contains

Each outbox entry has a `mutation_id`, `type`, `record_id`, `action`, `base_revision` and `fields`:

- `put` is the whole record as the device has it: new, or sent again after a restore. A recorded ride also has its `events`. Fields that only match what the device had pulled count as unchanged.
- `edit` holds only the changed fields. Null means blank; a field that is left out is not mentioned.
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

Rides recorded on a device before its first connection are always kept. The app asks once whether to upload them. Declining is final: they stay on that device and are not offered again, even after a new login or a restore. Every later ride syncs without asking.

### Conflicts

| Case | Result |
|---|---|
| Same record edited from the same base on two devices, different fields | Merge |
| Same field, different values | Keep both; create a `conflict` for the user to settle; show the server's value until then |
| One device deletes, the other edits | Conflict; the record stays |
| Workout logged offline while its plan changed | Keep the log and its planned copy; apply the new plan to workouts not yet done |
| Planned workout deleted while completed offline | Keep the completed workout as unplanned |
| Device's plan is old | Server plan replaces the cached future plan only |

Deletes are markers, not removals.

- Revisions have unique IDs, not numbers. After a restore, a number could mean two different versions.
- A deletion (LOG-9) can't be undone by a device: `deleted: false` in a push is only an old copy and is ignored. If another device changed the record without knowing of the deletion, the record is shown again until the user decides.
- After a restore, a device that knew of a deletion repeats it without a conflict.
- If the server doesn't know the `base_revision`, it fills in answers that were always blank and accepts a new value for one the same device set last. Otherwise it keeps both and creates a conflict.
- Several offline edits on one device never conflict with each other. A later one replaces that device's open conflict for the same field.
- To settle a conflict, the app sends which value to keep and the revision that was on the screen. If the record changed since, the user has to choose again.

### Changes to the plan

- `plan_change` has one record for each planned workout that was moved or removed. Its ID is the ID of that workout, or of the whole brick, so two devices change the same record and a clash shows as a conflict (SYS-6). To undo, `removed` becomes false: the record itself is never deleted.
- The app applies the changes when it shows the plan. The planner doesn't know them. If a new plan has another workout in that place (same day, sport and number), the change applies to it. If it has none, the change does nothing.
- The warnings are made in the app (`PlanChange.kt`), so they work offline. `hard` and `long_run` come from the plan, and so does `weeks`: for each week of the newest plan the most hard workouts, and why a test doesn't belong there.
- Adding to a later day and editing use `custom_workout`.
- `place` in a `plan_change` is the user's own order in a day (CAL-4). An added workout has no planned one, so its place is in a record whose ID follows from its own.
- A `series` is a change for every week (CAL-31): `add` a workout, or `change` or `remove` all of one sport on one weekday. `local_date` is the first day, `custom_json` the workout, and `conflicts` what happens on days that have one (`add`, `replace` or `skip`). The server only stores it. If all of them only move, `custom_json` of a `change` is `{"moved_to": day, "part": part}` instead: the day of the first one, and the others move by as many days. App versions before 1.2.0 leave such a series alone.
- The app turns a series into ordinary `custom_workout` and `plan_change` records (`WeeklySeries.kt`), and does so again whenever the plan gets a new week, but not while a ride is open. Their IDs follow from the series and the day, so two devices make the same record. One that the user deleted or changed separately stays that way.
- `share` in `weeks` says how long such a workout is in that week, in percent: null is a normal week, and 0 is none, as in the week of an A race. The values are in `library/rules.yaml`.

### Tests

- The plan sends the values that a result needs in `test_values`, so the screens have none of their own. They are also in the copy that the log keeps.
- The ride records the events `test_start` and `test_end`. The new FTP comes from the best minute between them.
- Accepted results are user stats: `ftp`, `threshold_run_pace_s_per_mi`, `threshold_hr_run` and `threshold_swim_pace_s_per_100yd`. The typed values are in the notes of the log. The race estimate prefers the tested paces.

### The plan in the app

- After each sync the app asks for `/plan` and keeps the last answer in `season_plan`, whole, to show offline. As long as there is a server, the app doesn't calculate or change it. Without one, its own planner writes the same format there. Watts come from the plan's % of FTP and the FTP in the app.
- The plan is put together from all its versions: each day comes from the plan of its time, so missed workouts stay as they were.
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

A ride-only device sends what it still has. What it removed was in a verified backup, and the phone sends its own copy too. If the restored backup is from before the tablet was enrolled, enroll it again.

## 6. Security

- The server is reachable only on the home network or through a VPN into it. Never forward a port to it.
- `SyncEngine.login` compares the server's ID with the one so far, which Settings keeps after a disconnect. For another one it only pulls, to count the entries, and returns an `OtherServer` with the new token in memory. `move` saves the address and then queues everything. `ServerChange` does the rest: replace, cancel, disconnect and erase. Each writes in an order that the next sync or a second try completes after a stop in between.
- Erasing uses Android's `clearApplicationUserData`, which removes every file, setting and key of the app and ends it.
- The user enters the server's address at login or enrollment (SYS-22). The app accepts only HTTPS and only a name with an optional port. A new address needs a new login, and a token is only ever sent to the server it came from.
- Certificates that Android trusts, such as those of Let's Encrypt, work immediately. Certificates installed on the device are never trusted.
- For a proxy with its own certificate authority, such as Caddy's `tls internal`, the app asks once for the root certificate: the last one the server shows, or `GET /certificate`, because Caddy shows only its intermediate one, which changes every few days. The app checks that the server's own certificate comes from it and shows the SHA-256 fingerprint. That first connection is not protected, so it carries no personal data. Once the user confirms, `RootCertificate.kt` trusts only this root, for this address, and Android still checks the name. The root is saved in the settings beside the address and token, and Settings shows its fingerprint. Certificate checks are never disabled anywhere else, and the server never gets `root.key`.
- The app contains no certificate and names no host. `check-release.py` checks both.
- A token has the role `full` or `ride` (SYS-18). Anything else is refused. Tokens from before server 0.20.0 are full, because they came from the password.
- An enrollment code is kept only in memory: a restart ends it, and it is in no backup.
- After 5 wrong passwords, logins wait 1 minute†, doubling up to 15†. The limit counts all logins together, because behind Caddy they share one address. Devices that are logged in keep working.
- A restore also brings back the device list, so a device revoked since that backup works again. `docs/operations.md` says to check it.
- The password is hashed with Argon2id. Device tokens are random, stored hashed on the server and encrypted with an Android Keystore key in the app.
- Tokens, passwords, notes, weight and injury details are never logged. ntfy messages say only that something succeeded or failed.
- **At rest, server:** personal data exists only under `/srv/opeka`. Nothing personal goes in the image, `.env`, container logs or the machine's own disk. `/tmp` is in memory (`tmpfs`), and SQLite uses `temp_store=MEMORY`.
- **At rest, devices:** app-private storage, protected by Android's file encryption. `allowBackup` is `false`, and the data extraction rules exclude everything, including device transfer.
- **Backup file (SYS-23):** `BackupCrypt.kt` compresses the database and encrypts it with AES-256-GCM in parts of 1 MiB. The key comes from the password with PBKDF2-HMAC-SHA256 (600,000 rounds, a new salt for each file). Parts can't be changed, moved or cut off unnoticed. A restored database is checked in a file of its own and takes the place of the empty one at the next start; if something was logged in between, it is dropped instead.
- **In transit:** HTTPS only.
- The container runs as non-root user 10080 with a read-only filesystem except `/data`, `/backups` and a `tmpfs` at `/tmp`.

### Ride-only device

- The file `ride-only.db` makes a device ride-only. It holds only upcoming rides, the FTP and rides the server doesn't have in a backup yet. The server enforces the role in any case.
- Before the switch (`RideOnlySwitch`) the app syncs, asks the server for every record again, compares each one and the checksum of each ride's samples with its own, and makes a backup. Unfinished, unsent, refused, declined or different data stops it. Then it asks the user. The old database is deleted at the next start, after the server accepted the code.
- `RideOnlySync` removes a ride only if the record was accepted, the checksum is the same, a verified backup has both, and the ride ended over an hour ago, so the finish screen can't lose its ride. A refusal (404, 409, 413 or 422) never counts as delivered.
- Only `RideOnlyDao` can erase a single ride. On a full device, only `ServerChangeDao` can remove rides, all at once, when the user changes to what another server has.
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

## 7. Deployment

The server is a plain Docker Compose stack behind a reverse proxy. `docs/setup.md` has the steps.

| Item | Value |
|---|---|
| Hostname | A name of your choice, for example `opeka.example.com`: a Caddy entry plus a DNS entry on the home network |
| Stack | `/opt/opeka`; code and settings only |
| Container | Service `server`, so its full name is `opeka-server-1`; port 8000 on the external network `proxy`; no published port |
| Live database | `/srv/opeka/data` → `/data` (`opeka.db`) |
| Backups | `/srv/opeka/backups` → `/backups` |
| Settings | `/opt/opeka/.env`, not in git; no personal data |
| User | 10080, which owns both data folders |

`compose.yaml` is at the repository root. It has a health check and `restart: unless-stopped`. The long mount form is used, so Docker never creates a missing folder on an unencrypted system disk:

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

Without a reverse proxy, `compose.caddy.yaml` adds one: Caddy on port 443, which makes its own certificate and hands out only the public root certificate at `/api/v1/certificate`. `OPEKA_ADDRESS` in `.env` is its name, and `COMPOSE_FILE` turns it on. Its keys stay in Caddy's own volume, which the server can't read.

`docker compose exec server python -m opeka address` prints the server's address and the fingerprint of its root certificate in the format that the app shows.

### Storage checks at startup

1. `/data/.opeka-storage` and `/backups/.opeka-storage` must both exist. If either is missing, exit with "Encrypted storage is not available" and write nothing.
2. Take the server lock (`/data/.opeka-server.lock`) and keep it while running. If another process holds it, exit.
3. If `opeka.db` is missing, exit. Only the separate `init` command (`docker compose run --rm server init`) may create a database, and it refuses to replace one.
4. Set `journal_mode=DELETE` and `synchronous=FULL` on every connection, read both back, and exit if either differs.
5. Repeat check 1 before every backup.

The markers prove that the right folder is mounted, not that it is encrypted. `docs/setup.md` shows how to check the encryption.

### Loading the library

At every start, after the database is open, the server reads `library/` (LIB-6):

1. All files are checked as one set: fields, ranges, zones, and references between files. A draft, a rule still marked `proposed` or an unknown field makes the whole set invalid.
2. A file whose content changed must have a new version. A changed comment doesn't count.
3. A valid set that differs from the one in use is stored in `library_version` and used from then on. No set is ever deleted.
4. An invalid set is not stored. The last good one stays in use, the log lists every problem, an alert is sent, and `/api/v1/health` shows `"library":"rejected"`. The server still starts, because logging and sync don't need the library.

`python -m opeka check-library` checks the files without loading them.

### Making the plan

The server plans at every start, soon after midnight, and after each sync that changes a record it depends on, and only if a value the plan depends on is different. A new day alone makes no new plan.

**When a plan starts**

- Until the A race or another goal, the four limits for the time to train, and either one logged swim, ride or run of that week or an answer about last week are there (CAL-24), there is no plan. A beginner needs neither a log nor an answer. The `plan` command lists what is missing; the log only says that something is, because logs must not hold personal values.
- The first start saves the stat `settling_in`: the sports whose value the user doesn't know (`none`, or `swim`, `bike` and `run` in this order, separated by spaces), on the day of the first start. With it, the plan begins that day (`opening`, CAL-25), and those sports start carefully (`settling`, CAL-26, `settling.py` and `Settling.kt`). The stat `settling_kept` has the ID of a logged workout whose plan change the user undid. `settled` in the season says which next workouts changed and why. Users from before app version 1.0 have none of these, and their plans are unaffected.
- Without that stat, the first plan begins on the next Monday, from the workouts logged in the week before it (CAL-12). Until then every log updates it.

**What a new plan replaces**

- A new plan replaces only today and later. The build-up is counted from the day the season's plan began, so changing a value doesn't start it over.
- If new library files would change a workout, the new plan is `proposed` and the old one stays in use, with its old library, until `plan --approve` (LIB-7). If they change no workout, they apply immediately. A rule that only a newer library has takes effect the same way.
- The planner has a number, `PLANNER` in `plans.py`. Raise it when a change to the code would plan otherwise: the next start then makes a new plan for today and later.
- If planning fails, sync and logging continue, and the last plan stays.

**What shapes it**

- The plan always reaches 52 weeks ahead, and each finished week adds one (CAL-28). After an A race come the recovery (CAL-17, CAL-18) and the next season (`year.py`): to the next A race, or for the same distance without a date.
- The level can go up automatically (CAL-30, `levels.py` and `LevelPath.kt`). That is the user stat `level_up` beside a new `level`, both dated that Monday. Undo writes the level before, and the months count from then on.
- The level, the goal without an A race, and winter are user stats with a fixed set of texts (CAL-19, CAL-20, BIKE-4). `shape.py` changes the rules to match, and the planner stays the same. The goal is saved with the plan's input, except for a 70.3 at the intermediate level. Older plans have no saved goal and mean that one, so they stay unchanged.
- Another level, distance or kind of goal starts a new plan on the next Monday, once a workout is logged that week. It uses the newest library without asking, because the user asked for the change. A plan without a race day has its last day in `a_race_date`.
- The phone sends its time zone as the user stat `time_zone` when it changes (CAL-22), only to server 0.28 or newer. It decides when a day begins, also for backups. `OPEKA_TIMEZONE` counts until then.

### Making the weekly review

The review of a week is made soon after midnight as Monday begins, and again after each sync until Monday is over (REV-1). `reviews.py` decides, `review_api.py` shows it and takes the answers.

- It compares every swim, ride and run with its expected RPE, by sport and zone (P37), counts the warning signs (P34) and judges each strength exercise (P36).
- Only what was approved, or applied without an answer, becomes an `Adjustment` of the planner. The plan is then made again from the start of the season with all of them, so every limit still holds.
- A change is offered only if the plan would differ with it. If ADJ-1 or ADJ-2 leaves no room for a larger step, there is none.
- What a review decides ignores its own answers. Otherwise an approved recovery week would remove the reason for itself.
- The last week that built up is judged. The week before a recovery week is therefore judged after it.
- After Monday nothing moves, except that a workout logged late can still raise a weight (STR-14).
- An exercise that the user changed after the review keeps the user's value.
- `fitness.py` calculates a new FTP (P39), the heart rate comparison (P38) and every FTP increase of the season. The planner restarts the hard rides from those increases (FTP-4, FTP-5), also after a test.
- An approved FTP or pace is saved as a normal user stat dated that Monday, and Undo marks it as deleted. If the user entered another value since, that one stays. An FTP from a review doesn't move the next test.
- The first review waits for a Monday, so nothing applies without a day to answer.
- Every 4 weeks and after a test, it compares what an hour of each sport saves and can offer to move time (TIME-5, P35). Under 60% of the planned time in 2 normal weeks, it offers to restart from the training that was done instead of anything else (P42).

### Stalls, weight, race targets and months

`progress.py` calculates them, `logged.py` reads the workouts for all reviews, and `monthly.py` makes the monthly review. None of them changes a workout.

- **Notable workouts and stalls** are part of the facts of a review. The user's explanation of a stall is in `stall_json`, and the badge doesn't wait for it.
- **A stall** compares normal weeks only, so the first one is possible after 6 of them.
- **A weight phase** is offered like a new FTP: it starts only when the user approves it. It ends the phase of today the day before, and Undo restores that one. A no is respected for 4 weeks. Without an entered weekly change, a gain may be anything from 0 to its limit.
- **A race target** moves in the review after the FTP or pace behind it changed. The new target is a normal user stat with the status `applied`, so the pool swim pace follows it and the history stays. A target that the user enters later counts from then on.
- **The strength score** exists twice, in `StrengthScore.kt` for the chart and in `progress.py` for the reviews. Change both together.
- **A monthly review** is made with the first sync or daily update after a planned recovery week, right after the weekly review, and once more after the A race. After 7 days it stays as it is. If the A race moves and the recovery weeks with it, no second review is made within 2 weeks of an earlier one.
- Its key is the Monday it was made for. Reviews from before server 0.26 have a month as their key, and the app shows them as they were.
- The server compares and counts. The app adds the planned and completed load from its own logs and plan, so it is the same as in Analytics.
- The 4 and 12 weeks are the user stats `review_weeks_short` and `review_weeks_long`, set in Settings. They sync like the others and apply from the day they are set.

### Injuries and breaks

- `absence.py` reads them from the logs, `health.py` turns them into spans and stages without a database, and the planner follows those. A new plan is made immediately, because these rules don't wait for Monday (PAIN-1).
- A span holds hard workouts, increases or tests of one sport until a day. While an injury or illness is open, that day is the end of next week and moves on every Monday.
- An open break counts as if training restarts today, so the plan always shows the way back. A single missed workout within 5 days is no break. A workout that the user removed was not missed, and one that was replaced was.
- With an injury and a break at the same time, the more careful one decides, because both hold.
- After a break of more than 28 days, hard rides or runs wait for a new test, in the first week that suits one. If none is left before the race, they don't wait.
- A workout that differs for one of these reasons says so in `note`.
- The app asks its questions on its own, so they work offline. `data/Health.kt` follows the same rules, with the limits that `GET /plan` sends.

### Planning in the app

Without a server the app does the same (SYS-24). `core/planning` is the planner and the reviews in Kotlin, without Android classes, and `server/src/opeka` stays the reference. Change both together.

| Kotlin | Python |
|---|---|
| `Planner.kt`, `Filler.kt`, `Shape.kt`, `Health.kt` | `planner.py`, `shape.py`, `health.py` |
| `Coach.kt` with its `Book`, `Plans.kt`, `SeasonText.kt` | `plans.py`, `planned.py`, `season.py` |
| `Judge.kt`, `StrengthRules.kt`, `Reviews.kt`, `Fitness.kt`, `Absence.kt` | `reviews.py`, `review_api.py`, `strength.py`, `fitness.py`, `absence.py` |
| `Progress.kt`, `Monthly.kt`, `Estimate.kt`, `Garage.kt` | `progress.py`, `monthly.py`, `estimate.py`, `equipment.py` |
| `Settling.kt`, `LevelPath.kt` | `settling.py`, `levels.py` |

- **The values** exist once, in `library/`. `library.json` in the app is a copy of it that `test_app_copy.py` writes and checks.
- **The same answers:** the server's tests write what it plans for many athletes (`test_app_copy.py`) and record whole seasons with every request and answer (`test_app_stories.py`). `PlannerTest` and `CoachTest` in the app have to reach the same. If the server changes, write them again with `OPEKA_WRITE_APP_COPY=1`, then change the Kotlin code until its tests pass.
- `OwnPlanner` in the app reads the user's records, lets the `Coach` work outside of any transaction, and saves everything in one step, only if no record changed meanwhile. Otherwise it starts again. It doesn't run during a ride, or once `sync_state` has a row.
- It runs at the start of the app, after every change, on a new day and after a ride. `PlanWorker` does it in the background every 6 hours, so a week in which the app isn't opened is reviewed too. If it fails, the last plan stays, logging continues, and Home says so.
- Table `own_part` holds what was decided, in small parts: each plan, review, month and break, and the library that a plan was made with. `own_shown` holds what the screens show, with the names of the server's answers, so they read both. The plan is in `season_plan` with a blank tag, so the first one from a server replaces it.
- What a review changes in an exercise, a value or a part is an ordinary change of the log: it has a history and is queued for a later server.
- A later version has to read what an earlier one saved. New fields need default values. `NewRulesTest` reads a state that Opeka 0.5.0 saved; never write that file again.
- New rules, or a raised `Coach.PLANNER`, work as on the server. The changes wait on Home instead of in the `plan` command.

### File system

The storage may reach a virtual machine (VM) through virtiofs.

- Never use WAL. It needs shared memory between processes, which virtiofs may not provide.
- Run one server process. `init` and `restore` take the same server lock, so they refuse to run beside the server.
- With `cache=always`, the VM may not notice a change made on the virtual machine host. **Only the VM may write to the Opeka folders, never the host**, also during a restore or when fetching backups from the off-site copy.
- Unlock the storage before starting the VM. Whether a VM that is already running sees storage unlocked later is **not tested**.
- Locks may not reach beyond the VM. Only this VM may open the live database: never the virtual machine host, another VM or a file share.
- A power cut is not tested. Verified backups and the devices' own copies cover that case; a UPS that shuts the machine down safely is a good idea.

### The `init` command

In this order, stopping at the first failure:

1. Check both markers.
2. Take the server lock.
3. Refuse if `opeka.db` or a journal belonging to it exists.
4. Test `/data` with a temporary database: write, close, reopen and compare, run an integrity check, and confirm that a **separate process** is locked out during a write. SQLite tracks locks itself within one process, so a second connection there would prove nothing about the storage. Remove the temporary files afterwards.
5. Ask for the password, at least 12 characters†, and store only its Argon2id hash.
6. Create the database under a temporary name, check it, then rename it to `opeka.db`.

### Backups

- Daily at 2:00 AM, in the time zone of the phone (CAL-22), or of `OPEKA_TIMEZONE` until the phone has sent one: SQLite online backup, then an integrity check on the copy. The live file is never copied directly. On the night clocks go forward, 2:00 AM doesn't exist and the backup runs at 3:00 AM.
- A backup is written to a temporary name and renamed only after the check passes. Only a renamed file counts as a backup.
- If a backup fails, the server tries again after 10 and 20 minutes†, so all tries come before an off-site copy at 2:30 AM. If the third fails, it sends an alert and waits for the next night.
- If no backup was verified in the last 24 hours, one is made at startup. A backup is late after 26 hours: two nights can be 25 hours apart when clocks go back.
- 14 daily, 8 weekly and 12 monthly copies are kept†. The newest verified one is never deleted.
- Recommended: copy the storage off-site every night after 2:30 AM, encrypted before upload, and the `backups` folder to an encrypted offline drive every week (SYS-11, SYS-13).
- An off-site copy includes the live database, which may be caught halfway through a write. **Never restore from it.** Restore only from a verified file in `/backups`. If the server is lost, fetch the `backups` folder from the off-site copy first, then restore a file from it as usual.
- Failed or missed backups are reported to ntfy, without personal details. A stopped server can't send alerts, so watch it from outside with an uptime monitor: a keyword monitor on `/api/v1/health` that expects `"backup":"ok"`.
- A late backup keeps the status at 200, because Docker's health check uses the same route and must not fail over it. Only an unusable database or missing storage returns 503.
- Migrations run at startup after an automatic verified backup. If a migration fails, the server does not start.

### Restore

`docker compose run --rm server restore FILE`, with the server stopped:

1. Check both markers and take the server lock.
2. Accept only a file in `/backups`, and check it again.
3. Copy it into `/data` under a temporary name, give it a new `server_id` and check it.
4. Move the current database **and its journal** into a new folder, `/data/before-restore-TIME`. They are never deleted. SQLite needs the journal to undo an unfinished write.
5. Rename the copy to `opeka.db`.

If it is interrupted, the server refuses to start without a database, and running the same command again finishes the restore. Without a file name, `restore` lists the backups.

Two more commands run the same way: `set-password` replaces a lost password (server stopped), and `test-alert` sends a test message through ntfy. `docs/operations.md` has the step-by-step instructions, and `.github/scripts/test-container.sh` runs them in CI on the real `compose.yaml`.

## 8. Releases

GitHub Actions tests every push and publishes the releases in the public repository.

| Workflow | Runs on | Does |
|---|---|---|
| `ci.yml` | Every push, only the parts that differ from `main` | Comments and documents, tests, lint, debug build, what the release may do (SYS-22) |
| `device.yml` | A push that changes the 3D view or the ride | The 3D view on an emulator |
| `release.yml` | Tag `vX.Y.Z` | Tests, what the release may do, signed release APK, GitHub Release with `opeka-vX.Y.Z.apk` |

- After a merge, `main` is not checked again if it is exactly what a pull request brought in and that passed (`.github/scripts/what-to-check.sh`). The release always runs all of its own checks.
- Repository secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`. The key uses the same password as the keystore.
- `versionName` is the tag without `v`. `versionCode` = major × 10000 + minor × 100 + patch, so minor and patch stop at 99.
- The tag must be on `main`.
- There are two jobs: one tests and builds without any secrets, the other only signs and publishes. The build tools and dependencies never see the key.
- CI fails if a key file is ever committed.
- Each release has exactly one APK, so Obtainium never has to choose.
- The release fails if the APK's certificate does not match the repository variable `SIGNING_CERT_SHA256`. A different key would force an uninstall, which deletes unsynced data.
- The server must support the previous app version as well as the current one, because devices update at different times.

## 9. Testing

| Level | What |
|---|---|
| Unit | Ride engine with a fake clock, FTMS bytes, TargetGuard, repeats and ramps |
| Fake trainer | Drops, late and missing data, rejected commands, cadence collapse |
| Database | Every migration from every released version |
| Planner | Whole seasons on the server, and the same seasons in the app |
| Sync | Repeated pushes, lost responses, all conflict cases; the app's sync code against the real server (`.github/scripts/test-sync.sh`) |
| Emulator, on GitHub | The real 3D view starts, crashes during a ride and loses no sample. Not how smooth it is: the emulator has no GPU, so only a pause of 10 seconds or more fails |
| Real device | Checklist in `trainer.md` section 9. After a change to the 3D view, the ride engine or Bluetooth: a ride in 3D on the tablet with a simulated trainer, in which no two samples are 3 seconds or more apart |

## 10. Virtual ride view

The rules are VIEW-1 to VIEW-17, and the overlay is sketched in `docs/screens/virtual-ride.html`.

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
| `world/` | TypeScript and Three.js, built with Vite. Draws the route it is given and decides nothing about the workout |
| `mobile/world` | Hosts the WebView, sends it state and falls back to the standard screen |
| `mobile/ui` | The overlay, which calls the same engine actions as the standard screen |

The ride service owns the engine and the recorder. The view is part of the screen, so losing it loses nothing of the ride. `TargetGuard` and the rules of `docs/trainer.md` apply unchanged.

### Messages

| Direction | Message | Content |
|---|---|---|
| To the view | `world` | Theme, time of day, weather, the preset, the parts that are turned off, and how much detail to leave out at least because the tablet is warm |
| To the view | `route` | The whole road with its seed and generator version; sent again when the steps or the intensity change |
| To the view | `state` | Position in the workout, moving or stopped, on target yes or no |
| From the view | `ready`, `error`, `performance` | Nothing else is accepted. `performance` has the frame rate, detail, size and draw calls of the last seconds |

`ViewFeed` in `core/route` writes and reads all of them. The app calculates "on target" itself: the average power of the last 3 seconds, only while riding at the planned target. Watts, FTP, heart rate, names and dates never reach the view. It moves smoothly between two `state` messages and then follows the next one, so small errors don't add up.

### The road

- `RouteGenerator` makes the whole road from the steps, the position of the workout clock, the intensity and the seed. When the steps or the intensity change, the app makes a new one and sends it.
- A place on the road is the workout clock times one fixed speed, the same for every theme. The clock leaves out pauses and skipped parts, so nothing has to jump.
- Bends and scenery come only from the seed and the distance. A change during the ride moves none of them.
- The view blends a new road in over 2 seconds. The height under the vehicle stays the same meanwhile.
- After a pause the vehicle rolls on for about 12 m. When the clock runs again, it waits until the workout has caught up, and never drives backwards.
- All visual defaults are in `app/core/src/main/resources/app/opeka/core/route/view.json`. The generator and the view read the same file.
- `VERSION` in `RouteGenerator` must go up when an unchanged workout would get another road (VIEW-13).

### In the app

- `npm run build` in `world/` writes the page `app.html` to `world/dist/app`, which Gradle bundles. Without it the app builds too, but shows only the standard screen.
- Every ride starts in 3D, except the first one after the app closed during 3D. The switch is on the ride screen, and the choice is kept until the end of the ride. `WorldViewModel` watches whether the rider is on target in both views. The world, its time of day and its weather are picked at random, never the same world as in the last ride, and can be changed until the ride starts.
- `WorldViewModel` decides whether 3D is shown and in which world. `WorldHost` holds the locked-down web view. Neither can reach the engine.
- `WebViewStart` loads the web view when the app opens on a tablet, unless a ride is active. Loading it blocks the main thread for a moment, and the ride engine runs there.

### Browser preview

`world/preview` rides without a trainer and has a button for every ride state. The browser can't run Kotlin, so `world/preview/generator.ts` repeats the generator, only for the preview. `SampleRoutesTest` writes made-up rides with their roads to `world/preview/samples.json`, and a test in `world/` compares both generators with them.

`?workout=<name>&at=<seconds>&theme=<theme>&time=<time of day>&weather=<weather>&seed=<number>&still` shows one moment, for screenshots. `&preset=low` and `&off=<parts>` work there too.

### Isolation

- `WebViewAssetLoader` loads the bundled files. Network loads, file access and content access are blocked, and every other address is refused.
- Messages go through one `androidx.webkit` message listener, limited to the bundled page. Every message is checked against the table above.
- On `onRenderProcessGone`, a load failure, a lost WebGL context, no `ready` within 10 seconds† or no frame times for 20 seconds (the page reports them only while it really draws), the WebView is removed and the standard screen appears.
- A GPU driver fault may still close the whole app. A mark on the device says that a ride is shown in 3D. It goes when 3D is turned off or the ride ends. If it is still there when the app starts, 3D is turned off, so Resume opens on the standard screen.

### Saved world

The table `ride_world` has ride_id, theme, time, weather, seed and generator_version. It is written when the ride starts, also if 3D is off then, and never syncs. A route is rebuilt with the generator version it was started with. A ride-only device removes it together with its ride.

### The worlds

| File in `world/src` | Job |
|---|---|
| `themes.ts` | What grows and stands in each of the 4 sceneries of a theme, and its times of day and weather (the app has the same lists in `ViewFeed.kt`) |
| `land.ts` | The height of the land. Beside the road it is always below it (VIEW-6). On the coast the sea is always on the right, about 35 m away. In 4 worlds the road stands on a deck above the land |
| `chunk.ts` | 100 m of road, land and plants. While a new road blends in, only heights change |
| `plants.ts`, `vehicle.ts`, `textures.ts` | Shapes and surfaces made in code |
| `models.ts`, `models/models.glb` | Shapes from the asset packs, see below |
| `surface.ts` | Windows and lamps that shine at night, the wind in grass and grain, snow on everything that faces up, and the wet road with its puddles. There are no real mirrors: the shader calculates where a reflected ray meets the sky, the 12 nearest lamps and the lit walls. The forest track gets dark mud instead. It also lifts the land with the sea, so the shore meets the water however the road climbs |
| `air.ts` | Haze and a light color grade for each world, inside the materials |
| `soft.ts` | Soft shadows under objects, light under lamps and halos around them, in one draw call for each 100 m |
| `bake.ts` | Used by `tools/make-models.ts`: ambient occlusion and one number for each window pane, saved in the vertices |
| `cue.ts` | What flies off each vehicle while the rider is on target (VIEW-10): flames, blue jets, leaves, stars, sparks, rings or dust, in one draw call |
| `gates.ts` | Start, finish and the arrows on the kart track |
| `falling.ts` | Rain and snow in one draw call, moved by the GPU. A slow or warm tablet gets fewer drops first |
| `far.ts`, `sky.ts` | Distant mountains, the sea, the sky, clouds, light and weather |
| `options.ts`, `quality.ts` | The presets and debug switches; how much detail is drawn |
| `pacer.ts`, `gpu.ts` | Even frame times at 60 fps or less; GPU time where the browser tells it |

### Assets

- `node tools/make-models.ts <folder of the packs>` in `world/` writes `models/models.glb` with the models listed in `tools/models.ts`. It puts the packs' colors into vertex attributes, so there are no textures to load and one material and one light serve all worlds. The packs are in `docs/assets.md`.
- Download and unpack the packs outside the repository, and never run anything found in them.
- Only the converted models that are used (GLB) are committed, because GitHub Actions builds the app from the repository. GitHub refuses files over 100 MB.
- 500 MB added to the APK is the hard limit (VIEW-15).
- Each theme has one main pack, with shared colors and light so they look alike.

### Performance

- The 3D view is drawn below the tablet's own resolution; the overlay stays sharp.
- In the city, the neon city and the platformer, the ground near the road climbs with the road. Only far to the side does it blend into the slow rise of the country and the sea. Otherwise the houses would rise beside the road during a climb.
- Distant scenery fades in over the last third of the view, through a second set of materials that only the far sections use.
- The vehicle and the camera follow the average of a few places on the road, because it is straight for 4 m at a time.
- Instancing, less detail far away, and fog keep the work small. No objects are created per frame.
- Particles stay near the camera. Glow replaces many real lights, and reflections are faked. There are no volumetric clouds.
- The view draws at most 60 fps, evenly spaced, also on a 120 Hz display. Movement goes by time, not by frames. All shaders are compiled before the ride, in small steps. On a slow GPU, a new frame waits until the last one is done: the app draws with the same GPU, and a queue of frames would keep it from listening to the trainer.

| Preset | Longer side | Shadow map | Draw distance | Grass | Rain or snow | Anisotropy |
|---|---|---|---|---|---|---|
| High | 2200 | 2048², 92 m | 400 m | yes | 1300 | 8 |
| Low | 1280 | none, a soft spot under the vehicle | 300 m | no | 325 | 2 |

- Each preset has 5 levels of detail (VIEW-14): everything; without particles and with half of the rain or snow; also without shadows and grass; and then at 75% and 55% of the resolution. It goes down a level after about 4 seconds of slow or uneven frames, and up again after a good minute. If the higher level was too much, the next try waits twice as long, at most 15 minutes.
- Android's thermal status sets the least reduction: level 1 from "light", 2 from "moderate", 4 from "severe". After heat, more detail comes back after 3 minutes at the earliest.
- Settings can turn off the cap and each part of the look, to compare the frame rate with and without it.
- Each ride writes `ride-NNNN.csv` with its frame rate, detail and heat, without dates or anything about the training. The last 20 stay. Read them with `adb pull /sdcard/Android/data/app.opeka/files/performance`.
- A test counts draw calls and triangles in every world, only to notice a jump. They are no limit: the test tablet drew 456,000 triangles at 60 fps.
- A development computer without GPU acceleration shows only behavior and appearance. Frame rate and heat can only be judged on a real tablet.
