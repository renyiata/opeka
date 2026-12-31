#!/usr/bin/env python3
"""Runs the server's tests in four processes at once, because the whole seasons take minutes each.

Run it from `server/`, with `uv run`. Arguments, such as a test file, choose the tests. Every test that was found has to
run, so a process that stops early fails too.
"""

import re
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor

PROCESSES = 4
PYTEST = [sys.executable, "-m", "pytest", "-p", "no:cacheprovider"]


def run(tests: list[str]) -> tuple[int, int]:
    done = subprocess.run([*PYTEST, "-q", "--durations=5", *tests], capture_output=True, text=True)
    print(done.stdout, done.stderr, sep="\n", flush=True)
    last = (done.stdout.strip().splitlines() or [""])[-1]
    return done.returncode, sum(int(count) for count in re.findall(r"(\d+) (?:passed|skipped)", last))


collected = subprocess.run([*PYTEST, "--collect-only", "-q", *sys.argv[1:]], capture_output=True, text=True)
tests = [line for line in collected.stdout.splitlines() if "::" in line]
if collected.returncode or not tests:
    sys.exit(f"{collected.stdout}\n{collected.stderr}\nThe tests could not be collected.")

start = time.monotonic()
# In turns, so that each process gets its share of the long ones, which are beside each other.
parts = [part for first in range(PROCESSES) if (part := tests[first::PROCESSES])]
with ThreadPoolExecutor(PROCESSES) as pool:
    results = list(pool.map(run, parts))
ran = sum(count for _, count in results)
print(f"{ran} of {len(tests)} tests passed or were skipped, in {time.monotonic() - start:.0f} s.")
sys.exit(1 if any(code for code, _ in results) or ran != len(tests) else 0)
