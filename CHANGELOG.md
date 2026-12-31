# Changelog

What users notice in each release of the app. Releases are on [GitHub](https://github.com/renyiata/opeka/releases).

## 1.4.1 (2026-12-31)

- The monthly review after your A race is no longer missing. With a server, this needs version 0.38.1 of it.
- "Erase this device" on a ride-only tablet now tells a ride that waits for the nightly backup from one that wasn't sent.
- Moving your training to another server also ends the login at the old one.

## 1.4.0 (2026-12-30)

**If you use your own certificate authority and skipped 1.3.0:** open Settings, tap "Change server", enter the same address, compare the fingerprint and log in again. Your data stays.

- When you log in to another server, Opeka first shows what is on it and asks what to do. Nothing is sent before you decide.
- "Disconnect" in Settings ends the use of a server. Your log stays, and Opeka plans on the device again.
- "Erase this device" in Settings removes everything, after a check that nothing gets lost.
- The app no longer contains a certificate of its own.

## 1.3.0 (2026-12-30)

**If you use your own certificate authority, install this version before the next one.** Open the app once on each device and check that Settings shows a fingerprint under Server.

- Settings shows the fingerprint of the server's certificate, so you can compare it at any time.
- The app's messages are clearer. If you are logged out, or the server fails, they say what to do and where your data is.
- A server can be set up without an existing reverse proxy: see the [setup guide](docs/setup.md).
- The requirements, guides and sketches match the app again.

## 1.2.0 (2026-12-30)

- The calendar makes room for the workout you drag and shows where it will land.
- Dragging, the pencil and the trash can also offer all workouts of the same kind.
- A single workout can become a weekly one.
- Holding a card for 0.2 seconds is enough to pick it up.

## 1.1.0 (2026-12-30)

- Every week has a swim, a ride, a run and a strength workout before any sport comes twice.
- The plan always covers the next year, also after an A race.
- Opeka tells you when your race, level and time to train don't fit together. You can still go ahead.
- Your level goes up after months of steady training, with an undo.
- Workouts can be added, changed or removed for every week from the calendar.
- Logging has its own tab, and the guided tour runs and speaks automatically.

## 1.0.0 (2026-12-30)

- Every week has a full rest day, and an easy day lies between the hard run and the hard ride.
- The plan starts on your first day and adapts quickly during the first two weeks.
- A new first start with pictures, followed by a tour of the app.
- A light look, and workout pages framed in the color of the sport.
- Reminders at 8:00 and 18:00 on days with a workout. You can turn them off.
- You choose whether to track weight, sleep, Training Readiness and waist.

## 0.10.0 (2026-12-26)

- The 3D view runs at a steady 60 frames per second and looks clearer.
- Two levels of detail, High and Low.
- Each vehicle has its own sign that you are on target.

## 0.9.0 (2026-12-26)

- Rain and snow in the 3D view.
- The weather stays the same during a ride.

## 0.8.0 (2026-12-26)

- Six more worlds for the 3D view, so there are eight. The city has a tram.
- Cloudy weather and fog.
- A duration that you didn't change is marked as estimated and doesn't count as a pace.

## 0.7.0 (2026-12-26)

- The ride screen has no buttons. Stop pedaling to pause, and pedal to continue.
- Resistance is back in under 3 seconds after a pause or a lost connection.
- Every ride starts in 3D on a tablet. You can switch at any time.
- Custom swims go by distance, and custom runs by distance or time.

## 0.6.0 (2026-12-25)

- After an A race, the plan continues with recovery and then the next build-up.
- Metric units, and pools in meters.
- Easy bricks for Sprint and Olympic plans.
- The first two worlds of the 3D view in full quality: mountain and sunset coast.

## 0.5.0 (2026-12-25)

- The app plans your season and makes the weekly and monthly reviews without a server.
- New rules in an update change your plan only after you approve them.

## 0.4.0 (2026-12-25)

- You can start without an FTP, paces or logged workouts.
- Rides by feel, and two gentle ways to find your first FTP.
- An encrypted backup file for a device without a server.

## 0.3.0 (2026-12-25)

- Plans for beginner, intermediate and advanced athletes.
- Sprint, Olympic, 70.3 and 140.6 distances, with or without a race date.
- Rest days follow the time you have, and a winter setting keeps rides indoors.
- A guide for the first start.

## 0.2.0 (2026-12-25)

- The app works with any server address.
- A server with its own certificate is trusted once you confirm its fingerprint.

## 0.1.2 (2026-12-25)

- A new app icon.

## 0.1.0 (2026-12-25)

- First public release: indoor rides on a smart trainer with an optional 3D view, a training log, a season plan, and weekly and monthly reviews.
- Sync between a phone, a ride-only tablet and your own server, with verified backups.
- Wear of shoes, chain, tires and brake pads.
