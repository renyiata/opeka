# Trainer control

How Opeka controls a Wahoo KICKR CORE 2 over Bluetooth FTMS. † marks a default that may still be tuned on the real trainer.

The protocol values follow the Bluetooth SIG Fitness Machine Service 1.0 specification. Check any change against it.

## 1. Services

Base UUID: `0000xxxx-0000-1000-8000-00805f9b34fb`

| Item | UUID | Use |
|---|---|---|
| Fitness Machine Service | `1826` | Scan filter |
| Fitness Machine Feature | `2ACC` | Read once: confirm power target support |
| Indoor Bike Data | `2AD2` | Notify: power, cadence, speed |
| Supported Power Range | `2AD8` | Read once: min, max, step |
| Control Point | `2AD9` | Write and indicate: commands and replies |
| Machine Status | `2ADA` | Notify: changes made by the trainer |
| Client configuration descriptor | `2902` | `01 00` for notify, `02 00` for indicate |

## 2. Connecting

1. Get permission for `BLUETOOTH_SCAN` (`neverForLocation`) and `BLUETOOTH_CONNECT`. Rides use a foreground service of type `connectedDevice`.
2. Scan for service `1826`. Remember the chosen trainer, including its Bluetooth address type, which is needed to reconnect without scanning.
3. Connect and discover services within 10 s†, then read `2ACC` and `2AD8`.
4. Enable indications on `2AD9` **before** writing to it, then notifications on `2AD2` and `2ADA`.
5. Send Request Control and wait for success.
6. When the rider starts, send Start, then the first target.

Android allows one Bluetooth operation at a time. Put every read, write and descriptor write through a single queue with a 3 s† timeout.

The trainer accepts several Bluetooth connections, but only one app should control it. If control is refused or lost, the app tells the user to close other training apps, including TrainerRoad and the Wahoo app.

## 3. Commands

Write to `2AD9` with response. Multi-byte values are little-endian.

| Command | Bytes | Notes |
|---|---|---|
| Request Control | `00` | Needed after every connection |
| Reset | `01` | Gives up control; not used mid-ride |
| Set Target Power | `05` + signed 16-bit watts | 133 W = `05 85 00` |
| Start or Resume | `07` | |
| Stop | `08 01` | |
| Pause | `08 02` | |

Reply (indication): `80`, the command, then the result.

| Result | Meaning | Action |
|---|---|---|
| `01` | Success | Continue |
| `02` | Not supported | Stop using the command; tell the user |
| `03` | Invalid value | Log it; keep the previous target |
| `04` | Failed | Retry once |
| `05` | Control not permitted | Request control again, then resend once |

Example: `80 05 01` means Set Target Power succeeded. Send one command at a time and wait up to 3 s† for its reply. If none comes, retry once, then disconnect and reconnect (section 7). Do not retry a target while a release is waiting; send the release instead.

The Pause command is listed for reference only. The app pauses by setting the released target.

## 4. Reading Indoor Bike Data

The first two bytes are flags. Fields follow **in this order**, only when present.

| Flag bit | Field | Format |
|---|---|---|
| 0 | Instantaneous speed, present when the bit is **0** | uint16, 0.01 km/h |
| 1 | Average speed | uint16, 0.01 km/h |
| 2 | Instantaneous cadence | uint16, 0.5 rpm |
| 3 | Average cadence | uint16, 0.5 rpm |
| 4 | Total distance | uint24, m |
| 5 | Resistance level | 2 bytes here; value unused, skip it |
| 6 | Instantaneous power | sint16, W |
| 7 | Average power | sint16, W |
| 8 | Energy: total, per hour, per minute | uint16, uint16, uint8 |
| 9 | Heart rate | uint8 |
| 10 | Metabolic equivalent | uint8, 0.1 |
| 11 | Elapsed time | uint16, s |
| 12 | Remaining time | uint16, s |

Test example: `44 00 C4 09 AA 00 85 00` = 25.00 km/h, 85 rpm, 133 W.

- A packet may hold only some fields. Merge packets; do not treat a missing field as 0.
- A value older than 3 s† is stale: show `--` and store null.
- Ignore packets that are too short for their flags, and count them.
- The CORE 2 sends speed, cadence and power in one packet (flags `44 00`), about once per second (checked on the real trainer). If cadence is missing, the cadence release is off and the screen says so.

Values read from the CORE 2:

| Item | Value | Meaning |
|---|---|---|
| `2ACC` | `03 40 00 00 0C 60 00 00` | Reports cadence and power; accepts power targets |
| `2AD8` | `00 00 D0 07 01 00` | 0-2,000 W in steps of 1 W |
| Reply time | 188-191 ms | Well inside the 3 s limit |

## 5. TargetGuard

Every target passes through these checks, in order:

1. Reject anything negative or not a number, and keep the previous target.
2. Convert % FTP to watts and apply the rider's intensity adjustment. Targets already in watts, such as the released target, skip this step but pass all the others.
3. Cap at 150% of FTP† unless the rider confirmed this workout beforehand. In a ramp test, cap at 200%.
4. Limit to the trainer's supported range and step.
5. Send only if the value changed, at most once per second†.

**Releases go first.** A released target skips the once-per-second limit, replaces any target still waiting and goes to the front of the Bluetooth queue. A command already in flight finishes first. A newer planned target replaces an older one still waiting, but never a waiting release.

**Resend when needed.** Forget the last sent value after a reconnect, lost control or a failed command, so the same target is sent again.

If the trainer's range can't be read, use 0-1,000 W†. Round to the nearest supported step, but never up past the cap.

Ramps: calculate a new target every second and send it when the whole-watt value changes. Steps between intervals change immediately. After a release, ramp up over 10 s†. After a pause, a reconnect or a restart of the app, ramp up over 1.5 s†: with one target a second, all of it is sent within 2.25 s.

**Intensity.** The engine can change the intensity in steps of 5%†, from 50% to 120%† of the planned target. A change affects the rest of the ride and is recorded each time. A value over 100% never bypasses the 150% cap. In a workout confirmed above the cap, it can't take a target above the confirmed percentage. The ride screen offers less: the rider can accept a reduction of 5% after two releases in one step (section 6), or change the watts of a ride by feel.

**Without an FTP** (RIDE-12, TEST-8) the percentages are of a fixed reference instead, so every check and cap above stays the same:

| Ride | Reference | Steps | Highest target |
|---|---|---|---|
| By feel | 100 W | one, at 50% | 150% = 150 W |
| Gentle first test | 100 W | 50% to 200% by 10% | 200% = 200 W |
| Standard first test | 200 W | 50% to 200% by 10% | 200% = 400 W |

By feel, a tap adds or takes away 5 points of the reference, so 5 W, from 5 W to 150 W. The workout carries the reference (`reference_watts`), and no other value is accepted.

## 6. Cadence release (RIDE-6)

In ERG mode, slower pedaling raises resistance until the pedals can lock up. The app must break that cycle.

| State | Enter when | Action |
|---|---|---|
| Normal | | Send the planned target |
| Released | Cadence below 50 rpm for 3 s†, or a drop of 25 rpm within 3 s† to below 60 rpm | Set target to 50% of the current target or 50 W, whichever is lower†. Show "Spin up to continue" |
| Recovering | Cadence 65 rpm or more for 3 s† | Ramp back to target over 10 s† |
| Paused | Cadence 0 or power 0 for 5 s† | Pause the workout clock and hold the released target. Resume at 65 rpm or more for 3 s† |

- Do not release or pause automatically in the first 10 s† after the start, or 3 s† after a resume or reconnect, because full resistance is back so soon. Low or zero cadence during that time still counts, so a release or pause can follow as soon as it ends.
- A trainer that sends no cadence can't show the spin-up, so its pause has a Resume button.
- **Coasting.** When the planned target (after intensity) is below 100 W†, a hard or fast effort can leave the flywheel spinning faster than the rider, so the trainer briefly reports 0 W or 0 rpm. Then:
  - 0 rpm does not trigger a release, and the target stays the same.
  - The ride pauses only after power **and** cadence have both been 0 for 7 s†, instead of either one for 5 s.
  - Pedaling slowly, above 0 rpm, still releases as in the table.

  At 100 W or more, the trainer stops the flywheel quickly, so the table applies unchanged.
- Two releases in the same step†: offer to lower intensity by 5%. Never lower it automatically.
- The clock keeps running while released; the samples show it.
- Stale cadence is not zero cadence. If data stops, use section 7.

### Ramp test (TEST-1)

The ramp is a row of 1-minute steps with the role `test`. It has no buttons: to end it, stop pedaling.

- A release or an automatic pause ends the ramp: the released target is sent first, then the clock jumps to the cool-down. The ramp never comes back.
- After 200% of FTP the cool-down follows automatically.
- The cool-down target returns as after any release: at 65 rpm for 3 s, over 10 s.
- Intensity can't be changed in a test.
- After a lost connection the ramp continues where it was, as in section 7.

## 7. Lost connection (RIDE-1)

1. No data for 3 s†: show "Trainer signal lost". The clock continues.
2. No data for 5 s†, or Android reports a disconnect: pause the workout clock, record the event, keep recording time with null readings.
3. Reconnect directly to the saved device after 0, 1, 2, 5 and 10 s†, then every 10 s†. Each wait starts when the previous attempt fails. Close the old connection object each time.
   If the link still looks connected but sends no data for 5 s†, close it and reconnect. This applies only once a ride has started. The CORE 2 keeps sending data while nobody pedals, so stopping does not trigger this (checked on the real trainer).
4. After connecting, repeat all of section 2. Notifications and control do not survive a disconnect.
5. When data returns, hold the released target. Once the rider is pedaling, count down 3 s† and ramp to the target over 1.5 s†. If the ride was paused before the drop, it stays paused.
6. After 2 minutes†, offer **Keep trying**, **Continue without trainer** or **Finish and save**. Continuing without the trainer runs the clock, sends no targets, stores null readings and records an event.

When the CORE 2 is unplugged mid-ride, resistance seems to stay the same, and the ride reconnects automatically once power is back (checked on the real trainer). So the app tells the rider to shift to an easier gear or stop pedaling if resistance stays high.

## 8. Ride states

| State | Clock | Trainer target | Next |
|---|---|---|---|
| Ready | Stopped | None | Riding when pedaling starts |
| Riding | Runs | Planned | Any |
| Released | Runs | Released | Riding, Paused, Reconnecting |
| Paused | Stopped | Released | Riding, Finished |
| Reconnecting | Stopped after 5 s† | None | Riding, Paused, Finished |
| Finished | Stopped | Stop sent | |

- "Pedaling" means a fresh cadence above 0, or power above 0 if the trainer sends no cadence.
- There are no buttons to pause, skip or extend (RIDE-4). The engine can still do all three, because older rides contain them.
- **End workout early** is in the popup while the workout stands still, and needs a second tap. An unfinished ride asks why (LOG-6); the answer can be left blank. A ride that reaches its end counts as finished even if steps were skipped.
- Control lost (`FF` in Machine Status): request control once. If refused, pause and explain. That pause ends only when Resume is tapped.
- A ride resumed after the app stopped returns as after a lost connection (section 7, step 5): released target, countdown, then the ramp.
- Finish: save the end of the ride, set the released target immediately, send Stop, disconnect. Saving comes first so a Bluetooth failure cannot block it, and a failed save does not hold up the release.

## 9. Checklist on the real trainer

Update the trainer's firmware in the Wahoo app first, then close other training apps. Start with low targets.

- [x] Connects within 10 s and shows power and cadence
- [x] In the debug build, record the raw values (Settings) of `2ACC`, `2AD8` and 20 bike-data packets. Tests keep their layout and flags but use made-up readings
- [x] Holds 80 W, then 100 W; the shown power settles near the target
- [x] A ramp from 70 to 105 W feels smooth
- [x] Slowing to 45 rpm triggers the release before the pedals lock
- [x] Stopping pedaling pauses the ride and shows the popup; pedaling again resumes it, and the target is back in under 3 s
- [x] Resuming slowly in a hard step (below 50 rpm) releases the resistance again after about 3 s
- [x] Unplugging the trainer mid-interval: note the resistance behavior; the ride recovers when power returns
- [x] Turning Bluetooth off and on recovers the ride
- [x] Force-closing the app mid-ride offers Resume with all earlier samples present
- [x] The screen stays on for 60 minutes with Wi-Fi off
- [x] All of the above on both the tablet and the phone

Ramp test. Try it once with little effort before the first real one, and don't accept its FTP:

- [x] The target rises once a minute and feels like small steps
- [x] Stopping makes pedaling easy immediately, and the cool-down returns gradually to 50% of FTP
- [x] In a second try, slowing to 45 rpm ends the ramp before the pedals lock, and the ramp doesn't come back
- [x] The page after the ride shows the old and new FTP, and nothing changes until "Use" is tapped

Without an FTP (RIDE-12, TEST-8). Use a device or debug app without an FTP, and don't accept the result:

- [x] A ride by feel starts at 50 W; each tap on + or − changes it by 5 W, and it stops at 150 W
- [x] Slowing to 45 rpm in it makes pedaling easy, and the target comes back gradually
- [x] The gentle test starts at 50 W and rises 10 W a minute; the standard one starts at 100 W and rises 20 W
- [x] Stopping makes pedaling easy immediately, and the cool-down follows at the first watts of the test
