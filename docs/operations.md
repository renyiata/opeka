# Running the Opeka server

How to restore a backup, update the server and recover from problems. The reasons are in `docs/architecture.md` section 7, and the first installation is in `docs/setup.md`.

Run everything on the machine that runs Docker, unless a step says otherwise:

```bash
cd /opt/opeka
```

**If that machine is a virtual machine (VM) with a shared folder, never create, change or copy files in the Opeka folders from its host.** The VM caches this storage and may not notice.

## Check that all is well

```bash
docker compose ps
docker compose logs --tail 50
docker compose exec server python -c "import urllib.request as r; print(r.urlopen('http://127.0.0.1:8000/api/v1/health').read().decode())"
```

The status should be `healthy`, and the last command should show `"database":"ok"`, `"backup":"ok"` and `"library":"ok"`. `rejected` or `none` means that the library files have a mistake: read the log.

| `backup` | Meaning |
|---|---|
| `ok` | The newest verified backup is less than 26 hours old |
| `late` | Older than that. Look in the log for the reason |
| `none` | There is no verified backup. Normal only for a moment after `init` |

## Restore a backup

Restore only from `/srv/opeka/backups`. **Never use an off-site copy of the `data` folder:** it may have been taken halfway through a write.

**1. Stop the server and list the backups:**

```bash
docker compose stop
docker compose run --rm server restore
```

**2. Restore one,** using a name from the list:

```bash
docker compose run --rm server restore opeka-YYYYMMDDTHHMMSSZ.db
```

This checks the backup again first. It never deletes the database it replaces: that moves to `data/before-restore-TIME`, and the command prints where.

**3. Start the server and check it** as described above:

```bash
docker compose up -d
```

If the restore was interrupted, run step 2 again. Until then the server refuses to start.

Afterwards:
- The password is the one from the time of the backup.
- Each device notices the restore and sends its records again, so workouts logged since the backup return.
- The device list is the one from the backup too. A device you revoked since then works again: check the list and revoke it again (see "Devices"). A device that first logged in since then must log in again.
- You may have to settle a few conflicts for answers you corrected since the backup.
- `before-restore-` folders are never cleaned up automatically. They hold personal data. Delete one only when you are sure you don't need it.

## Recover after losing the server

You need the encrypted storage, Docker and the off-site copy working again first.

1. Follow `docs/setup.md` up to the build. **Don't run `init`.**
2. Get the newest files of the `backups` folder from your off-site copy or offline drive.
3. Put them in `/srv/opeka/backups` and give them to the server:

   ```bash
   sudo chown -R 10080:10080 /srv/opeka/backups
   ```

4. Restore the newest one as described above.

## After a reboot

Unlock and mount the encrypted storage first. If it comes from the host of a VM, do it **before** starting the VM. Then:

```bash
docker compose up -d
```

If the server says "Encrypted storage is not available" although the storage is unlocked in the host of a VM, restart the VM. Until the server is back, the app keeps working.

## Update the server

```bash
git pull --ff-only
docker compose build --pull
docker compose up -d
docker compose ps
```

Update the server first, then the app. If the update changes the database, the server makes a verified backup before it starts. If it then doesn't start, read the log before doing anything else; nothing was lost.

If only files in `library/` changed, `up -d` doesn't restart the server. Do it yourself:

```bash
git pull --ff-only
docker compose exec server python -m opeka check-library
docker compose restart server
```

If the check finds a mistake, the running server isn't affected. After a restart it keeps using the last good library.

To go back to an older version, check out its commit and rebuild. If it says it can't read the database version, also restore the backup made just before the update.

If the new files would change your plan, the old plan stays until you approve the new one. The next section shows how.

## Look at the plan

```bash
docker compose exec server python -m opeka plan
```

It lists what you still have to enter, the plan week by week and any change that waits for your approval. The output holds personal data, so don't paste it anywhere public. To approve a change:

```bash
docker compose stop server
docker compose run --rm server plan --approve
docker compose up -d
```

## Export everything

Writes every workout, log and value as CSV files in one zip (SYS-8). The server keeps running, and nothing in the database changes.

```bash
(umask 077 && docker compose exec -T server python -m opeka export > /srv/opeka/export.zip)
```

It must end with "The export is complete." If it shows an error instead, delete the file and try again.

**The file is not encrypted.** This place is on the encrypted storage; anywhere you copy it to may not be. Delete it when you are done:

```bash
rm /srv/opeka/export.zip
```

A workout you deleted in the app is included and marked as deleted. Rides you chose not to upload are only on their device, so they are missing.

## Replace a lost password

```bash
docker compose stop
docker compose run --rm server set-password
docker compose up -d
```

Devices that are logged in stay logged in. If someone else may know the old password, also check the device list.

## Devices

This is how to see which devices are logged in, or to lock out a lost one. Use your server's name instead of `opeka.example.com`. Leave out the first line and `--cacert /tmp/caddy-root.crt` if your server has a public certificate. `opeka-caddy-1` is the ready-made Caddy; if you use your own, write the name of its container, for example `caddy-caddy-1`. These commands log in as a device of their own:

```bash
docker cp opeka-caddy-1:/data/caddy/pki/authorities/local/root.crt /tmp/caddy-root.crt
API=https://opeka.example.com/api/v1
call() { curl -sS --cacert /tmp/caddy-root.crt "$@"; }
auth() { call -K <(printf 'header = "Authorization: Bearer %s"' "$TOKEN") "$@"; }
login() {
  local password
  read -rsp "Password: " password; echo
  TOKEN=$(python3 -c 'import json; print(json.dumps({"password": input(), "device_name": "Server commands"}))' <<<"$password" |
    call -H "Content-Type: application/json" -d @- "$API/login" |
    python3 -c 'import json, sys; answer = json.load(sys.stdin); print(answer.get("detail", "Logged in."), file=sys.stderr); print(answer.get("token", ""))')
}
```

Run this by itself, because it waits for the password:

```bash
login
```

Then list the devices:

```bash
auth "$API/devices" | python3 -m json.tool
```

The role is `full` or `ride` (a ride-only tablet). Lock out a device with its `id` from the list. No answer means it worked:

```bash
auth -X DELETE "$API/devices/DEVICE_ID"
```

Finish by locking out these commands themselves: the one with `"this_device": true`. A revoked device stays in the list with a date in `revoked_at`. Its data stays on it, so a lost phone also needs a remote wipe.

## Test the storage with forced stops

```bash
server/tests/force-stop.sh
```

This starts a **separate** test server with made-up rides, kills it at least 15 times during writes, and checks its database each time. If no stop landed inside a write, it continues until one does, up to 60 times. Its data is in `/srv/opeka-force-stop-test` and is removed if the test passes. It doesn't touch the real server or its data. Don't run it between 1:55 and 3:00 AM, when the backups are made. It doesn't show what a power cut does.

## Test the alerts

```bash
docker compose run --rm server test-alert
```

If nothing arrives, check `OPEKA_NTFY_URL` in `.env` and that ntfy is on the `proxy` network. After changing `.env`, run `docker compose up -d`.

## When the server refuses to start

`docker compose logs --tail 20` shows one line starting with `Refused:`.

| Message | What to do |
|---|---|
| Encrypted storage is not available | See "After a reboot". Don't recreate the `.opeka-storage` files unless you are sure the encrypted storage is mounted |
| There is no database | A restore was interrupted: run it again. Never run `init` to fix this |
| Another Opeka process | A command is still running: check `docker ps` |
| Can't read database version | The code is older than the database. Update the server |

Docker itself may say that a source path does not exist. That also means the storage is not mounted.
