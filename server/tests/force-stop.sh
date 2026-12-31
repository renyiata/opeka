#!/usr/bin/env bash
# Kills a separate test server during writes, at least 15 times, and checks its database each time (SYS-4, SYS-13).
# If no stop landed inside a write by then, it continues until one does, up to 60 times.
# Run as root on the server machine, from the folder with compose.yaml: server/tests/force-stop.sh
# It never touches the real server or its data. A killed container is not a power cut, so that isn't tested.
set -euo pipefail

LIVE=${OPEKA_STORAGE:-/srv/opeka}
TEST=$LIVE-force-stop-test
NAME=opeka-force-stop-test
PASSWORD="a long test password"
ROUNDS=15
MOST_ROUNDS=60

cd "$(dirname "$0")/../.."
fail() { echo "FAILED: $*" >&2; exit 1; }

[[ $EUID == 0 ]] || fail "Run this as root."
[[ -f $LIVE/data/.opeka-storage ]] || fail "The encrypted storage is not available. Nothing was written."
[[ ! -e $TEST ]] || fail "$TEST already exists, from a test that failed. Look at it, then remove it."
image=$(docker compose config --images | head -1)
docker image inspect "$image" >/dev/null || fail "Build the server first."

confirmed=$(mktemp)
passed=
finish() {
  docker rm -f "$NAME" >/dev/null 2>&1 || true
  rm -f "$confirmed" "$confirmed.err"
  if [[ -n $passed ]]; then rm -r "$TEST"; else echo "The test data was kept in $TEST." >&2; fi
}

mkdir "$TEST" "$TEST/data" "$TEST/backups"
trap finish EXIT
touch "$TEST"/{data,backups}/.opeka-storage
chown -R 10080:10080 "$TEST"
chmod 700 "$TEST"/{data,backups}

options=(--user 10080:10080 --read-only --cap-drop ALL --security-opt no-new-privileges:true --network none
  --tmpfs "/tmp:mode=1777,size=64m" -v "$TEST/data:/data" -v "$TEST/backups:/backups")
docker run --rm -i "${options[@]}" "$image" init <<<"$PASSWORD"
docker create --name "$NAME" "${options[@]}" "$image" serve >/dev/null

undone=0
for round in $(seq "$MOST_ROUNDS"); do
  if [[ $round -gt $ROUNDS && $undone -gt 0 ]]; then break; fi
  stops=$round
  docker start "$NAME" >/dev/null
  ready=
  for _ in $(seq 60); do
    if docker exec "$NAME" python -c "import urllib.request as r; r.urlopen('http://127.0.0.1:8000/api/v1/health')" 2>/dev/null; then
      ready=yes
      break
    fi
    sleep 0.5
  done
  [[ -n $ready ]] || fail "The test server did not start."

  before=$(wc -l <"$confirmed")
  docker exec -i "$NAME" python - write "$PASSWORD" <server/tests/force_stop.py >>"$confirmed" 2>"$confirmed.err" &
  writer=$!
  for _ in $(seq 60); do
    [[ $(wc -l <"$confirmed") == "$before" ]] || break
    sleep 0.25
  done
  [[ $(wc -l <"$confirmed") != "$before" ]] || { cat "$confirmed.err" >&2; fail "Nothing was written."; }
  sleep "0.$((RANDOM % 900 + 100))"
  docker kill "$NAME" >/dev/null
  wait "$writer" || true

  # The checker is mounted, because its input is the list of confirmed rides.
  result=$(docker run --rm -i "${options[@]}" -v "$PWD/server/tests/force_stop.py:/check.py:ro" \
    --entrypoint python "$image" /check.py check /data/opeka.db <"$confirmed") || fail "Round $round."
  echo "Round $round: $result"
  if [[ $result == *"undo: True" ]]; then undone=$((undone + 1)); fi
done

[[ $undone -gt 0 ]] || fail "No stop landed inside a write, so this proved nothing. Run it again."
passed=yes
echo "Passed: $stops stops, $undone of them inside a write. The test data was removed."
