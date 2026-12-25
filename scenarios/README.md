# Simulated seasons

Whole seasons planned from invented values, one line per week. Times are in minutes, except the hours. The run of a brick counts in the brick column. `server/tests/test_planner.py` holds what goes in, checks the limits and compares each result with its file here.

After a wanted change to the rules, the library or the planner, run this from `server/` and read the difference in Git before committing:

```bash
UPDATE_SCENARIOS=1 uv run pytest tests/test_planner.py
```

Never put real values here.
