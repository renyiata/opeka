#!/usr/bin/env bash
# Runs the app's sync code against the real server, with a throwaway database and invented rides.
set -euo pipefail
cd "$(dirname "$0")/../.."
folder=$(mktemp -d)
mkdir "$folder/data" "$folder/backups"
touch "$folder"/{data,backups}/.opeka-storage
export OPEKA_DATA_DIR=$folder/data OPEKA_BACKUP_DIR=$folder/backups
export OPEKA_TEST_PASSWORD="invented test password" OPEKA_TEST_SERVER=http://127.0.0.1:8000

cd server
uv sync --quiet --locked
.venv/bin/python -m opeka init <<<"$OPEKA_TEST_PASSWORD"
.venv/bin/python -m opeka serve >"$folder/log" 2>&1 &
server=$!
trap 'kill $server; wait $server || true; rm -r "$folder"' EXIT
for _ in $(seq 60); do
  if curl -sf "$OPEKA_TEST_SERVER/api/v1/health" >/dev/null; then break; fi
  sleep 0.5
done
curl -sf "$OPEKA_TEST_SERVER/api/v1/health" >/dev/null || { cat "$folder/log"; exit 1; }

cd ../app
./gradlew :mobile:testDebugUnitTest --tests '*RealServerTest' --rerun
# A skipped test must not look like a passed one.
grep -q 'tests="4" skipped="0" failures="0"' mobile/build/test-results/testDebugUnitTest/TEST-*RealServerTest.xml
