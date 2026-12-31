# Opeka

A training app for triathletes. Opeka plans your season, runs your indoor bike workouts on a smart trainer and keeps your training log. It works on your own Android device, without an account, tracking or AI.

![An indoor ride in the 3D view, with power, target, cadence and time left](docs/images/ride.jpg)

![Three weeks of a season plan in the calendar](docs/images/calendar.png)

The data in these pictures is made up.

## What it does

- **Season plans** for Sprint, Olympic, 70.3 and 140.6, with or without a race date, for beginner, intermediate and advanced athletes. They cover swimming, cycling, running and strength, and fit the time you have on each day.
- **Weekly and monthly reviews** that compare what you did with what was planned. You approve or reject each change.
- **Indoor rides in ERG mode** over Bluetooth FTMS. If your cadence collapses, the resistance is released before the pedals lock up. Every second is saved as it arrives, so a crash doesn't cost you the ride.
- **A 3D ride view** for tablets, with eight worlds, weather and different times of day.
- **A training log** with charts, injuries and illness, body weight, sleep, and the wear of your shoes and bike parts.
- **An optional server** that you run at home. It syncs a phone and a tablet and makes verified backups every night.

Fixed rules make every plan and review. Some come from sports science, others are coaching conventions or choices made for this app. `docs/evidence.md` says which is which.

## Install

Download the APK from the [latest release](https://github.com/renyiata/opeka/releases/latest). You need Android 15 or newer. `docs/setup.md` also explains how to get updates with Obtainium and how to install the server.

## Build

You need Node 22, JDK 25 and the Android SDK.

```bash
cd world && npm ci --ignore-scripts && npm run build
cd ../app && ./gradlew assembleDebug
```

## Limits

- Only the Wahoo KICKR CORE 2 has been tested.
- The 3D view needs a tablet.
- There is one athlete per device or server.
- Opeka is not medical advice.

## Documents

- `docs/requirements.md`: what the app does, rule by rule
- `docs/architecture.md`: how it is built
- `docs/rules.md`: the training rules, explained
- `docs/development.md`: how to work on it
- `docs/roadmap.md` and `CHANGELOG.md`: what is planned, and what changed

## License

Opeka is free software under the GNU Affero General Public License, version 3 (`LICENSE`). The assets of the 3D view are listed in `docs/assets.md`.
