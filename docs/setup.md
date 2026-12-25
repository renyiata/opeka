# Setup

`192.0.2.10` in these documents stands for the address of your own server.

## The app

Build the 3D view first, then the app. You need Node 22, JDK 25 and the Android SDK.

```
cd world && npm ci --ignore-scripts && npm run build
cd ../app && ./gradlew assembleDebug
```

It works without a server: it makes the season plan and the reviews by itself, and needs no network. Your data is then only on that device, so save an encrypted backup file now and then (Settings, Backup) and keep it somewhere else. You need a server for a second device, a ride-only tablet or automatic backups. Once you connect one, its plan replaces the one on your device.

## The server

The server runs with Docker Compose behind a Caddy proxy (`compose.yaml`, `.env.example` and `docs/architecture.md`, section 7). Choose a name for it that your devices can reach at home or through your VPN, for example `opeka.example.com`, and never open it to the internet.

In the app, open Settings, enter the address and log in. What happens next depends on the certificate:

- **A public certificate** (for example Let's Encrypt with a DNS challenge): nothing to do.
- **Your proxy's own certificate** (for example `tls internal` in Caddy): the app shows a fingerprint, and you compare it with your server's. For this, the Opeka server has to know the public root certificate. Copy it out of Caddy; your container may have another name:

  ```bash
  docker cp caddy-caddy-1:/data/caddy/pki/authorities/local/root.crt ./root.crt
  chmod 644 root.crt
  ```

  Never copy `root.key`, which is beside it. Then add a `compose.override.yaml` next to `compose.yaml` and restart:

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

  Show its fingerprint on the server, and confirm it in the app only if it is the same:

  ```bash
  openssl x509 -in root.crt -noout -fingerprint -sha256
  ```

Daily use, backups and recovery are in `docs/operations.md`.
