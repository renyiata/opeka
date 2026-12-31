#!/usr/bin/env bash
# Runs the real compose.yaml through docs/operations.md: init, locked storage, backup, restore, loss of the server,
# and the ready-made Caddy of compose.caddy.yaml.
# For a throwaway CI machine only: it creates /srv/opeka. It can't show how a shared folder of a virtual machine behaves.
set -euo pipefail

if [[ "${CI:-}" != true || -e /srv/opeka ]]; then
  echo "This runs only on a CI machine without a /srv/opeka." >&2
  exit 1
fi

ROOT=/srv/opeka
HEALTH=http://127.0.0.1:8000/api/v1/health

step() { echo "::group::$*"; }
passed() { echo "ok"; echo "::endgroup::"; }
fail() { echo "::error::$*"; docker compose logs --tail 50 || true; exit 1; }
server() { docker compose run --rm -T server "$@"; }
snapshot() { sudo find "$ROOT" -printf '%p %U %m %s %T@ %C@\n' | sort; }
sql() { sudo python3 -c 'import sqlite3, sys; print(sqlite3.connect(f"file:{sys.argv[1]}?mode=ro", uri=True).execute(sys.argv[2]).fetchone()[0])' "$@"; }
health() { docker compose exec -T server python -c "import urllib.request as r; print(r.urlopen('$HEALTH').read().decode())"; }
make_folder() {
  sudo mkdir -p "$ROOT/$1"
  sudo touch "$ROOT/$1/.opeka-storage"
  sudo chown -R 10080:10080 "$ROOT"
  sudo chmod 700 "$ROOT/$1"
}

# The command must fail for the expected reason, not for just any reason.
refuses() {
  local expected=$1 output
  shift
  if output=$("$@" 2>&1 </dev/null); then fail "This should have been refused: $*"; fi
  echo "$output"
  grep -qF "$expected" <<<"$output" || fail "Refused, but not because of: $expected"
}

wait_for_backup() {
  for _ in $(seq 30); do
    if health | grep -qF '"backup":"ok"'; then return; fi
    sleep 1
  done
  fail "No verified backup appeared"
}

cp .env.example .env
docker network create proxy >/dev/null

step "Missing folders are never created"
refuses "bind source path does not exist: $ROOT/" server serve
[[ ! -e /srv/opeka ]] || fail "Docker created the folder"
passed

step "Locked storage: init and serve refuse and write nothing"
make_folder data
make_folder backups
sudo rm "$ROOT/backups/.opeka-storage"
before=$(snapshot)
refuses "Encrypted storage is not available" server init
refuses "Encrypted storage is not available" server serve
[[ "$(snapshot)" == "$before" ]] || fail "Something was written"
passed

step "Init works once"
make_folder backups
refuses "There is no database" server serve
server init <<<"first test password"
refuses "already exists" server init
passed

step "The server becomes healthy, with limited rights"
docker compose up -d --wait
[[ "$(docker inspect -f '{{.Name}}' opeka-server-1)" == /opeka-server-1 ]] || fail "Wrong container name"
[[ "$(docker compose exec -T server id -u)" == 10080 ]] || fail "Wrong user"
[[ -z "$(docker port opeka-server-1)" ]] || fail "A port is published"
refuses "Read-only file system" docker compose exec -T server touch /app/x
[[ "$(sudo find "$ROOT" ! -user 10080 | wc -l)" == 0 ]] || fail "A file has the wrong owner"
passed

step "The library is loaded, and the last good one survives a broken file"
health | grep -qF '"library":"ok"' || fail "The library was not loaded"
docker compose exec -T server python -m opeka check-library
cp library/rules.yaml /tmp/rules.yaml
echo "unknown_key: 1" >>library/rules.yaml
refuses "unknown_key" docker compose exec -T server python -m opeka check-library
docker compose restart server
docker compose up -d --wait
health | grep -qF '"library":"rejected"' || fail "The broken library was not rejected"
cat /tmp/rules.yaml >library/rules.yaml
docker compose restart server
docker compose up -d --wait
health | grep -qF '"library":"ok"' || fail "The repaired library was not accepted"
passed

step "The first backup is made and verified"
wait_for_backup
health
server restore
backup=$(sudo ls "$ROOT/backups" | grep '\.db$' | tail -1)
passed

step "The export works while the server runs, and changes nothing"
before=$(snapshot)
docker compose exec -T server python -m opeka export >/tmp/export.zip
python3 -c 'import sys, zipfile; z = zipfile.ZipFile("/tmp/export.zip"); sys.exit(z.testzip() is not None or "workouts.csv" not in z.namelist())' || fail "The export is damaged"
[[ "$(snapshot)" == "$before" ]] || fail "The export wrote to the storage"
passed

step "Restore refuses while the server runs"
refuses "Another Opeka process" server restore "$backup"
passed

step "Forced stops during writes, in a separate test server"
before=$(snapshot)
sudo server/tests/force-stop.sh
[[ ! -e "$ROOT-force-stop-test" ]] || fail "The test data was not removed"
[[ "$(snapshot)" == "$before" ]] || fail "The real server's data was touched"
passed

step "A killed server starts again"
docker kill opeka-server-1 >/dev/null
docker compose up -d --wait
passed

step "Backup, change, restore"
old_hash=$(sql "$ROOT/data/opeka.db" "SELECT password_hash FROM server_state")
old_id=$(sql "$ROOT/data/opeka.db" "SELECT server_id FROM server_state")
docker compose stop
server set-password <<<"second test password"
new_hash=$(sql "$ROOT/data/opeka.db" "SELECT password_hash FROM server_state")
[[ "$new_hash" != "$old_hash" ]] || fail "The change was not saved"
server restore "$backup"
[[ "$(sql "$ROOT/data/opeka.db" "SELECT password_hash FROM server_state")" == "$old_hash" ]] || fail "Not restored"
[[ "$(sql "$ROOT/data/opeka.db" "SELECT server_id FROM server_state")" != "$old_id" ]] || fail "The ID did not change"
aside=$(sudo find "$ROOT/data" -path '*/before-restore-*/opeka.db')
[[ "$(sql "$aside" "SELECT password_hash FROM server_state")" == "$new_hash" ]] || fail "The replaced database was not kept"
docker compose up -d --wait
passed

step "Server loss: only the backups folder is left"
docker compose down
sudo mv "$ROOT/data" "$ROOT/lost"
make_folder data
server restore "$backup"
docker compose up -d --wait
wait_for_backup
passed

step "Storage that locks later: the server refuses and leaves the database alone"
docker compose down
sudo mv "$ROOT/data/.opeka-storage" "$ROOT/marker"
before=$(snapshot)
refuses "Encrypted storage is not available" server serve
[[ "$(snapshot)" == "$before" ]] || fail "Something was written"
passed

sudo mv "$ROOT/marker" "$ROOT/data/.opeka-storage"

# docs/setup.md, "A home network without a public certificate"
name=opeka.home.arpa
sed -i "s/^OPEKA_ADDRESS=.*/OPEKA_ADDRESS=$name/; s/^#COMPOSE_FILE=/COMPOSE_FILE=/" .env
web() { curl -sS --max-time 10 --resolve "$name:443:127.0.0.1" "$@"; }

step "The ready-made Caddy starts, and the offered root is enough to connect"
# On GitHub's machine, something else can be on this port. Name it, because Docker doesn't, and wait a moment for it.
for _ in {1..30}; do
  [ -z "$(ss -Hltn 'sport = :443')" ] && break
  sudo ss -Hltnp 'sport = :443'
  sleep 2
done
docker compose up -d --wait
for _ in $(seq 30); do
  if web --insecure --fail -o /tmp/offered.crt "https://$name/api/v1/certificate"; then break; fi
  sleep 1
done
openssl x509 -in /tmp/offered.crt -noout -subject
if web -o /dev/null "https://$name/api/v1/health" 2>/dev/null; then fail "The certificate is trusted without the root"; fi
web --fail --cacert /tmp/offered.crt "https://$name/api/v1/health" | grep -qF '"database":"ok"' || fail "No connection with the offered root"
passed

step "The address command shows the same fingerprint"
expected=$(openssl x509 -in /tmp/offered.crt -noout -fingerprint -sha256 | cut -d= -f2)
shown=$(docker compose exec -T server python -m opeka address)
echo "$shown"
grep -qxF "Address: $name" <<<"$shown" || fail "Wrong address"
[[ "$(tail -4 <<<"$shown" | paste -sd:)" == "$expected" ]] || fail "Another fingerprint than $expected"
passed

step "The private key of the certificate authority stays inside Caddy"
docker compose exec -T caddy test -s /data/caddy/pki/authorities/local/root.key || fail "The key is not where this test expects it"
for path in /api/v1/root.key /root.key /api/v1/certificate/root.key /api/v1/certificate/../root.key /api/v1/certificate/%2e%2e/root.key "/api/v1/certificate?file=root.key"; do
  web --cacert /tmp/offered.crt --path-as-is "https://$name$path" | grep -qF "PRIVATE KEY" && fail "The key can be read at $path"
done
docker inspect -f '{{range .Mounts}}{{.Name}} {{.Source}}{{"\n"}}{{end}}' opeka-server-1 | grep -i caddy && fail "The server can see Caddy's data"
passed

echo "Every container check passed."
