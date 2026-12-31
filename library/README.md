# Library

The planner may use only what is in this folder (LIB-1). Each file has a `version` and a `status`: a `draft` must not be used until the maintainer approves it, and the server rejects it. Raise the `version` with every change to a file, or the server rejects that too.

To check the files, run `OPEKA_LIBRARY_DIR=../library uv run python -m opeka check-library` from `server/`.

| File | Content |
|---|---|
| `rules.yaml` | Values and formulas, explained in `docs/rules.md` |
| `workouts/` | Bike, run, swim and brick workouts |
| `drills/` | Swim and run drills with full instructions |

Strength is not here: the three workouts are entered in the app (STR-1).

## How a workout is written

- The structure is fixed: the steps, the number of repeats and the drills (LIB-3).
- `[low, high]` is the range in which the planner may set a value. A single number never changes.
- `grows: true` marks the part that takes up the rest of the planned time. If that isn't enough, the planner chooses another workout.
- `role` is `warmup`, `work`, `recover`, `cooldown` or `steady`, as in `docs/architecture.md` section 3.
- `zone` decides which weekly rules apply. `phases` says when the workout may be used.
- `steps: from_rule` means that the test in `rules.yaml` gives the steps.
- Bike steps use % of FTP. Run steps use a zone and an RPE. Swim steps use yards and an RPE.
- `drills: current_stage` takes the drills of the stage the plan has reached, in turn.
