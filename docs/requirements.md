# Opeka requirements

What Opeka does. Every rule has an ID, which code, tests and the other documents refer to. If another document disagrees with this one, this one wins.

**M** = must, **S** = should, **L** = later. † marks a default that may still be tuned. Two of them can be changed in Settings: the periods of the monthly review (REV-10, REV-11).

## 1. Purpose

An app that helps triathletes build training plans that fit their races, their time and their current fitness. It plans swim, bike, run and strength through race day, logs every session, and runs indoor bike workouts. It spends limited time where it improves results most, while limiting injury risk.

The main aim is to get much better at swimming, cycling and running and to improve overall health. The race goal supports that aim but doesn't replace it.

### Principles

- The app logs workouts and runs indoor rides from data on the device. Without a server it also makes the plan and the reviews (SYS-24).
- A server is optional. If there is one, it runs all planning and rules, and its data counts. No cloud account is needed. GitHub only stores the code and delivers updates.
- The whole season is planned at setup and adjusted once a week, with the user's approval. ADJ-7 covers a review that nobody answers.
- Single workouts don't change the plan. The exceptions are injury, illness, an extended break, and the first weeks of a new user (CAL-26).
- Fixed rules set all targets. Workouts and drills come from a reviewed library. No AI writes or decides anything.
- There is no fixed minimum, maximum or target for watts, pace or strength. Every session has to be reasonable for the user's current ability.
- Watch data, including heart rate, is typed in after the workout.

**Out of scope:** social features, multiplayer or online virtual worlds, GPS recording, live HR, calorie logging, AI or LLM features of any kind, iOS, multiple users, dedicated transition training.

## 2. Profile and goals

Health, body, injury, fitness and race details are **not in this repository**. They are entered in the app at setup (SYS-17). An FTP of 140 W and other figures in examples are sample values.

The same goes for race names and dates, training hours and the goal time: they are entered in the app and stored only on the user's devices and server. A season has at most one A race, over a Sprint, Olympic, 70.3 or 140.6 distance, and any number of B and C races (CAL-16, CAL-19).

Entered at setup: date of birth, gender, height, FTP and test date, pool pace, easy run pace, longest recent swim and run, open-water experience, max HR, threshold HR for the bike and the run, body weight and target, injury history, past races with their splits, races, time to train, goal time, starting race targets, current training, and strength exercises with sets, reps and weights.

Units: miles, feet, lb and min/mile, or kilometers, meters, kg and min/km. The pool has its own unit: 25 yd, 25 m or 50 m (UI-15).

### Race target

**The goal time is an aspiration, not a limit.** It is entered for the whole race and doesn't override safe training. The race target moves: each week the app recalculates a target for each sport from current fitness and the progress that is safely possible before race day. The starting targets are the user's realistic guess for race day, as the time of each whole leg. They are entered at setup together with the splits of the last race, with a fixed allowance for transitions.

| ID | Requirement | Priority |
|---|---|---|
| GOAL-1 | Each weekly review recalculates the race target for each sport from current fitness and the progress possible by race day within all limits. It starts from the targets entered at setup | M |
| GOAL-2 | A safety or increase limit is never exceeded to reach a target. The target moves instead, and the app says so | M |
| GOAL-3 | The season leaves room for lost weeks. Later weeks are never compressed to catch up | M |
| GOAL-4 | The estimated race time is shown as a range: expected conditions, and poor conditions (heat, poor fueling, reduced training) | M |
| GOAL-5 | Bricks and the B and C races serve as transition practice. There are no separate transition sessions | M |
| GOAL-6 | Targets move in either direction, and separately for each sport. The inputs are tests, approved FTP or pace changes, and the trend over the last 3 normal weeks†. A single good or bad session doesn't move a target. The entered target stays until a second test or an approved change shows a trend (P46) | M |
| GOAL-7 | The weekly review shows the old target, the new one and the reason, and keeps the history. Moving a target doesn't change any workout; workout changes still follow ADJ-6 and ADJ-7 | M |
| GOAL-8 | Every workout is based on current FTP, pace and recent training, not on the race target | M |
| GOAL-9 | If the expected time is slower than the goal, the app says so and shows which sport has the most room to improve safely | M |

## 3. Hardware

| Item | Value |
|---|---|
| Trainer | Wahoo KICKR CORE 2 |
| Bike | Road bike without a power meter |
| Watch | Any that shows heart rate; values are typed in |
| Ride devices | Android tablet and phone |
| Server (optional) | A Linux machine with Docker, for example a NAS |

## 4. Season plan

### Calendar

Weeks are counted back from the A race, which is in week 39. A late start shortens the base phase.

| Weeks | Purpose |
|---|---|
| Before 1 | First days, from the starting week |
| 1-16 | Base |
| 17-22 | Build |
| 23 | C race |
| 24 | Recovery |
| 25-27 | Bike test, then build |
| 28 | Recovery week and B race |
| 29-32 | Easy restart, build, recovery |
| 33-37 | Run test, peak, recovery in week 36, sharpening |
| 38-39 | Taper and A race |

- **Recovery weeks†:** 4, 8, 12, 16, 20, 24, 28, 32 and 36.
- **Test weeks†:** bike 1, 13 and 25; swim 5, 17 and 29; run 9, 21 and 33. There are never two tests in one week. A bike test is skipped if the last one was less than 7 weeks ago†. A recent test entered at setup counts, so week 1 may have no bike test.

### Milestones†

These are upper guides, not promises. If safe limits can't reach them, the milestone and the peak are lowered. Weekly cycling may be up to 10 minutes below them from week 11 to 19, because the third ride starts short and grows evenly.

| By end of week | Workouts: swim/bike/run/strength | Hours | Swim / bike / run / strength minutes | Long ride | Long run | Main intensity |
|---|---|---|---|---|---|---|
| Start | 1/2/2/0 | 3.3 | 35 / 105 / 55 / 0 | 1:00 | 0:30 | Easy |
| 3 | 1/2/2/1 | 4.2 | 45 / 115 / 60 / 30 | 1:10 | 0:35 | Easy |
| 7 | 2/2/2/2 | 5.7 | 70 / 140 / 74 / 60 | 1:20 | 0:40 | Easy, short pickups |
| 11 | 2/3/3/2 | 7.3 | 85 / 185 / 105 / 60 | 1:35 | 0:50 | Bike tempo |
| 15 | 2/3/3/3 | 8.7 | 95 / 215 / 120 / 90 | 1:50 | 1:00 | Bike tempo; gentle run tempo |
| 19 | 2/3/3/3 | 9.4 | 100 / 240 / 135 / 90 | 2:10 | 1:10 | Bike threshold; short bricks |
| 22 | 2/3/3/3 | 10.0 | 105 / 255 / 145 / 95 | 2:20 | 1:20 | Threshold; sprint-race practice |
| 27 | 2/3/3/3 | 10.3 | 110 / 265 / 150 / 90 | 2:35 | 1:30 | Olympic-race effort |
| 31 | 2/3/3/3 | 10.8 | 110 / 285 / 160 / 90 | 2:55 | 1:40 | 70.3 effort; longer bricks. **Race-ready point** |
| 35 | 2/3/3/2 | 10.9 | 110 / 305 / 170 / 70 | 3:15 | 1:50 | Race rehearsal |
| 36-38 | Falling; 1 strength | Falling | Falling | Shorter | Shorter | Brief race-pace work |
| 39 | Light; no strength | Minimal | Minimal | None | None | Race |

**Room for lost weeks.** Weeks 2-35 contain 25 weeks in which training can increase. Reaching the 1:50 long run needs 18 of them; reaching 1:40 needs 16 of the 22 available by week 31. Weeks 33-35 add fitness on top of an already race-ready base.

Strength minutes are a guide. The real duration comes from the sets (STR-17).

### Starting week

| Day | Morning workout† |
|---|---|
| Monday | Rest |
| Tuesday | Swim 35 min, easy with drills |
| Wednesday | Bike 45 min, 57-64% FTP, RPE 3 |
| Thursday | Run 25 min, easy, RPE 3 |
| Friday | Rest; first strength session later |
| Saturday | Bike 60 min, 57-68% FTP, RPE 3-4 |
| Sunday | Run 30 min, easy, RPE 3 |

### Planning rules

Rules marked "details below" are explained after the table.

| ID | Requirement | Priority |
|---|---|---|
| CAL-1 | The plan has every workout from the start date to race day, including tests, recovery weeks, races and taper, and continues from there so that it always covers a year (CAL-28) | M |
| CAL-2 | General fitness is supported when there is no race (CAL-20) | S |
| CAL-3 | Sessions fit within the daily limits, and time isn't filled just because it is available. The time to train is the final limit, also in the week of the A race: nothing in the plan is longer. Only a workout that the user adds or edits can be | M |
| CAL-4 | Any workout from today on can be added, moved, edited or removed in the calendar (details below) | M |
| CAL-5 | Missed workouts are not stacked onto later days. They can be logged, but not moved | M |
| CAL-6 | Every 4th week† is a recovery week, and Monday is a full rest day, or the day that CAL-21 chooses. Nothing is planned on it, not even strength | M |
| CAL-7 | Hard runs or rides avoid the day after heavy leg work, and an easy day lies between the hard run and the hard ride, except in the week of the A race, where both are short. The day before a hard or long run has no run, hard ride or lower-body strength, wherever the week allows it | M |
| CAL-8 | The B race has 3-5 easier days† before it, and the C race counts as training. Both are followed by recovery | M |
| CAL-9 | Bricks start in Build, normally on Sunday, with 10-20 minute runs†. The long run is on Saturday. Each part of a brick is logged and rated separately. For a Sprint or Olympic, bricks are always easy, and 10-15 or 10-20 minutes† of a run of that week move behind the long ride, so the week has no more running (P57) | M |
| CAL-10 | Swims and runs include drills from the library | S |
| CAL-11 | A workout without room on its day goes to another day of the week that suits it (CAL-27). Mornings come first; evenings are used only when there are more workouts than free mornings. A brick counts as one workout. On a day with several workouts, the one with the highest injury risk comes first: run, bike, swim, strength | M |
| CAL-12 | The full weeks of the plan begin on a Monday and build on the week logged before it (details below) | M |
| CAL-13 | There is no training on the full day before the A race or the evening before B and C races | M |
| CAL-14 | 2-3 open-water swims are planned before the C race, only on weekends, combined with other training | S |
| CAL-15 | A newly added weekly session starts at 50%† of that sport's average session duration, at least 15 minutes†, with unchanged intensity and pace. Strength is exempt: it has all its exercises, sets and reps from the first session, at carefully chosen weights (60-70% of the predicted max) | M |
| CAL-16 | A season ends on the day of its A race, and the next one starts the day after. Each has at most one A race and any number of B and C races, all entered by the user. The plan after the race is there from the start (CAL-28). While no A race is coming and nothing else was chosen to train for (CAL-20), the Settings icon has a (!) badge (on the tablet, also the menu icon), and Settings asks for the races of the season. Races of earlier seasons stay | M |
| CAL-17 | After the A race comes active recovery, then a new build-up (details below) | M |
| CAL-18 | Each season builds on the fitness at the end of the last one (details below) | M |
| CAL-19 | The plan fits the user's level and the distance of the A race (details below) | M |
| CAL-20 | An A race is optional (details below) | M |
| CAL-21 | A beginner has at least 2 rest days a week, the other levels at least 1, in every week. They fall where there is the least time to train: if the weekend has less than a weekday, the rest day moves to Saturday and the long sessions to weekdays (P52) | M |
| CAL-22 | The time zone comes from the phone, and the hemisphere from the time zone. The app doesn't ask for the location | M |
| CAL-23 | If the A race is too close for its distance, the plan doesn't speed up. The app says so (CAL-29) and shows how long the longest ride and run get by race day. Too close is under 8 weeks for a Sprint, 12 for an Olympic, 20 for a 70.3 and 28 for a 140.6†, for a beginner under 12, 18, 30 and 42† | M |
| CAL-24 | A plan needs only a goal, the four times to train and a starting point (details below) | M |
| CAL-25 | After the first start (UI-14), the plan begins the same day (details below) | M |
| CAL-26 | A new user who doesn't know their values starts carefully (details below) | M |
| CAL-27 | Every week has at least one swim, one ride, one run and one whole-body strength workout before any sport gets a second one, at every level and from the first week. A workout without room on its day moves to another one, gets shorter, or takes the place of the second workout of another sport. Strength gets fewer sets. If there isn't enough time for all four, they take turns, and the monthly review says so. The exceptions are the week of the A race and the recovery after it (P60) | M |
| CAL-28 | The plan always reaches a year ahead. Each finished week adds one at the end, without asking and without changing any other week. After an A race come its recovery (CAL-17) and then the next A race that was entered, or the same distance without a date, from 75% of the time before (CAL-18). On the Monday after the race this is planned again, from the training that was really done (P61) | M |
| CAL-29 | If race, level and time to train don't fit together, Opeka says so when they are entered: what is likely (a slower race, or more strain than the body is ready for) and what would fit better. The user can always continue anyway. The plan stays careful: it doesn't speed up or go over the time to train. Too little time is under 80% of the distance's highest week or of its longest ride† (P62) | M |
| CAL-30 | The level goes up automatically after months of steady training (details below) | M |
| CAL-31 | From the calendar, a workout can be added once or for every week, and one workout or all of its kind can be moved, changed or deleted (details below) | M |

#### CAL-4: changing the plan

- **Move:** hold a card in the calendar for 0.2 seconds and drag it to another day, from today on and also in another week, or to another place in its day, which changes the order. The other cards make room while it is dragged, and an open gap shows where it lands. It lands there on another day too, unless another part of the day is chosen afterwards.
- **Edit and delete:** holding a card without moving it offers both. The page of a workout and its edit page have a trash can at the top right, which asks first. A removed workout can be put back.
- **Add:** tapping the free part of a day offers to add a workout or to log an injury, illness or travel. For a day before today, only the log is offered.
- **Check:** a window then shows the old and new day, morning or evening, and every rule of the plan or limit of the time to train that the change breaks. A broken rule that the user confirms is an approved exception. No other workout changes to make up for it, and neither a new plan nor the weekly adjustment undoes it.
- **All of a kind:** the calendar, and the page of a workout opened from it, also ask whether to change only this workout or all of its kind (CAL-31).

The date of a workout is chosen in a small calendar. Both parts of a brick move and go together.

#### CAL-12: the first full week

The full weeks begin on a Monday (before that, CAL-25), from the workouts logged in the calendar week before it, and never with more than the first week of the milestones. Until that Monday, every new log updates the plan. The longest run becomes the long run when a second one is added.

Each week adds at most one workout compared with the last normal week, apart from the first one of each sport (CAL-27). A workout that had no room in a week may come back in the next one on top of that. Nothing about earlier weeks has to be entered.

#### CAL-17 and CAL-18: after an A race

The recovery depends on the days since the race. P56 has the values: days without training and without a run, then one to four easy weeks, with no strength in the first of them and half the sets in the second. Then training builds up again from the fitness and volume before the race. A few weeks with much less volume are fine, but there is no long off-season. The FTP stays, with a test in the first normal week. If the user says on Home that they didn't start, there is no recovery.

The next season starts at 75% of the time of the last full week before the taper and grows within the usual limits. Without a next A race, the same distance continues without a date (CAL-20, CAL-28). If the next one is further away than its plan, the time stays at 75% until week 1 of that plan, with one hard ride and one hard run a week. If it is within 12 weeks, the recovery comes first and the taper has 2 weeks (P56).

#### CAL-19 and CAL-20: level, distance and goal

The levels are beginner, intermediate (used without a choice) and advanced. They set the first week, how fast workouts are added and how fast time increases (P50). A beginner has no hard work in the first 8 weeks†. The level goes up automatically (CAL-30).

The distances are Sprint, Olympic, 70.3 and 140.6. They set the highest week and the longest sessions (P49), the same for every level. The app fills in the usual course of a distance, which can be changed. The 70.3 plan at the intermediate level is the reference that sections 4 and 7 describe, with STR-21 and CAL-27 on top.

Without an A race, the user chooses a distance or "No race". For a distance without a date, training first builds up to its longest sessions and then adds speed. With "No race", it increases as slowly as for a beginner, up to the available time and at most the 70.3 week. Both continue without an end or a taper (P54, CAL-28). Another level, distance or kind of goal starts a new plan on the next Monday, from the most recent training.

#### CAL-24, CAL-25 and CAL-26: the first weeks

Without a workout logged in the week before, the app asks whether the user trained about as much last week as their level's first week. Yes starts with that week, no with a beginner's. A beginner isn't asked. A logged week can only add to the answer, and the answer counts only for a plan that starts within a week of it.

FTP, easy run pace and pool pace are optional. Without them, rides go by feel (RIDE-12), runs by time and effort, and swims use the pace of the first logged pool swim with a distance, before that 3:00 per 100 yd (P55). A value that the user enters always wins.

The plan begins on the day of the first start, whatever weekday it is. Until the first full week on the next Monday, it takes the remaining days from that first week, so they are like it in kind and amount, and all easy. If nothing falls on the first day, the last workout of the days before moves there, or the next one moves forward, even onto a rest day. If that kind of day has no time to train, it stays free. These days don't change the full weeks.

Someone who doesn't know their pool pace, FTP or easy run pace starts carefully in that sport until two full weeks are over: 10% less time than their level, and nothing hard†. A workout that felt harder than expected by more than 1 makes the next one in that sport 10% shorter, by more than 4 20% shorter†. Two in a row that felt easier bring back the usual time, but not more. The change is made right after logging, and Home says what changed, with an undo. An unrated workout changes nothing. Entering the value ends the careful start in that sport. The weekly review leaves these sports alone until then (P59).

#### CAL-30: moving up a level

The level goes from beginner to intermediate after 6 good months, and to advanced after 12†. A week counts as trained with at least half of its planned workouts logged. One or two missed weeks in a month are fine; more take back one month, and a whole missed month starts the count again. Weeks with illness, injury or travel don't count. A level doesn't go down automatically.

The next plan begins on a Monday with the most recent training and adds at most one workout in two weeks. Home says so, with an undo. If the first week of the next level doesn't fit the time to train, the level stays, and the monthly review mentions it as a plain note, not as a request (P63).

#### CAL-31: every week, and all of a kind

A kind is the same sport on the same weekday, from the chosen day on. Moving all of them by dragging one within its week keeps what each of them is. A workout that has no more of its kind can become a weekly one.

New days, lengths and efforts apply to all of them, also to weeks that are added later. They are shorter in recovery and taper weeks, by the same share as the plan, and there are none in the week of an A race or the recovery after it. If a weekly workout meets a planned one, the user chooses for all days: add it, replace the planned one (first one of the same sport), leave out those days, or cancel. Races can't be changed this way, and a test only after a warning.

### Time split between sports

| ID | Requirement | Priority |
|---|---|---|
| TIME-1 | Race time is estimated for each sport from fitness, body weight and course | M |
| TIME-2 | Sports are ranked by estimated race minutes saved per training hour | M |
| TIME-3 | The highest-ranked sport gets more time, and the others are maintained or progress slowly. Swimming takes part like the others: it can gain or give time (P35) | M |
| TIME-4 | A maintenance frequency is kept: 1 swim, 2 bikes, 2 runs per week†, unless injured or tapering | M |
| TIME-5 | The split is recalculated every 4 weeks† and after tests, with the reasoning shown. The plan follows it through the weekly review, only once approved | M |
| TIME-6 | Injury risk limits run growth, even when running ranks highest | M |
| TIME-7 | Sessions stop growing at a useful length. After that, speed, technique and efficiency develop | M |

### Race results

| ID | Requirement | Priority |
|---|---|---|
| RACE-1 | A race keeps how it went: the times of the swim, T1, bike, T2 and run. On race day and for 3 days after it, Home asks for them. They can be entered or corrected at any time in User stats | M |
| RACE-2 | User stats lists past races with their date and times. Past races from before the app can be added. The earlier "last race" values fill in the first one | M |
| RACE-3 | Real race times correct the race estimate of each sport (details below) | M |

**RACE-3:** the correction is the real time divided by what the formula gives for the FTP, paces and weight on that race day. It averages the 3 newest races of the last 24 months and changes the estimate by at most 15%. Without a weight on race day, the newest one before it counts. A sport is left out if its FTP or pace on that day is unknown. The app asks the user to check a time that is more than 15% off.

A bike leg within 10% of 56 miles counts in full. A shorter one is ridden harder, so it is compared at 100% of FTP up to 15 miles and at 95% from 20 to 30 miles, changes the estimate by half the difference, and counts only until there is a full one.

The estimate uses today's fitness and is shown in Analytics: expected and poor conditions for each sport, the total, the goal time and which sport saves the most time (TIME-2). It doesn't change any workout.

Longest sessions†: swim 3,000 yd, bike 3.5 h, run 2 h for a 70.3. Sprint: 1,500 yd, 1.5 h, 1 h. Olympic: 2,500 yd, 2 h, 1.25 h. 140.6: 4,200 yd, 5.5 h, 2.5 h.

### Indoor and outdoor rides

| ID | Requirement | Priority |
|---|---|---|
| BIKE-1 | Rides are indoors by default, with an outdoor ride every 2-3 weeks† from late March to late October. In the week of any race, every ride is outdoors | M |
| BIKE-2 | There is at most one outdoor changeover per week, there and back, with a reminder to clean the bike before it returns to the trainer | M |
| BIKE-3 | Outdoor targets are set by RPE, with HR as a secondary check (P29). Outdoor rides don't trigger FTP changes | M |
| BIKE-4 | A winter setting decides where rides are planned. If on, every ride from October to March is indoors, or from April to September south of the equator (CAL-22). If off, outdoor rides are planned all year. Without a choice, the dates of BIKE-1 apply, and in the south those of its winter. Rides in the week of a race stay outdoors | M |

## 5. Logging

| ID | Requirement | Priority |
|---|---|---|
| LOG-1 | Any session can be logged in under 30 seconds† | M |
| LOG-2 | The duration is prefilled from the plan or the custom workout, and so is the distance of a workout planned by distance. What is saved counts as real, even if nothing was changed. Durations saved unchanged before app version 1.1 stay marked as estimated and don't count as a pace. All other fields start empty and are optional | M |
| LOG-3 | Logs can be corrected later. A workout belongs to the day it was done. A missed planned workout can be logged on any later day by opening it in the calendar, a future one can't be logged. Unplanned workouts follow CUST-1 to CUST-7 | M |
| LOG-4 | Injury, illness and travel are logged on one page, "Log Injury, Illness or Travel". Injury: date, location, severity (0-10) and notes. Illness: fever or chest symptoms, and notes. Travel: start and end date only. An injury counts for its date, today by default, and an illness for the day it is logged | M |
| LOG-5 | RPE can be skipped | M |
| LOG-6 | A workout with more than 10% less time or distance than planned, whichever it was planned by, was not finished; anything else was. Only then does the app ask why: too hard, injury, illness, time or equipment. Injury and illness change the plan. For a ride-only device, the phone asks (SYS-21) | M |
| LOG-7 | When RPE is far higher than expected (RPE-5), the app immediately asks for a reason: injury, illness, weather, stress, difficulty or other. For a ride-only device, the phone asks (SYS-21) | M |
| LOG-8 | When RPE is far lower than expected (RPE-5), the app asks for a confirmation, for example "Did this really feel like 2/10?". For a ride-only device, the phone asks (SYS-21) | M |
| LOG-9 | The user can delete logged workouts, one at a time, after a confirmation. The app never deletes one on its own. The only exceptions are a ride-only device that removes its copy (SYS-20), changing to what another server has (SYS-22) and erasing a device (SYS-24), which the user confirms. A deleted workout disappears from both devices, all totals, Analytics and future reviews, and the app can't bring it back. The server keeps the data, marked as deleted. The workout it was logged for stays and, if it can still be logged, can be done again. Workouts can't be hidden | M |
| LOG-10 | The highest HR is an optional field for a test, a workout with a hard part (RPE 8 or more, such as hill repeats or VO2 max intervals), and one rated 8 or more. Outside tests, no workout asks for lap values: a log has the average HR, and this one | S |
| FUEL-1 | For bike, run and brick workouts over 90 minutes†, the preview has a reminder to bring and practice fueling, and the log has optional fields for carbs (g), fluids (fl oz), sodium (mg) and a note. Reviews use them, and so does the estimate of race fueling from experience | S |

"Requested" fields are shown first. Only the duration is needed to save.

| Sport | Requested | Optional |
|---|---|---|
| Swim | Duration, distance, RPE | Avg HR, pool/open water |
| Run | Duration, distance, RPE, avg HR | Shoes (GEAR-2), elevation, heat |
| Outdoor bike | Duration, RPE, avg HR | Distance, elevation, heat |
| Strength | Sets, reps, weight, duration, RPE | Notes |
| Indoor bike | RPE, avg HR; the rest is recorded | Notes |

### Custom workouts

| ID | Requirement | Priority |
|---|---|---|
| CUST-1 | A "+ New workout" button, always on Home and in the calendar, adds an unplanned workout, for example on a rest day or after the day's workouts. A pencil at the top right of an unfinished workout's page changes it: its times, efforts, template or sport. For a brick, it asks which part. The same works for a later day. The changed version replaces a planned workout for that day only. Home cards don't have the pencil | M |
| CUST-2 | Both open the same steps: choose swim, bike, run or strength, then a template or "Custom" (details below) | M |
| CUST-3 | The library is visible only there, not on the default screens | M |
| CUST-4 | The workout is shown on its day in the calendar and among today's workouts, with "CUSTOM - " before its name | M |
| CUST-5 | Custom workouts are for today or a later day, not for a past one | M |
| CUST-6 | If nothing was logged by midnight of its day, the custom workout is removed everywhere, as if it had never existed. A ride that was started has recorded data and is always kept | M |
| CUST-7 | Every custom workout has a duration and an effort, so that its stress can be estimated (details below) | M |

**CUST-2, templates:** they are every workout of the library except bricks, tests included, and the user's own three strength workouts. Each is a closed card with its name, a short summary and the effort graph of the Home cards (UI-3), and one tap chooses it. A template has the values of the newest planned workout of its kind up to today. Without one, it is as long as the average workout of that sport in the last 14 days, or the longest for a long workout, within the range of the library, with its blocks as the plan would start them (P21). Templates come with the plan and work offline.

**CUST-7, custom workouts:** duration and effort come from the template or are entered.

- **Swim:** asks for the distance. The pool pace turns it into time, as in P55.
- **Run:** asks for the distance or the time, distance first. The easy run pace gives the time, and without one the time is entered too.
- **Indoor ride:** starts with one empty step, and more can be added, each up to 150% of FTP. An easier first step counts as warm-up, an easier last step as cool-down, and an easier step between harder ones as recovery.
- **Strength:** built one exercise at a time: name, with weight, bodyweight or for time, per side, sets, reps or seconds, weight, and a "Lower body" switch for work that counts double (STR-20). It has no weekly increase. A new exercise in it doesn't change the regular weights, the strength score or the list of exercises. Duration and effort follow STR-17.

### Strength

| ID | Requirement | Priority |
|---|---|---|
| STR-1 | Exercises, sets, reps and starting weights are entered at setup. The app doesn't rotate exercises. There are three workouts: Upper body A, Upper body B and Lower body. An exercise is done with weight, with bodyweight for reps, or for time (a hold), and may be per side, where one set is both sides together | M |
| STR-2 | An exercise can be replaced, added or deleted for this workout only (offline), or permanently (needs the server, if there is one) | M |
| STR-3 | If all sets and reps of an exercise were completed at the prescribed weight, its step is added next week (STR-10): normally 5 lb, or 2.5 kg, and 1 kg below 25 kg. An exercise for time gets 5 more seconds instead, and a bodyweight exercise 5% more reps, rounded down but at least 1, up to 50 reps | M |
| STR-4 | Otherwise the weight stays. After 2 failed weeks in a row it goes down by one step (details below) | M |
| STR-5 | A missed workout changes no weight, unless STR-9 applies | M |
| STR-6 | Skipping an exercise once or swapping it doesn't change the original. The substitute is tracked separately. Skipping it 2 weeks in a row follows STR-4 | M |
| STR-7 | If an exercise is done more than once a week, all sessions must succeed to progress | M |
| STR-8 | Recovery week: same weight, half the sets†, no progression | M |
| STR-9 | Break of 14-28 days: 10% lighter and one fewer set†. Over 28 days: 20% lighter and half the sets†. This lasts one week. Then all sets return, and the weights grow from the lighter ones | M |
| STR-10 | Each exercise has its own step, set on its page: pounds, seconds or reps. The default is the one in STR-3. A failed exercise goes down by the same step (STR-4). With 0 it doesn't change, up or down | M |
| STR-11 | The number of workouts follows the milestones: 1 a week from the first week (CAL-27), 2 from week 6 (one upper body and one lower body) and all 3 from week 13 to 34†. Regular weeks from week 13 average more than 2.5. Recovery, race and taper weeks may have fewer or none. A beginner has 2 from week 14, an advanced athlete 2 from week 3 and 3 from week 13. The plan for a 140.6 has at most 2 (P49, P50) | M |
| STR-12 | Before the A race, strength tapers from 3 to 2 to 1, with none in race week†. From 4 weeks before the race, the one weekly session covers the whole body: lower and upper body together, with fewer sets per exercise | M |
| STR-13 | Strength is part of the total load. Sets × reps × weight are shown over time | M |
| STR-14 | Increases of STR-3 apply automatically as Monday begins, separate from other adjustments and the 5% limit. They need no approval, and the review page leaves them out, but they are recorded (REV-4). Decreases of STR-4 wait for an answer in the review; without one, ADJ-7 applies them | M |
| STR-15 | A ticked set counts with the reps and weight entered, even if the reps are below the target. An unticked set counts as not attempted | M |
| STR-16 | When whole exercises are skipped repeatedly, in 2 of the last 3 normal weeks, especially the last ones of a workout, the weekly review says so and suggests less strength volume: fewer sets per exercise or fewer exercises. Workouts missed for travel or illness don't count | M |
| STR-17 | The duration and effort of a strength workout are estimated from its sets: 30 seconds per set, 2 minutes of rest between sets, and 1 more minute between exercises. Each set counts as RPE 7 | M |
| STR-18 | A strength score starts at 100 and follows the weekly change of the exercises (details below) | M |
| STR-19 | On the page of exercises, each workout is closed at first and shows how many exercises and sets it has. Dragging an exercise by its handle changes the order | S |
| STR-20 | In load and stress, strength counts only with its working time (STR-17), and lower body counts double, because heavy leg work can cause injuries on hard runs. In a workout with both, only the exercises for the lower body count double. Upper body is never doubled | M |
| STR-21 | With one strength workout a week, it is the whole body: lower and upper body together, with half the sets of each exercise, rounded up, and upper body A and B in turn. Those sets count in full for the next weights. If there is still too little time, it has fewer sets, and then one part of the body in turn (CAL-27). With two a week, one is lower and one upper body; with three, one lower and both upper. In a recovery week, one workout becomes one of its parts, so that it is easier too | M |

**STR-4, near misses and failures:** a **near miss** has every set done and none more than 3 reps short of its target (5 of 8 reps, for example). It doesn't lower the weight. An exercise for time is a near miss up to 5 seconds short. A set missed by more than that, a set not done, or the whole exercise skipped makes a **failed week**.

A missed workout or a recovery week between two failed weeks is ignored, so they still count as 2 in a row. A break of 14 days or more (STR-9) restarts the count. After 2 failed weeks in a row, the exercise loses its step (STR-10), normally 5 lb, the next week, and the count starts again. So the weight drops by about 10 lb a month at most.

**STR-18, strength score:** each week it changes by the average change of the exercises done that week, each compared with its own last counted week. The change of an exercise is 75% the change in estimated one-rep max (best completed set, weight × (1 + reps / 30)) and 25% the change in total weight lifted (weight × reps over all completed sets). A new exercise is ignored in its first week and sets its baseline in the second, so it counts from the third. The changes multiply: +2% twice gives 104.04. Exercises for time, with bodyweight or per side are left out, and so are recovery weeks and the week in progress.

### Equipment

| ID | Requirement | Priority |
|---|---|---|
| GEAR-1 | User stats has a section "Equipment", without a page of its own in the menu. **Shoes:** any number, each with a name, an estimated lifespan and the miles they have now. **Bike:** one chain, one set of tires and one set of brakes. The chain and the tires have a name and the miles they have now, the brakes a name and a type, disc or rim. Everything can be changed later, for example after buying other brakes | M |
| GEAR-2 | The log of a run, also the run of a brick, offers a choice of shoes. None chosen means other shoes, and counts for none | M |
| GEAR-3 | Miles are calculated from the logs each time, on top of the entered ones, so a corrected or deleted workout corrects them. A shoe counts the runs it was chosen for. The chain counts every ride, the tires only outdoor rides, both from the day they were entered or replaced. A workout without a distance adds nothing | M |
| GEAR-4 | An indoor ride counts for the chain: its recorded power gives the miles it would have been outdoors on a flat road, with the formula of the race estimate (P17). This is an estimate; the chain checker decides | M |
| GEAR-5 | The weekly review has a card for each part that is due (P48): a shoe from 80% of its lifespan and then every 25 miles, the chain and the tires from 2,000 miles and then every 100 miles. The card says what to look for (below). The (!) badge of REV-9 counts it. Without an answer it comes back in the next review. It doesn't change training | M |
| GEAR-6 | "Still good" is quiet until the next step of GEAR-5. "Replaced" starts the chain or the tires again at 0 miles. A shoe can be discarded, after a confirmation: its name, lifespan and miles are erased everywhere but in earlier backups, and it can't be chosen any more. Only its ID stays, marked as deleted, so that both sides remove it | M |

What the cards of GEAR-5 say to look for:

- **Shoes:** new aches in these shoes, a worn outsole, a flat midsole, deep creases in the foam, or a lean.
- **Chain:** a chain checker, and a new chain at 0.5%.
- **Tires:** their signs of wear, and those of the brake pads for the type of brakes.

### Body weight and sleep

| ID | Requirement | Priority |
|---|---|---|
| WT-1 | A daily card on Home, "Morning Stats", asks for weight, sleep score and Training Readiness (details below) | M |
| WT-2 | Trends are judged on 7-day averages with at least 4 readings† | M |
| WT-3 | There are gain, hold and cut phases with start and end dates, and an optional weekly change that the user enters. Phases don't overlap | S |
| WT-4 | The plan aims for the weekly weight change set for the current phase, through race day | S |
| WT-5 | The weekly review suggests eating more or less when the trend is off target or too fast (P45), without calorie numbers | S |
| WT-6 | A cut is allowed at any time except from week 30 through the A race, and during the active recovery after it (CAL-17). The app refuses one that overlaps | S |
| WT-7 | W/kg is calculated from the 7-day average | M |
| WT-8 | The weekly review recommends a gain, hold or cut phase with a reason, and each phase needs approval (details below) | S |
| WT-9 | Once a week, the Morning Stats card on Mondays has an optional waist entry. Without it, no cut is recommended | S |
| SLEEP-1 | A sleep score, a whole number from 0 to 100, can be entered on the same card, one per day. Weight and sleep are saved separately, and either can be left out. Saving one keeps what was typed in the others | M |
| SLEEP-2 | Analytics shows the sleep trend as a 7-day average with at least 4 scores, on a fixed scale from 0 to 100. Reviews show it beside RPE, HR, strength and weight. It doesn't change a target on its own | M |
| SLEEP-3 | Training Readiness, the whole number from 0 to 100 that a Garmin watch shows, can be entered on the same card, one per day, with its own chart like sleep. It already contains sleep, recent load and HRV, so no rule may count those twice. It doesn't change a target on its own | M |
| SLEEP-4 | The weekly review judges how the user adapts from all signals together: completed workouts, RPE, HR against RPE, HR at a given pace, pace, strength, sleep, Training Readiness and weight. It uses fixed, approved rules and only data stored on the user's devices and server | M |

**WT-1, Morning Stats:** a new user first reads what the readings are for and chooses which to track, without seeing an empty box before that. Settings can turn each reading on or off on this device; anyone who used the app before this choice existed keeps all of them. The card has no skip button and can be ignored. Saving a weight hides it on both devices, once synced, until midnight. If both devices save one for the same day, the later entry counts and the other stays in the history. Earlier readings are only in Analytics, where tapping the chart opens the entries, to correct or delete. All of this also holds for sleep and Training Readiness. All three are read on waking, before breakfast or any workout.

**WT-8, weight phases:** the recommendation uses the weight trend, strength, recovery signals, injuries and the training plan, and works towards the target weight over as many seasons as it takes.

- **Gain** is the default until week 29, at most 0.5%† of body weight a week.
- **Hold** applies from week 30 through the A race, during the recovery after it, in B and C race weeks, and with an injury or illness.
- **Cut** is recommended only when the waist grows clearly faster than strength (P45): at most 0.5%† a week for 4-8 weeks†. It stops early if strength drops or recovery gets worse.

A switch is recommended only after at least 4 weeks† of data.

## 6. Indoor rides

| ID | Requirement | Priority |
|---|---|---|
| RIDE-1 | The app connects to the trainer over Bluetooth (FTMS) and reconnects automatically | M |
| RIDE-2 | Steady, interval and ramp steps run in ERG mode | M |
| RIDE-3 | The ride screen shows target and actual watts, cadence, time left and the next step. A graph shows the planned steps with the rider's power and cadence drawn over them; a tap switches between the whole workout and the current step. The graph of a finished ride also has a cadence line | M |
| RIDE-4 | The ride screen has no buttons, except the choices of a message. The ride pauses when the rider stops pedaling and continues when they pedal again. While it stands still, a popup says so and offers to end the workout early, which asks once more. Without a trainer nothing can tell that the rider stopped, so ending is always offered. A trainer that sends no cadence gets a Resume button. Steps can't be skipped or extended | M |
| RIDE-5 | After two releases in one step (RIDE-6), the app offers to lower the intensity by 5% and records the change if the rider accepts. In a ride by feel, the rider changes the watts directly (RIDE-12) | M |
| RIDE-6 | Resistance is released if cadence collapses, then ramps back over 10 seconds†. After a pause, a lost connection or a restart of the app, all of it is back in under 3 seconds† | M |
| RIDE-7 | Rides are saved locally and survive an app crash | M |
| RIDE-8 | Rides run fully offline from downloaded workouts | M |
| RIDE-10 | Workouts can be built or edited by hand | S |
| RIDE-11 | A complete ride runs on either the tablet or the phone. Everything else works fully on the phone; a ride-only tablet has only the ride (SYS-18) | M |
| RIDE-12 | Without an FTP, an indoor ride goes by feel, as long as the planned one: the trainer starts at 50 W, and the rider changes it in steps of 5 W, up to 150 W. All other rules of a ride apply. It counts as the planned ride, but not as an FTP, and its load comes from RPE | M |

### Virtual ride view

An optional 3D view on the tablet. A vehicle drives a generated road whose hills match the workout. It is only something to look at: the workout, the trainer and the recording work the same with or without it. Values marked † here are visual defaults, not training values, and are kept in one config file.

| ID | Requirement | Priority |
|---|---|---|
| VIEW-1 | The 3D view is offered on tablets only (smallest width 600 dp† or more). Every ride starts in 3D. The rider can switch between it and the standard ride screen before or during a ride; the choice counts until its end. The phone keeps the standard screen, which still meets RIDE-11 | M |
| VIEW-2 | The view doesn't affect the workout, the trainer or the recording. It only receives state and can send back only "ready", "error" and performance data. ERG alone sets the resistance; the trainer's slope or simulation mode is never used | M |
| VIEW-3 | The view works fully offline. It has no network or file access and gets no personal data: whether the rider is on target is sent as yes or no, not as watts, FTP, heart rate or a name | M |
| VIEW-4 | If the view fails to load, crashes or loses its graphics, the standard screen appears without interrupting the ride. If the whole app closes during 3D, Resume opens on the standard screen, where 3D can be turned back on (RIDE-7). The first ride after that starts on the standard screen too | M |
| VIEW-5 | Each expanded workout step is one stretch of road, as long as its duration times a fixed visual speed that all themes share. The vehicle's position comes only from workout progress, not from measured speed or power | M |
| VIEW-6 | Slope % = (% FTP after the rider's intensity adjustment - 60) × 0.2, limited to -3 to 15†, the same in every theme. So 55% gives -1, 75% gives 3, 95% gives 7 and 120% gives 12. Ramps change the slope gradually and joins are smooth. There is no hill that the workout doesn't call for. The land and the sea far from the road rise and fall slowly with it, so a coast stays a coast on a long climb | M |
| VIEW-7 | The start line is at the end of the opening warmup steps, or at the start of the ride without a warmup. The finish line is at the end of the last "work" step, else of the last "steady" step, else of the ride. The drive continues through recovery and cooldown. A test without a fixed end shows no finish line in advance | M |
| VIEW-8 | Every choice, number and warning of the ride screen stays, with the same actions, as native elements over the view. Panels are dark and mostly opaque (78%†), readable over snow and midday sun. The power, the step and the graph are at the bottom. The name of the workout and the state of the trainer fade out 5 seconds† into the workout and come back when something is wrong with the trainer. The switch to the standard view always stays. Warnings are always above everything else | M |
| VIEW-9 | The view follows the ride. Pause, or a stopped workout clock: ease to a stop. Resume: pull away and return to the correct position. A lower intensity: reshape the road ahead. End ride: stop after the second tap. Cadence release: keep moving while the clock runs | M |
| VIEW-10 | When the 3-second average power is within 5% of the target†, a small positive cue that fits the vehicle appears, and it fades out otherwise. There is no negative cue, and missing power means no cue. Switching to the standard view and back doesn't interrupt it. It doesn't change speed or position | S |
| VIEW-11 | There are the 8 themes below. One is picked at random before each ride, never the same twice in a row, and the rider can change it. Long steady rides pass through different scenery, at random every 10 to 20 minutes† | M |
| VIEW-12 | The time of day (dawn, midday, sunset, night) and the weather (clear, cloudy, fog, rain, snow) are picked at random from what the theme allows, and the rider can change them. Both stay the same during a ride and don't signal effort | S |
| VIEW-13 | The theme, time, weather, random seed and generator version are saved with the ride, on the device only, so that Resume rebuilds the same world. The same seed and workout always give the same road | M |
| VIEW-14 | The view aims for a steady 60 fps, which is also the most it draws, without the tablet getting too hot on a 90-minute ride. There are two levels of detail, High (the default on tablets) and Low. Before the frame rate drops, or when Android reports heat, the view reduces particles, then shadows, then resolution, and raises them slowly again. The frame rate of each ride is saved in a file on the device, without personal data | M |
| VIEW-15 | Quality is judged from 2 to 3 feet away. Clean shapes, color, light and smooth movement come before fine texture detail. App size matters little, but the view adds at most 500 MB to the APK | M |
| VIEW-16 | There are no other riders, scores, badges or sound. The view shows vehicles, not a cyclist, and moves nothing with cadence | M |
| VIEW-17 | Only free asset packs under CC0 are used, with source, license and download date in `docs/assets.md`. Game-inspired themes take only a general style: no characters, vehicles, tracks, logos, names or music from a game | M |

| Theme | Vehicle | Notes | Times | Weather |
|---|---|---|---|---|
| Mountain | Rally car | | Any | Any |
| Arcade sunset coast | Sports car | Sea, sand, palms, headlands | Golden hour or dusk | Clear, cloudy, fog |
| Forest | Off-road buggy | | Any | Any |
| Cartoon kart | Kart | Floating track. Boost pads where intervals start are only visual | Any | Any |
| Retro platformer | Small original vehicle | Patterned cliffs, giant flowers, springs. Loops are only scenery | Any | Any |
| Neon city | Futuristic car | | Night | Clear, fog, rain |
| City | Tram | Ramps and bridges for climbs | Any | Any |
| Plains | Pickup | Moving grass, big skies, farm buildings | Any | Any |

## 7. Intensity rules (core feature)

### Principles

- Ride targets are stored as % of FTP. Each completed ride keeps the FTP it used.
- ERG mode holds the watts, so rides are judged on completion, RPE, HR, cadence and mid-ride adjustments.
- Every planned session is compared with recent training. Anything outside the normal range needs a confirmation.

| Session | Needs a confirmation when† |
|---|---|
| Bike | A target is over 150% of FTP, except in tests |
| Run | It exceeds the ADJ-2 limit or is faster than its zone allows. Races that caused an injury don't count as the longest recent run |
| Swim | It is over 15% longer than the longest in 30 days |
| Strength | Weight is over 10% above the last completed weight, except for a single 5 lb step |

### Zones and base RPE

RPE runs from 1 to 10 and covers the whole session. Runs use the same bands, with zones set from threshold pace. Each step of a run in the library has the midpoint of its zone and is shown as its normal range, for example "RPE 3-4".

Swims have no zones. Each has a planned RPE, because swim speed is hard to control that precisely. They build distance, technique through drills, and the length and effort of sustained swimming. A pool swim also shows the race target pace: the swim target divided by the distance of the A race. It is only a reference and doesn't change the workout (GOAL-8).

| Zone | % FTP | Normal RPE at 45-119 min | Base midpoint |
|---|---|---|---|
| Recovery | up to 55 | 1-2 | 1.5 |
| Endurance | 56-75 | 3-4 | 3.5 |
| Tempo | 76-90 | 5-6 | 5.5 |
| Threshold | 91-105 | 7-8 | 7.5 |
| VO2 max | 106-120 | 8-9 | 8.5 |
| Anaerobic | over 120 | 9-10 | 9.5 |

### Expected RPE

The same watts feel harder as a session gets longer, so the app calculates an expected RPE for each session and judges the difference.

| ID | Requirement | Priority |
|---|---|---|
| RPE-1 | **Duration.** For recovery, endurance and tempo work, the base midpoint is adjusted by total session time†: under 45 min, -1 for recovery and endurance; 45-119 min, 0; 120 min or more, +1. It is at least 1.5 | M |
| RPE-2 | **Intervals in one zone** use that zone's midpoint. Warm-up, cool-down and recovery between repeats don't count | M |
| RPE-3 | **Mixed zones** average the midpoints of the main-set blocks, weighted by minutes and by position. Position weight rises evenly from 1 at the start of the main set to 3 at the end†, so later work counts more | M |
| RPE-4 | **Result.** Difference = reported RPE - expected RPE. Below -1 is easier than expected; -1 to +1 is as expected; above +1 is harder than expected† | M |
| RPE-5 | **Far outside the normal range.** LOG-7 or LOG-8 applies when the difference is more than 4 either way†, or when a recovery or endurance session is rated 8 or higher† | M |
| RPE-6 | Every RPE-5 report and its reason is in the weekly review. It counts toward the weekly average like any other session and doesn't raise an adjustment limit | M |
| RPE-7 | If the reason given is injury or illness, PAIN-1 applies. Other reasons change nothing mid-week | M |
| RPE-8 | For the weekly average, a mixed session counts once, under the zone with the most main-set minutes; on a tie, under the higher zone† | M |

RPE-3 formula, for each main-set block *i*: `weight = 1 + 2 × (minutes before the block + half its minutes) / total main-set minutes`; `expected = Σ(minutes × weight × midpoint) / Σ(minutes × weight)`.

Worked examples:

| Session | Calculation | Expected | As expected if RPE is |
|---|---|---|---|
| Easy ride, 30 min | 3.5 - 1 | 2.5 | 2-3 |
| Easy ride, 60 min | 3.5 | 3.5 | 3-4 |
| Steady tempo run, 30 min | 5.5 | 5.5 | 5-6 |
| Easy ride, 3 h | 3.5 + 1 | 4.5 | 4-5 |
| Threshold 3 × 10 min | 7.5 | 7.5 | 7-8 |
| 20 min tempo, then 20 min threshold | position weights 1.5 and 2.5 | 6.75 | 6-7 |
| 20 min threshold, then 20 min tempo | position weights 1.5 and 2.5 | 6.25 | 6-7 |

The last two sessions contain the same work, but finishing with the harder block is expected to feel 0.5 harder.

### Weekly adjustment

The season plan already contains gradual progress. Once a week, the app averages the RPE difference for each sport and zone and proposes changes to upcoming weeks.

| Week's result | Adjustment |
|---|---|
| Easier than expected | Increase by 1.5 times the planned step†, within ADJ-1 and ADJ-2 |
| As expected, or RPE skipped | Follow the plan |
| Harder than expected | Repeat this week's level |
| 2 or more consecutive workouts† cut short or lowered as too hard | Cut time in that zone by 10%† next week, and explain why in the review |
| One workout cut short or lowered | Record it; no other change |
| Stopped for time or equipment | Record it; no change |

If more than one row applies, the most cautious counts.

| ID | Requirement | Priority |
|---|---|---|
| ADJ-1 | Weekly increases in existing sessions are limited to about 5% in intensity, duration or effort, or 10 minutes per sport if larger. A newly added session is exempt in the week it is added (see CAL-15), then counts as existing | M |
| ADJ-2 | A run session never increases week over week by more than 5 minutes or 10%, whichever is smaller | M |
| ADJ-3 | Only one of intensity or duration increases per zone each week | M |
| ADJ-4 | Larger reductions are allowed for recovery, taper, illness, injury and breaks | M |
| ADJ-5 | Every change is checked against the race goal, time split and longest useful session | M |
| ADJ-6 | The review shows before, after and reason. Each change can be approved, edited or rejected, or all approved at once. Strength increases apply without asking (STR-14). Color shows the direction, always with words beside it: green for a larger step than planned, yellow for staying at last week's level instead of the planned step, red for a decrease | M |
| ADJ-7 | A review can be answered all of Monday. Without an answer by midnight at its end, proposed reductions apply, any sport and zone rated harder than expected holds its level, and the existing plan continues elsewhere. Proposed extra increases, a new FTP or a new easy run pace don't apply. These changes are marked as automatic and can be undone | M |
| ADJ-8 | After a recovery week, the comparison is with the last normal week | M |

### Injury and running

Any abnormal pain that makes the user skip or cut short a workout counts as an injury. Its rating is the 0-10 value from LOG-4.

| ID | Requirement | Priority |
|---|---|---|
| PAIN-1 | If a workout is stopped for injury or illness, hard sessions in that sport are held and the app asks about it immediately. A ride-only device marks the ride instead, and the phone asks (SYS-21) | M |
| PAIN-2 | At a foot, knee or hip injury rated 4/10 or more†, or a rating that rises over 2 runs, the app offers a bike or swim instead of the next run | M |
| PAIN-3 | Running builds up through short, frequent, easy runs before speed is added | M |
| PAIN-4 | Run increases are held until the injury rating is 2/10 or less for a week† | M |
| PAIN-5 | The app suggests professional assessment if an injury lasts over 2 weeks† or affects walking | M |

### Tests and FTP

| ID | Requirement | Priority |
|---|---|---|
| TEST-1 | Bike: guided indoor ramp test or manual FTP. The ramp ends when the rider stops pedaling or their cadence collapses: resistance is released immediately, then the cool-down starts. No target goes above 200% of FTP. The app asks right after the ride, and the new FTP applies only once accepted. A ride-only device shows the result, which is accepted on the phone | M |
| TEST-2 | Run: 30-minute test or recent race, only after 4 weeks† of running with any injury at 2/10 or less. The user enters the distance and the average HR of the last 20 minutes, from the Laps feature of the watch. Once the result is accepted, each effort of a run shows its pace range | M |
| TEST-3 | Swim: 200 yd easy warm-up, then a 400 yd and 200 yd test (the same numbers in meters for a pool in meters), with the times from the laps of the watch. It follows progress and helps to estimate race time, but doesn't set a target. The result also gives the easy pool pace (P30) | M |
| TEST-4 | Tests are about every 8-12 weeks, after a recovery week, and never two in one week. A test counts as a hard workout. The run test doesn't follow a day that is hard on the legs | M |
| TEST-5 | There are no tests in recovery weeks, within 2 weeks before an A or B race†, or within 1 week of a C race† | M |
| TEST-6 | The app also calculates max HR, bike LTHR, easy run pace and a first FTP, and saves each only once accepted (details below) | S |
| TEST-7 | Max HR doesn't set a zone or a target. It only checks threshold HR and effort. Zones follow FTP, threshold values, RPE and the paces from tests. Heart rate is usually about 5 bpm lower on the bike than on the run, so that difference isn't treated as a problem | M |
| TEST-8 | Without an FTP, a ramp test is one of two first tests, in watts and with the same steps, end and cool-down as TEST-1 (details below) | M |
| FTP-1 | An increase is suggested after 3† threshold or VO2 rides in a row, finished at full intensity, feel easier than expected. Only indoor rides count, and the count starts again after every FTP change. It replaces a larger step for hard rides that week | M |
| FTP-2 | A decrease is suggested after 2† consecutive threshold or VO2 rides cut short or lowered as too hard. The review shows it beside the time cut of that zone, as a separate item | M |
| FTP-3 | Each FTP change without a test is limited to 3%† and needs approval, also a decrease: without an answer the FTP stays. It doesn't count as a test, so the next test stays on schedule | M |
| FTP-4 | After an increase, also from a test, the % targets of tempo, threshold and VO2 rides are lowered so that each zone restarts near its last completed watts. Easy rides keep their percentage | M |
| FTP-5 | Targets don't drop below the zone's lower edge. If that edge is over 3% above the last watts, time in zone is cut by 20%† | M |

**TEST-6, calculated values:**

- **Max HR:** the highest logged value, offered as soon as it is higher. Until there is one, an estimate from the user's age, marked as such (P31), which only a ramp test may lower.
- **Bike LTHR:** 5 bpm below Run LTHR, marked as an estimate, until it is entered (P32). It follows each new Run LTHR that is accepted.
- **Easy run pace:** the average of the easy runs of the last 14 days, from at least 2 with a distance. The weekly review offers it when there is none yet, or when it differs by at least 5 s per mile (P40).
- **After the first weeks (CAL-26):** the review offers an FTP from the strongest steady ride that felt easy, as if it was 75% of FTP, so that it comes out low, and as easy run pace the slowest easy run that felt as expected (P59).

**TEST-8, first ramp tests:**

- **Gentle:** starts at 50 W, 10 W more each minute, at most 200 W.
- **Standard,** for someone who rides regularly: starts at 100 W, 20 W more each minute, at most 400 W.

FTP is 75% of the best minute, as in P4, and applies only once accepted. If the ramp reached its limit, the app says that the FTP may be higher and suggests the normal ramp test next. A beginner gets the first test only 4 weeks after the first logged workout.

**FTP-4 and FTP-5, example:** the last threshold ride was 133 W, or 95% of a 140 W FTP.

| New FTP | Next threshold target | Change |
|---|---|---|
| 144 W | 92% = 132 W | About the same |
| 154 W | 91% = 140 W, with 20% less time | +5% watts, less time |

### Example workout: threshold

| Part | Duration | Target | At FTP 140 W |
|---|---|---|---|
| Warm-up ramp | 10 min | 50-75% | 70-105 W |
| Repeat 3×: work | 10 min | 95% | 133 W |
| Repeat 3×: recover | 5 min | 55% | 77 W |
| Cool-down ramp | 10 min | 60-45% | 84-63 W |

## 8. Load, recovery and long-term progress

### Load

Load is called **stress** in the app. It uses the TSS scale: 100 is one hour at threshold.

- **Indoor rides:** from recorded power. `stress = hours × (NP / FTP)² × 100`, with the FTP of that ride. NP (normalized power) is the fourth root of the average of the fourth powers of the 30-second rolling average power. A planned ride uses the planned watts. RPE doesn't change it.
- **All other sports:** hours × the stress per hour for the RPE. For strength, only the working time counts: 30 seconds for each set (STR-17), without the rest. Lower body counts double (STR-20). A log without sets counts a fifth of its time, because each set and its rest take 2.5 minutes. Between two whole numbers, values are interpolated evenly.

| RPE | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Stress per hour† | 20 | 30 | 40 | 50 | 60 | 70 | 80 | 100 | 120 | 140 |

- If RPE was skipped, the RPE the workout was designed for counts, and the result is marked as estimated.
- Stress is calculated from what was done, not from what was planned. A workout cut short uses the actual minutes and the expected RPE of the part that was done. If it was stopped before the main set, the expected RPE of the whole workout counts.
- An indoor ride without power readings uses the RPE table, marked as estimated.

| ID | Requirement | Priority |
|---|---|---|
| LOAD-1 | Analytics shows fitness (42-day† average stress), fatigue (7-day†) and form (yesterday's fitness minus yesterday's fatigue). Each day: `average = yesterday + (stress - yesterday) / 42`, or `/ 7` for fatigue, from 0 before the first workout | M |
| LOAD-2 | The load ratio, fatigue divided by fitness, is shown as context, not as a predicted injury risk. It is hidden for the first 42 days, when it is misleading | M |
| LOAD-3 | The share of training time that was easy, medium and hard is shown by the levels in UI-13. Each workout counts as a whole, by its RPE, or by its designed RPE if that was skipped | M |
| LOAD-4 | Power per heartbeat (NP / average HR) is shown for indoor rides with an average HR | M |
| LOAD-5 | The best average power for 1, 5 and 20 minutes is shown from indoor rides | M |
| LOAD-6 | Training time, distance or stress of each sport is shown for each week, or each day or month in the shortest and longest period. Indoor rides have no distance | M |
| LOAD-7 | The longest swim, ride and run of each week are shown, by time | M |

### Recovery and taper weeks

| Included | Excluded |
|---|---|
| Actual load, in 7-day and 42-day estimates | FTP suggestions and weekly adjustments |
| Injury, illness and body weight | RPE, progress and stall trends |
| | Baseline for weekly increase limits |

### Returning from a break

A **break** is counted separately for each sport. It runs from the first missed planned session to the day that sport is trained again. Normal gaps between planned sessions, recovery weeks and taper are not breaks. For example, if an injury stops only running, running restarts as below and the other sports continue. If all sports stop, each one restarts.

| Time off | Volume | Intensity |
|---|---|---|
| Up to 5 days | Full | Easy for as many days as were missed, then normal |
| 6-28 days | 50% for half as long as the break, then 75% for the same period | Easy until volume reaches 75%; bike targets and paces about 1% lower at 7 days, 3% at 14, 5% at 21 and 7% at 28. The saved FTP stays |
| Over 28 days | 33%, then 50%, then 75%, each for a third of the break, at most 4 weeks | Easy, then a new test before hard work |

- These stages follow Jack Daniels' guidance for runners. Using them for cycling and swimming is an assumption.
- If under 60% of the planned load was completed for 2 normal weeks†, the plan restarts from the volume that was really completed.
- After an injury, or an illness with fever or chest symptoms, the app asks whether the user is cleared to train before it schedules hard work.
- After a break, the rest of the season is rebuilt, and the app shows how the race goal is affected.

### Progress and stalls

| ID | Requirement | Priority |
|---|---|---|
| PROG-1 | FTP, W/kg, pace, HR at similar pace, swim pace and strength are tracked over time. HR at similar pace is one chart with a line for each minute of pace (9:00-9:59 per mile and so on), only for paces that were run | M |
| PROG-2 | The plan aims for gradual progress in every area, with the fastest in the priority sport | M |
| PROG-3 | The estimated race-time range is shown against the current race target and the goal time | M |
| PROG-4 | A stall is flagged when 2 or more metrics are flat or worse for 3 normal weeks† with at least 80% of training completed†. P44 defines what is compared and what counts as flat | M |
| PROG-5 | Stalls explained by missed training, injury, illness, travel or recovery weeks are not flagged | M |
| PROG-6 | A flagged stall asks the user to check sleep, nutrition, illness, stress and other recovery factors, at most once every 3 normal weeks. The plan stays as it is | M |

## 9. Reviews

| ID | Requirement | Priority |
|---|---|---|
| REV-1 | The weekly adjustment and review are made as Monday begins, for the week that just ended, and again after a late log (details below) | M |
| REV-2 | The review opens with a short overview: completed training time and stress, and one or two sentences on sleep, readiness, heart rate, weight, injury and effort, including any warning signs (P34). One more line, such as "3 notable workouts", opens the list of REV-8. Below it are only changes that need an answer, or that applied without one and can be undone (ADJ-7), moved race targets (GOAL-7), a stall (PROG-6) and equipment to check (GEAR-5) | M |
| REV-3 | Slight over- and under-performance is shown with the proposal it led to | M |
| REV-4 | Every change of the week is recorded, also those the page leaves out: strength increases and the planned steps in swim, bike and run. The monthly review counts them (REV-13) | M |
| REV-6 | After each planned recovery week, and once more after the A race, there is a monthly review made by fixed rules (details below) | M |
| REV-8 | The notable workouts of the week (P43) are listed: far-from-expected RPE with the reason given, a workout cut short with its reason, a missed long workout or test, an easy workout with an unusually high heart rate, and test and race results | M |
| REV-9 | Weekly and monthly reviews are in Reports, where all earlier ones stay readable (details below) | M |
| REV-10 | **Performance:** each PROG-1 value now, 4 weeks† ago, 12 weeks† ago and at the start of the season, with its trend up to 12 months back. Only normal weeks count, because a recovery week makes everything look worse. HR and swim speed are compared only between similar workouts | M |
| REV-11 | **Training:** planned and completed sessions, time and load of each sport, over the last 4† and 12 weeks†, and which sport falls short of its plan the most | M |
| REV-12 | **Race outlook:** how the estimated time range and the target of each sport moved, how far they are from the goal time, and which sport moved the estimate most. The goal time stays an aim, not a limit, and is entered in the app (SYS-17) | M |
| REV-13 | **Patterns:** increases, holds and reductions by sport and zone, the most common reasons for sessions that were cut short or felt far from expected, the history of injury, illness and breaks, and the user's notes word for word | M |
| REV-14 | The monthly review proposes and changes nothing. If there is too little history for a comparison, it says so instead of showing a trend | M |

**REV-1, Monday:** Monday is a rest day, so nothing is lost by waiting for an answer. If the rest day is on the weekend, Monday's workouts are as planned until the review is answered. Strength increases apply as Monday begins. A strength decrease that is approved before the first strength workout of the week changes that workout too; one that is already done stays as logged. The rest of the week follows the answers.

**REV-6, monthly review:** it shows what single weeks can't: where the season is going. It opens with up to three findings: the biggest gain, what is lagging (under 1% better, as in P44), and the most frequent obstacle. If the time to train holds back the level or the goal, one plain sentence says so (CAL-30). Then come REV-10 to REV-13, and short facts on weight, sleep and fueling. It doesn't repeat the weekly changes, stalls and notable workouts.

**REV-9, Reports:**

- Proposals are answered here too. While a weekly review waits, the Reports icon has a (!) badge, until it is answered or ADJ-7 applies at the end of Monday.
- There is a weekly and a monthly page, and the menu always opens the weekly one.
- The weekly page has the overview, then what waits for an answer, then what was answered, each closed to one line, then information, then earlier weeks.
- The monthly page has the newest review first, then earlier ones. A monthly review follows late logs for 7 days (P47) and needs no answer.

## 10. Content library

| ID | Requirement | Priority |
|---|---|---|
| LIB-1 | Workouts and drills come only from versioned, human-reviewed library files stored on the server. A device without a server uses the same files, which come with the app (SYS-24) | M |
| LIB-2 | Each workout is tagged with sport, zone, phase, duration range, purpose, and limits for injury | M |
| LIB-3 | Workouts are scaled by rule within their allowed range. Only values change, such as duration, watts, pace and weight. The structure, such as the number of intervals and the drills, stays as written in the library; a different structure is another library workout | M |
| LIB-4 | All thresholds and formulas are in one versioned rules file, and each decision records the version it used | M |
| LIB-5 | Each rule links to a short evidence note with source and confidence, which marks coaching conventions and assumptions | M |
| LIB-6 | Library and rules files are validated before loading. Invalid files are rejected, and the last good version stays | M |
| LIB-7 | Updated files are imported without changing completed workouts. Their effects on the plan are shown for approval | S |
| LIB-8 | Names, descriptions and drills are written for the athlete, in the tone of a professional trainer: direct, descriptive and short. They don't mention how the app is built or planned, and don't assume knowledge of it | M |

## 11. System and data

| ID | Requirement | Priority |
|---|---|---|
| SYS-1 | The server, its database, planning and rules run in Docker Compose. The server is optional: without one, the app plans and reviews on its own (SYS-24) | M |
| SYS-2 | Each device keeps all history and the plan for a year ahead. A ride-only device keeps only what SYS-18 gives it | M |
| SYS-3 | Sync is automatic when the server is reachable at home or by VPN | M |
| SYS-4 | Repeated syncs never create duplicates | M |
| SYS-5 | A plan change never overwrites a completed workout | M |
| SYS-6 | Conflicting log edits are shown to the user and never dropped silently | M |
| SYS-7 | The server requires a login and is never exposed directly to the internet. A ride-only device uses a code instead (SYS-19) | M |
| SYS-8 | A command on the server exports everything as CSV. The app has no export button | M |
| SYS-9 | Each version is published as a signed APK in a GitHub Release. Obtainium installs and updates it from the public repository on both devices, without a token | M |
| SYS-10 | The app shows the last sync time and warns about unsynced workouts before the weekly adjustment | M |
| SYS-11 | The database is backed up automatically each day† to encrypted storage. Those backups should be part of the server's off-site and offline backups | M |
| SYS-13 | All personal data is encrypted at rest: live database, backups and off-site copies. If encrypted storage is locked or missing, the server refuses to start and never creates an empty or unencrypted database | M |
| SYS-14 | All personal data is encrypted in transit | M |
| SYS-15 | On devices, data stays in the app's private storage, is excluded from Google and Samsung cloud backups, and health details stay out of logs and lock-screen notifications. The app warns that exported files are not encrypted | M |
| SYS-16 | The server is a plain Docker Compose stack behind an existing reverse proxy (see `docs/architecture.md` section 7) | M |
| SYS-17 | Personal values are entered at setup under "User stats" (UI-9), by typing them in the app. There is no import from a file. Races, time to train and the goal time count as personal. None of them belong in the repository, the APK, build logs, tests or GitHub issues | M |
| SYS-18 | Each device has a role, enforced by the server: full or ride-only (details below) | M |
| SYS-19 | A ride-only device is enrolled with an 8-digit code made on the phone. It works once, for 5 minutes†, and is void after 5 wrong tries†. The password is never typed on the tablet. A ride-only device can't change its role | M |
| SYS-20 | A ride-only device removes its copy of a ride only once the ride is safe on the server and in a backup (details below) | M |
| SYS-21 | A ride-only device shows and asks as little as possible (details below) | M |
| SYS-22 | The app connects only to the server that the user entered, over HTTPS, and contains no tracking (details below) | M |
| SYS-23 | A device without a server can save everything in one encrypted backup file (details below) | M |
| SYS-24 | A device without a server plans and reviews on its own. Settings can disconnect a full device from its server, and erase any device (details below) | M |

#### SYS-18 to SYS-21: devices and ride-only tablets

**Full** is the phone, with everything. **Ride-only** is the tablet, which stays online and runs other apps. It gets only the indoor rides of today and the next 14 days† (name, steps, expected RPE and what a test result needs) and the FTP, and can send its own rides. It gets no weight, injury, illness, notes, history, reviews, profile, races, conflicts, exports, the purpose of a workout or the name of a custom one. A missing or unknown role is refused.

A ride-only device removes its copy of a ride only after the server confirmed the whole record and the checksum of its samples, and a verified backup has both. Unsent and unfinished rides are never removed. This is not a deletion (LOG-9): the ride stays on the server and the phone. A ride that was deleted on the phone is hidden on the tablet from its next sync, so its workout is open again. Before a tablet becomes ride-only, the app syncs, compares everything it holds with the server, makes a verified backup, and then asks the user. If a new code comes from another server than before while rides are still waiting, the tablet asks before it sends them there.

It doesn't ask why. A ride that stopped early or has an unusual RPE is marked "reason needed", and Home on the phone asks (LOG-6 to LOG-8). It offers only RPE and heart rates, on a built-in number pad. All its windows are blocked from screenshots, screen sharing and recording; autofill and content capture are off; numbers are marked as sensitive for accessibility services. There is no free text, export or sharing, and notifications say only "Ride in progress" or the sync status.

#### SYS-22: connection and privacy

The app connects only to the server address entered at login, or when enrolling a ride-only device. Another address needs a new login there.

If that is another server than before, also after a disconnect, and the device has any training, the app sends nothing there until the user has decided. It says how many entries that server has and how many of them are also on this device. If it has entries but shares none, it warns that the server may be someone else's. The choices are:

- **Move:** everything on this device is sent there, and what it has comes here. The login at the old server ends. This also works if the old server is gone.
- **Replace:** the device's own copy is replaced. The app first makes sure, as before a tablet becomes ride-only (SYS-20), that the old server has everything in a verified backup. Otherwise it changes nothing and says why.
- **Cancel:** the device stays with its server, and its login at the other one ends.

If Android doesn't already trust the server's certificate, the app shows the SHA-256 fingerprint of its root certificate once. After the user confirms it, the app saves it and trusts only that one for that address. Settings shows the fingerprint of the saved certificate, on both kinds of device. The app contains no certificate and names no server of its own.

There is no cleartext traffic, and certificates installed on the device are not trusted. There are no analytics, ads, crash reporting or Firebase. Only components that Android requires are exported. CI checks the permissions, exported components, dependencies, certificate and build settings of the release against a reviewed list.

#### SYS-23: backup file

Settings can save everything in one encrypted file, at a place the user chooses. The password has at least 12 characters and is not stored; without it nobody can open the file. After writing, the app reads the file back and compares it. A backup can be restored only at the first start, on a device without any data, and only by the same or a newer version of the app. It holds no login. With a server there is no such file, because the server makes the backups. After a disconnect it is available again.

#### SYS-24: without a server

The device makes the season plan, the weekly and monthly reviews, the race estimate and the equipment wear, with the same rules and library as the server and with the same results. It needs no network. It does so after a change, when a new day begins and about every 6 hours in the background, but not during a ride, and without changing a completed workout.

If an update of the app has other rules, the plan stays as it is until the user has seen the changes on Home and approved them (LIB-7). This is for one device: a ride-only tablet needs a server. Once a server is connected, its plan and reviews replace those of the device, and nothing is merged. The log is sent there, and the app asks once about earlier rides.

**Disconnect** in Settings ends the login of a full device. Everything logged stays on it, also what was not sent yet. The app says first that it then makes a new plan from the log, and that earlier reviews stay only on the server.

**Erase this device** in Settings, on both kinds of device, removes everything the app has on it and ends its login. The app first checks that the server has everything, as in SYS-20. If something would be lost, or there is no server to ask, it says so and erases only after a second, clear confirmation. Neither is possible during a ride.

### App screens

| ID | Requirement | Priority |
|---|---|---|
| UI-1 | The main pages are Home, Calendar, Analytics, Reports and Settings. The Workout page has no button: a workout is opened from Home or the calendar. Phone: a fixed bottom bar with icons only. Tablet: a menu that slides in from the left from a hamburger icon at the top left, with icons and names. The navigation is hidden during a ride. A ride-only device has only today's rides, the ride and Settings for the trainer and sync | M |
| UI-2 | Home shows the weekday and date, the weight card (WT-1), after a race its times (RACE-1), then one card for each unfinished workout of the day. Saving a log returns to Home: its card gets a check mark and leaves, and the others move up. After the last one of the day there is confetti for a moment. Nothing moves if Android's animations are off. At midnight, Home starts the new day | M |
| UI-3 | A workout card shows a short description, the duration, a small effort graph and icons for the sport, the difficulty and, for a bike workout, the place. An open-water swim has an extra icon; a pool swim has none. A brick is one card, green above red, and stays until both parts are logged. The card's background shows the sport: run red, swim blue, bike green, strength yellow. Text and graph colors are the same on every card | M |
| UI-4 | Every effort graph has a fixed scale of RPE 0-10, so height and color both show the effort and an easy workout stays low. Indoor rides convert each planned % of FTP to RPE with the zone table in section 7; other sports use roughly expected RPE. Standing rest is 0. Blocks touch, without gaps. Colors: grey 0-2, light blue 3-4, green 5-6, orange 7-8, red 9-10; a ramp blends from one to the next. The planned watts are in the instructions | M |
| UI-5 | The calendar scrolls by month over two years, one back and one ahead, with weeks from Monday and the morning workout on top. Completed workouts have a checkmark and missed ones are dimmed. Days with injury or illness have a red background, travel days a blue one. Tapping a workout opens it, and holding it moves it (CAL-4). It replaces the list of past rides | M |
| UI-6 | Each calendar week ends with one line: total time and stress (section 8). A coming week shows what is planned, the current and past weeks only what was done. Tapping it shows them for each sport. It doesn't take more room than the days | M |
| UI-7 | A workout has two tabs, "Workout" and "Log" (details below) | M |
| UI-8 | If no workout is left today, Home says: "All of today's workouts are done. Enjoy and get some rest." On a day without any, it says that it is a rest day | M |
| UI-9 | Settings has "User stats" with all personal values and logs (details below) | M |
| UI-10 | Analytics shows charts over a week, a month, 3 months or a year, chosen from a drop-down menu. Icon buttons for swim, bike, run, strength and body filter the charts in any combination; with none chosen, all are shown. Charts: the PROG-1 values, weight, sleep, the race estimate, and LOAD-1 to LOAD-7 | M |
| UI-11 | RPE is rated on a 1-10 slider titled "How hard was the session?", by sliding or tapping a number. It starts unrated and can be cleared (LOG-5). This slider and "How hard should it be?" of a custom workout have the colors of UI-4 | M |
| UI-12 | Durations are shown as "1 hr, 5 min", or "45 min" below an hour | M |
| UI-13 | The difficulty of a workout is shown as one, two or three bars, and its place as an icon (details below) | M |
| UI-14 | The first start is a short guide that leads to a plan (details below) | M |
| UI-15 | There is one setting for units, US or metric, and one for the pool: 25 yd, 25 m or 50 m (details below) | M |
| UI-16 | Settings has "Appearance": dark, the default, or light. It is saved on each device. In both, text has a contrast of at least 4.5 to 1. In the light look, the edges of cards and boxes, icons and graphs have at least 3 to 1. There, the page is the lightest, cards are darker and buttons darker again. The ride screen is always dark (VIEW-8) | M |
| UI-17 | The page of a workout, the page to add or change one, and the page of a strength exercise have a rounded frame in the color of the sport (UI-3), like the border of a trading card. A brick has both of its colors | S |
| UI-18 | The first start ends by offering a guided tour of the app (details below) | S |
| UI-19 | On a day with a workout, notifications remind of it (details below) | S |

**UI-7, workout page:** the first tab starts with a graph of the expected effort, then says what to do. The calendar always opens the first one; Home does so the first time that day, and later opens the log. An indoor ride always opens the first one, with Ride, and makes its own log; its Log tab is for a ride without Opeka. A workout of a later day has no Log tab. Save is at the end of the page and doesn't float over it.

**UI-9, User stats:** the equipment (GEAR-1), a log of all injuries and one of all open-water swims, date of birth, gender, height, weight, FTP, paces, heart rates and the other values in section 2. It always shows the current values. A change applies from that day, and old values stay in the history. FTP and paces still change only by an edit, a test or an approved suggestion. The longest recent swim, ride and run come from the logged workouts of the last 14 days, without asking: a ride by time, the others by distance. After a break the last values stay, with how many days ago the last one was.

**UI-13, difficulty and place:** easy is an expected RPE below 5, medium from 5 to below 8, hard from 8. A test is always hard. A brick has one for both parts, their average by time. This is only for display: the plan still counts threshold as hard (P11). A bike workout has a house for indoors or a sun for outdoors. Of the swims, only open water has an icon of its own, because the pool is the default. The icons are used in the calendar, on cards and on the Workout page. On a phone, the calendar shows the bars instead of the duration. A brick has one icon of two halves in the calendar: the bike on green above the runner on red.

#### UI-14 and UI-18: first start and tour

On a device without an FTP, the first start asks, in this order:

1. The level (CAL-19), with the days and sports of the first week it leads to, from Monday to Sunday.
2. The A race with its date and course, a distance without a date, or no race (CAL-20).
3. The four times to train.
4. Pool pace, FTP and easy run pace, each with "I don't know" (CAL-26). Without an FTP, rides go by feel (RIDE-12).
5. Unless the user is a beginner, whether they trained about as much last week (CAL-24).
6. Symptoms such as chest pain or dizziness, and heart, kidney or metabolic disease. It advises seeing a doctor if anything applies, and stores nothing of it.

It then compares using only this device with using the user's own server, and ends on Home with a workout for today (CAL-25). If race, level and time don't fit together, it says so (CAL-29). Each page has one idea, a picture, few words and large buttons, of which the main one stands out. Answers are saved only at the end.

A device that joins a server skips the questions. Until there is a plan, Home lists what is still missing for it, which can be hidden. A device that already has an FTP doesn't show the first start.

The tour is offered at the end. It runs automatically and speaks, with the voice of Android; without one, it only shows its text. Each step first shows and explains the page that is open. Only when that is done does a ring close in on the button for the next page, and Opeka taps it. It covers Home, a workout and its log, the calendar and how to change it, Analytics, Reports and Settings, in short sentences, with examples that are not saved. It can be paused, muted or skipped at any time, and moved back and forward. It works on a phone and a tablet, upright and sideways. With a screen reader, it waits at each step. Settings can show it again. It doesn't appear during a ride, on a ride-only device or after a restored backup.

**UI-15, units:** a new device starts with the units of the phone's region; one that was already in use stays on US units and a 25 yd pool. Both settings are user stats, so they sync, and the server writes its texts in them. Changing them changes no logged value: distances stay in meters, and a weight keeps the unit it was entered in. Exercises that exist keep their unit. Swims planned in meters take the same time as in yards, rounded to whole lengths (P58).

**UI-19, reminders:** a notification at 8:00 says what the workout is, how long it takes and what it is for, and nothing else. If a workout is left at 18:00, there is another. Neither says or implies that something was missed or isn't finished, and there are no notifications about missed workouts or trends. There are none during a ride, during an illness, or on a ride-only device (SYS-21). Home offers reminders once if Android's permission is missing, and Settings can turn them off. If Android hides private content on the lock screen, they say only "Workout today". They need no network.

### Offline use

On a device without a server, everything in this table works offline except the login (SYS-24). A ride-only device works offline for its downloaded rides, RPE and heart rates; the rest of this table is for full devices.

| Works offline | Needs the server, if there is one |
|---|---|
| Run a downloaded ride and adjust it mid-ride; add, move, change or remove planned workouts | First login |
| Log, correct or delete logged workouts, weight, sleep, injury, illness or travel; add or change a workout for today | Permanent exercise changes |
| Swap a strength exercise for today; add, change or discard equipment | Reviews and approvals, also of equipment; current miles |
| View cached plan and history | Recalculated plan and targets |

Main records: profile, race, availability, goal, FTP and pace history, test, plan version, planned workout, custom workout, completed workout, ride samples, exercise, strength sets, body weight, sleep score, weight phase, injury/illness/travel, break, library item, rules version, weekly adjustment, weekly review, monthly review, equipment.

## 12. Documents

| Document | What it contains |
|---|---|
| `docs/requirements.md` | This document |
| `docs/development.md` | Project rules, tools, commands, conventions and writing style |
| `docs/architecture.md` | Database, API, sync and conflict handling, releases |
| `docs/trainer.md` | Bluetooth FTMS commands, reconnection and ERG safety |
| `docs/setup.md` | Building the app and installing the server |
| `docs/operations.md` | Backup and restore, updates, recovery |
| `docs/screens/` | Sketches of the ride screen and of the overlay of the 3D ride view |
| `docs/assets.md` | Source, license and download date of each 3D asset |
| `docs/rules.md` | Every threshold and formula, with an ID and worked examples. The values are in `library/rules.yaml` |
| `docs/evidence.md` | Source, finding and confidence behind each rule |
| `docs/roadmap.md` | What is planned |
| `CHANGELOG.md` | What changed in each release |
| `library/workouts/`, `library/drills/` | Bike, run, swim and brick workouts, tagged, and swim and run drills |
| `scenarios/` | Simulated seasons with expected results |

## 13. Acceptance tests

### Rides and sync
- [x] A 60-minute ride finishes with Wi-Fi off and syncs later.
- [x] Bluetooth drops mid-interval; the ride recovers without losing data.
- [x] The app is force-closed mid-ride and can resume.
- [x] The plan changes on the server while the phone logs offline; both survive.
- [x] A deleted workout disappears from both devices and all totals, stays on the server marked as deleted, and doesn't return after a sync or restore.
- [x] An unused custom workout is gone after midnight; one with a started ride is kept.
- [x] The database is restored from backup.
- [x] With encrypted storage locked, the server refuses to start and writes nothing; the app keeps working offline and syncs once storage is unlocked.
- [x] A new GitHub Release updates the app through Obtainium without losing local data.

### Season plan
- [x] Setup creates every workout from the start date through race day, within daily limits.
- [x] A late start shortens base and never exceeds increase limits to catch up.
- [x] No week adds more than one workout compared with the last normal week, apart from one that had no room before.
- [x] A new third ride, added when the other two average 60 minutes, starts at 30 minutes with unchanged intensity.
- [x] Every milestone is reachable under ADJ-1, ADJ-2 and CAL-15, apart from up to 10 minutes of cycling from week 11 to 19.
- [x] A bike test 55 days after the last one still takes place.
- [x] A single daily workout is placed in the morning.
- [x] No test falls in a recovery week or too close to a race.
- [x] No training is scheduled on the day before the A race.
- [x] No week has more than one outdoor bike changeover.
- [x] Swims stop growing at 3,000 yd and shift to speed and technique.

### Adjustments
- [x] No workout changes mid-week without injury, illness, a break or an edit by the user.
- [x] One ride cut short changes nothing; two in a row as too hard lower the next week, with the reason shown.
- [x] A skipped RPE follows the plan.
- [x] A sustained FTP rise makes the bike target faster at the next review; one unusually good ride does not.
- [x] A long break makes the affected targets slower and does not raise any weekly limit.
- [x] An unanswered review applies reductions and holds, but no extra increases.
- [x] The worked RPE examples in section 7 give the values shown.
- [x] RPE 8 on a 60-minute easy ride asks for a reason; RPE 2 on a VO2 max ride asks for confirmation; neither exceeds a weekly limit.
- [x] A 30-minute run grows to no more than 33 minutes; a 60-minute run to no more than 65.
- [x] Raising FTP from 140 to 144 W keeps the next threshold ride near 133 W.
- [x] A new FTP does not alter completed rides.
- [x] A recovery week changes 42-day load but not FTP suggestions or trends.
- [x] A 14-day break lowers volume and intensity.
- [x] Swimming once a week as planned never counts as a break.
- [x] A running injury rated 4/10 offers a bike or swim instead of the next run.
- [x] "Approve all" applies every proposal; rejecting one changes nothing.

### Race estimate
- [x] A race 5% slower than its estimate makes the next estimate 5% slower.
- [x] A race from before the first FTP entry is saved and changes no bike estimate.

### Strength
- [x] A completed lift goes up 5 lb, and a missed workout changes nothing.
- [x] Three sets of 5 when 8 were planned keep the weight, however often it happens.
- [x] One failed week keeps the weight; a second in a row takes off 5 lb; a third doesn't take off another 5 lb.
- [x] Skipping the last exercise repeatedly is flagged in the weekly review; missing whole workouts for travel is not.
- [x] An offline exercise swap updates history after sync and leaves next week unchanged.

### Equipment
- [x] A shoe of 400 miles asks at 320, and after "Still good" not before 345.
- [x] An indoor ride adds miles to the chain and none to the tires.
- [x] Deleting a run takes its miles off the shoe.
- [x] A discarded shoe is gone from the run log and its name from the database.

### Library
- [x] Every generated workout traces to a library item and rules version.
- [x] An invalid rules file is rejected and the last good version stays active.

### Monthly review
- [x] It appears after each planned recovery week, once that week's weekly review is there, and once more after the A race. An extra recovery week makes none.
- [x] Each PROG-1 value is compared with 4 weeks ago, 12 weeks ago and the start of the season, from normal weeks only.
- [x] Where there is too little history, it says so and shows no trend.
- [x] Planned and completed sessions, time and load match the logs and the plan, for each sport.
- [x] The estimate and each target are shown against the goal time, with what moved them.
- [x] The user's notes appear word for word, and the reasons and changes are counted correctly.
- [x] It asks for nothing, and making it changes no plan, target or log.
- [x] Other numbers of weeks chosen in Settings apply to the next monthly review.

### Virtual ride view
- [x] The slope examples in VIEW-6 hold, also for ramps, repeats and a changed intensity.
- [x] Start and finish are right with and without a warmup, a cooldown or roles.
- [x] The same seed and workout always give the same road.
- [x] Pause, disconnect and resume keep the position matched to workout progress.
- [x] Killing the 3D view mid-ride loses no samples and shows the standard screen.
- [x] Force-closing the app during 3D offers Resume, and turning 3D back on rebuilds the same world.
- [x] With 3D off, the ride screen behaves exactly as before.
- [x] Everything works in airplane mode, apart from the Bluetooth connection to the trainer.
- [ ] A 90-minute ride in the city on a rainy night, with the tablet charging, stays smooth.
