# Setup

## Install the app

Download the APK from the [latest release](https://github.com/renyiata/opeka/releases/latest), or add the address of this repository to [Obtainium](https://github.com/ImranR98/Obtainium) to get updates too. You need Android 15 or newer.

The app works without a server: it makes the season plan and the reviews itself, and needs no network. Your data is then only on that device, so save an encrypted backup file now and then (Settings, Backup) and keep it somewhere else.

You need a server for a second device, a ride-only tablet or automatic backups. Once you connect one, its plan replaces the one on your device.

## Install the server

You need a Linux machine that is always on, with Docker, Docker Compose and Git. Your devices must be able to reach it at home or through your VPN. **Never open it to the internet.**

### 1. Prepare the storage

The server keeps health data, so its folder belongs on encrypted storage. This guide uses `/srv/opeka`. First check what that folder is on:

```bash
sudo mkdir -p /srv/opeka
findmnt -T /srv/opeka
lsblk -o NAME,TYPE,FSTYPE,MOUNTPOINTS
```

With LUKS, the disk of that mount point has the type `crypt` in the second list. With ZFS, use `zfs get encryption,keystatus` and the name of the dataset: `encryption` must not be `off`. If the folder comes from the host of a virtual machine, check it there.

Then create the two folders. The empty `.opeka-storage` files tell the server that the right storage is mounted. Without them it refuses to start, so it can never write to an unencrypted disk by mistake.

```bash
sudo mkdir -p /srv/opeka/data /srv/opeka/backups
sudo touch /srv/opeka/data/.opeka-storage /srv/opeka/backups/.opeka-storage
sudo chown -R 10080:10080 /srv/opeka
sudo chmod 700 /srv/opeka/data /srv/opeka/backups
```

### 2. Get the code and choose a name

```bash
sudo git clone https://github.com/renyiata/opeka.git /opt/opeka
sudo chown -R "$USER" /opt/opeka
cd /opt/opeka
cp .env.example .env
docker network create proxy
```

If you already have a Docker network named `proxy`, the last command says so, and that is fine.

Choose a name for the server. Your devices have to find it, so add a DNS entry for it in your router or your own DNS server that points to the address of this machine. Then edit `.env`: enter the name as `OPEKA_ADDRESS`, and your time zone. The other settings are explained there.

### 3. Choose the certificate

The app only connects over HTTPS. Pick one:

**A. A home network without a public certificate.** Use a name such as `opeka.home.arpa`. Opeka comes with a ready-made Caddy that makes its own certificate. In `.env`, remove the `#` in front of `COMPOSE_FILE`. Port 443 of this machine must be free. If you already run Caddy, see [your own Caddy](#your-own-caddy-with-its-own-certificates) instead.

**B. Your own domain with a public certificate.** Use a name such as `opeka.example.com`. You need a reverse proxy that gets a certificate for it, for example from Let's Encrypt. Because the server isn't open to the internet, the proxy has to use a DNS challenge. Connect the proxy to the Docker network `proxy` and send the name to `opeka-server-1:8000`. In Caddy:

```
opeka.example.com {
	reverse_proxy opeka-server-1:8000
}
```

### 4. Start it

```bash
docker compose build --pull
docker compose run --rm server init
docker compose up -d
docker compose ps
```

`init` tests the storage, asks for a password of at least 12 characters and creates the database. The server is ready when its status is `healthy`.

### 5. Connect the first device

Show what to enter:

```bash
docker compose exec server python -m opeka address
```

In a new app, choose "Connect to my server" on the first page. If you already use the app, open Settings and look for Server. Enter the address, then log in with the password.

- **With path A,** the app shows a fingerprint first. Confirm it only if all four lines are the same as those of the command.
- **With path B,** Android already trusts the certificate, so the app doesn't ask.

The first backup is made right after the start. `docs/operations.md` explains daily use, backups, updates and recovery. Read "Backups" in `docs/architecture.md` section 7 too: one copy on the same machine isn't enough.

## Your own Caddy with its own certificates

If your Caddy uses `tls internal`, the app has to get the public root certificate from somewhere. Copy it out of Caddy; your container may have another name:

```bash
docker cp caddy-caddy-1:/data/caddy/pki/authorities/local/root.crt ./root.crt
chmod 644 root.crt
```

Never copy `root.key`, which is beside it. Then add a `compose.override.yaml` next to `compose.yaml`:

```yaml
services:
  server:
    environment:
      OPEKA_ROOT_CERTIFICATE: /root.crt
    volumes:
      - type: bind
        source: ./root.crt
        target: /root.crt
        read_only: true
        bind: {create_host_path: false}
```

Run `docker compose up -d`, then continue with step 5.

If the certificate authority is ever made new, for example because Caddy's data was deleted, copy the certificate again. Each device then asks for the new fingerprint: tap "Change server" in Settings and enter the same address.

## Build the app yourself

Build the 3D view first, then the app. You need Node 22, JDK 25 and the Android SDK.

```bash
cd world && npm ci --ignore-scripts && npm run build
cd ../app && ./gradlew assembleDebug
```

A debug build installs beside the released app and has its own data.
