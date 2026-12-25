# Setup

`192.0.2.10` in these documents stands for the address of your own server.

## The app

Build the 3D view first, then the app. You need Node 22, JDK 25 and the Android SDK.

```
cd world && npm ci --ignore-scripts && npm run build
cd ../app && ./gradlew assembleDebug
```

It works without a server: you can add workouts, ride and log. The season plan and the reviews come from the server.

## The server

The server runs with Docker Compose behind a Caddy proxy (`compose.yaml`, `.env.example` and `docs/architecture.md`, section 7). The app trusts only one server name and one root certificate, which are built into it: `ServerSettings.kt`, `network_security_config.xml` and `caddy_root.pem`. To use your own server, replace them and build the app yourself.

Daily use, backups and recovery are in `docs/operations.md`.
