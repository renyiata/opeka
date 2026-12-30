# Opeka requirements

Version 0.45 · 2026-12-30 · Owner: [name]

**M** = must, **S** = should, **L** = later. † = starting default, adjustable in settings.
Changes since 0.4 are listed in section 14.

## 1. Purpose

An app that helps triathletes build training plans that fit their races, their time and their current fitness. It plans swim, bike, run and strength through race day, logs every session, and runs indoor bike workouts. It spends limited time where it improves results most, while limiting injury risk. "I" in this document is the athlete who uses it.

The main aim is to get much better at swimming, cycling and running and to improve overall health. The race goal supports that aim; it does not replace it.

### Decided

- The NAS is the source of truth and runs all planning and rules. No cloud account is needed to use the app. GitHub is used only to store code and deliver updates.
- The Android app logs workouts and runs indoor rides from cached data.
- The full season is planned at setup and adjusted once a week, with my approval. ADJ-7 says what happens if I don't respond.
- Single workouts never change the plan, except for injury, illness, an extended break, or in the first weeks of a new user (CAL-26).
- Fixed rules set all targets. Workouts and drills come from a reviewed library. No AI writes or decides anything.
- There are no fixed minimum, maximum or target numbers for watts, pace or strength. Every session must be reasonable for my current ability.
- Watch data, including HR, is typed in after the workout.

**Out of scope:** social features, multiplayer or online virtual worlds, GPS recording, live HR, calorie logging, AI or LLM features of any kind, iOS, multiple users, dedicated transition training.

## 2. Profile and goals

My health, body, injury, fitness and past-race details are **not in this repository**. They are entered in the app at setup (SYS-17). FTP 140 W and other figures in examples are sample values.

My race names and dates, the hours I can train and my goal time are not here either. They are entered in the app, stored only on my devices and the NAS. A season has at most one A race, over a Sprint, Olympic, 70.3 or 140.6 distance, and any number of B and C races (CAL-16, CAL-19).

Entered at setup: date of birth, gender, height, FTP and test date, pool pace, easy run pace, longest recent swim and run, open-water experience, max HR, threshold HR for the bike and the run, body weight and target, injury history, past races with their splits, races, time to train, goal time, starting race targets, current training, and strength exercises with sets, reps and weights.

Units: miles, feet, lb and min/mile, or kilometers, meters, kg and min/km. The pool has its own unit: 25 yd, 25 m or 50 m (UI-15).

### Race target

**The goal time is an aspiration, not a limit.** I enter it for the whole race, and it never overrides safe training. The race target moves. Each week the app recalculates a target for each sport from my current fitness and the progress I can safely make before race day. The starting targets are my realistic guess for race day, as the time of each whole leg. They and the last-race splits are entered at setup, with a fixed allowance for transitions.

| ID | Requirement | Priority |
|---|---|---|
| GOAL-1 | At each weekly review, recalculate the race target for each sport from current fitness and the progress possible by race day within all limits. Start from the targets entered at setup | M |
| GOAL-2 | Never exceed a safety or increase limit to reach a target; move the target instead and say so | M |
| GOAL-3 | Leave room in the season for lost weeks. Never compress later weeks to catch up | M |
| GOAL-4 | Show estimated race time as a range: expected conditions, and poor conditions (heat, poor fueling, reduced training) | M |
| GOAL-5 | Use bricks and the B and C races as transition practice; schedule no separate transition sessions | M |
| GOAL-6 | Move targets in either direction, and separately for each sport. Use tests, approved FTP or pace changes, and the trend over the last 3 normal weeks†. A single good or bad session never moves a target. The entered target stays until a second test or an approved change shows a trend (P46) | M |
| GOAL-7 | Show the old target, new target and reason in the weekly review, and keep the history. Moving a target changes no workout by itself; workout changes still follow ADJ-6 and ADJ-7 | M |
| GOAL-8 | Base every workout on current FTP, pace and recent training, never on the race target | M |
| GOAL-9 | If the expected race time is slower than my goal time, say so plainly and show which sport offers the most safe improvement | M |

## 3. Hardware

| Item | Value |
|---|---|
| Trainer | Wahoo KICKR CORE 2 |
| Bike | Road bike without a power meter |
| Watch | Any that shows heart rate; values are typed in |
| Ride devices | Android tablet and phone |
| NAS | A Linux server with Docker |

## 4. Season plan

### Calendar

Weeks are counted back from the A race I enter, which is in week 39. A late start shortens the base phase.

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
- **Test weeks†:** bike 1, 13 and 25; swim 5, 17 and 29; run 9, 21 and 33. Never two tests in one week. Skip a bike test if the last one was less than 7 weeks ago†. A recent test entered at setup counts, so week 1 may have no bike test.

### Milestones†

These are upper guides, not promises. If safe limits can't reach them, lower the milestone and the peak. Weekly cycling may be up to 10 minutes below them from week 11 to 19, because the third ride starts short and grows evenly.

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

| ID | Requirement | Priority |
|---|---|---|
| CAL-1 | Generate every workout from the app's start date to race day, including tests, recovery weeks, races and taper, and go on from there so that there is always a year of it (CAL-28) | M |
| CAL-2 | Support general fitness when there is no race (CAL-20) | S |
| CAL-3 | Fit sessions within daily limits; never fill time just because it is available. My time to train is the last word, also in the week of the A race: nothing in the plan is ever longer. Only a workout I add or edit myself can be | M |
| CAL-4 | Let me add, move, edit or remove any workout from today on. To move one, I hold its card in the calendar for 0.2 seconds and drag it to another day, today or later, also in another week, or to another place in its day, which changes the order. While I drag it, the other cards make room and an open gap shows where it lands. It lands there on another day too, unless I then choose another part of the day. Holding it without moving it offers Edit and Delete. Tapping the free part of a day offers to add a workout or to log an injury, illness or travel; for a day before today, only the log. A window then shows the old and new day, morning or evening, and every rule of the plan or limit of my time to train that this breaks. To remove one, its page and its edit page have a trash can at the top right, which asks first; it can be put back. The calendar, and the page of a workout opened from it, also ask whether to move, change or delete only this one or all of its kind (CAL-31). The date of a workout is chosen in a small calendar. Both parts of a brick move and go together. A broken rule that I confirm is an approved exception: no other workout changes to make up for it, and neither a new plan nor the weekly adjustment undoes it | M |
| CAL-5 | Never stack missed workouts onto later days. A missed workout can be logged, but not moved | M |
| CAL-6 | Schedule recovery every 4th week† and a full rest day on Mondays, or on the day of CAL-21. Nothing is planned on it, not even strength | M |
| CAL-7 | Avoid hard runs or rides the day after heavy leg work, and keep an easy day between the hard run and the hard ride, except in the week of the A race, where both are short. The day before a hard or long run has no run, hard ride or lower-body strength, wherever the week allows it | M |
| CAL-8 | Give the B race 3-5 easier days† beforehand; treat the C race as training; add recovery after both | M |
| CAL-9 | Include bricks from Build, normally Sunday, with 10-20 minute runs†; long run on Saturday. Each part of a brick is logged and rated by itself. For a Sprint or Olympic, bricks are always easy, and 10-15 or 10-20 minutes† of a run of that week move behind the long ride, so the week has no more running (P57) | M |
| CAL-10 | Include swim and run drills from the library | S |
| CAL-11 | A workout without room on its day goes to another day of the week that suits it (CAL-27). Prefer mornings; use evenings only when workouts outnumber free mornings; count a brick as one workout. On a day with several workouts, the one most likely to injure me comes first: run, bike, swim, strength | M |
| CAL-12 | Begin the full weeks of the plan on a Monday (before that, CAL-25), from the workouts I logged in the calendar week before it, never more than the first week of the milestones. Until that Monday, every new log updates it. My longest run becomes the long run when a second one is added. Add at most one workout per week compared with the last normal week, apart from the first one of each sport (CAL-27). A workout that had no room in a week may come back in the next one on top of that. Nothing about earlier weeks has to be entered | M |
| CAL-13 | No training the full day before the A race or the evening before B and C races | M |
| CAL-14 | Plan 2-3 open-water swims before the C race, only on weekends, combined with other training | S |
| CAL-15 | Start a newly added weekly session at 50%† of that sport's average session duration (at least 15 minutes†). Intensity and pace carry over unchanged. Strength is exempt: it has all its exercises, sets and reps from the first session, at weights I enter carefully (60-70% of my predicted max) | M |
| CAL-16 | A season ends on the day of its A race, and the next one starts the day after. Each season has at most one A race and any number of B and C races, all entered by me. The plan after the race is there from the start (CAL-28). While no A race is coming and I haven't chosen what I train for (CAL-20), show a (!) badge on the Settings icon (on the tablet, also on the menu icon) and ask for the races of the season there. Races of earlier seasons stay | M |
| CAL-17 | After the A race, start with active recovery that depends on the days since the race. Then build up again from the fitness and volume I had before the race. A few weeks with much less volume are fine; there is no long off-season. P56 has the values: days without training and without a run, then one to four easy weeks, no strength in the first of them and half the sets in the second. My FTP stays, with a test in the first normal week. If I say on Home that I didn't start, there is no recovery | M |
| CAL-18 | Each season builds on the fitness at the end of the one before and never starts from zero. It starts at 75% of the time of my last full week before the taper, and grows within the usual limits. Without a next A race, the same distance goes on without a date (CAL-20, CAL-28). With one that is further away than its plan, the time stays at 75% until week 1 of that plan, with one hard ride and one hard run a week. If the next A race is within 12 weeks, the recovery comes first and the taper has 2 weeks (P56) | M |
| CAL-19 | Plan for my level and the distance of the A race. Levels: beginner, intermediate (used without a choice) and advanced. They set the first week, how fast workouts are added and how fast time increases (P50). Distances: Sprint, Olympic, 70.3 and 140.6. They set the highest week and the longest sessions (P49), the same for every level. The app fills in the usual course of a distance, and I can change it. My level goes up by itself (CAL-30). A beginner has no hard work in the first 8 weeks†. The 70.3 plan at the intermediate level stays as it was, except for STR-21 and CAL-27 | M |
| CAL-20 | An A race is optional. Without one, I choose a distance or "No race". For a distance without a date, first build up to its longest sessions, then add speed. Without a race, increase as slowly as for a beginner, up to the time I have and at most the 70.3 week. Both go on without an end or a taper (P54, CAL-28). Another level, distance or kind of goal starts a new plan on the next Monday, from what I trained last | M |
| CAL-21 | Rest days: a beginner has at least 2 a week. The other levels have at least 1, in every week. They fall where I have the least time: if the weekend has less than a weekday, the rest day moves to Saturday and the long sessions to weekdays (P52) | M |
| CAL-22 | Take the time zone from the phone, and the hemisphere from the time zone. Never ask for the location | M |
| CAL-23 | If the A race is too close for its distance, never speed up. Say so (CAL-29), and show how long the longest ride and run get by race day. Too close is under 8 weeks for a Sprint, 12 for an Olympic, 20 for a 70.3 and 28 for a 140.6†, for a beginner under 12, 18, 30 and 42† | M |
| CAL-24 | A plan needs only a goal, the four times to train and how I start. Without a workout logged in the week before, the app asks whether I trained about as much last week as my level's first week: yes starts with that week, no with a beginner's. A beginner is not asked. A logged week can only add to the answer, and the answer counts only for a plan that starts within a week of it. FTP, easy run pace and pool pace are optional: rides go by feel (RIDE-12), runs by time and effort, and swims use the pace of my first logged pool swim with a distance, before that 3:00 per 100 yd (P55). A value I enter always wins | M |
| CAL-25 | After the first start (UI-14), the plan begins the same day, whatever weekday it is. Until the first full week on the next Monday, it takes the days that are left from that first week, so they are like it in kind and amount, and all easy. If nothing falls on the first day, the last workout of the days before moves there, or the next one moves forward, also onto a rest day. On a kind of day without any time to train, that day stays free. These days change nothing about the full weeks | M |
| CAL-26 | A new user who doesn't know their pool pace, FTP or easy run pace starts carefully in that sport until two full weeks are over: 10% less time than their level, and nothing hard†. A workout that felt harder than expected by more than 1 makes the next one in that sport 10% shorter, by more than 4 20% shorter†. Two in a row that felt easier bring back the usual time, never more. The change is made right after logging, and Home says what changed, with an undo. An unrated workout changes nothing. Entering the value ends the careful start in that sport. The weekly review leaves these sports alone until then (P59) | M |
| CAL-27 | Every week has at least one swim, one ride, one run and one strength workout for the whole body before any sport gets a second one, at every level and from the first week. If a workout has no room on its day, it moves to another one, gets shorter, or takes the place of the second workout of another sport. Strength gets fewer sets. If my time is too little for all four, they take turns, and the monthly report says so. The exceptions are the week of the A race and the recovery after it (P60) | M |
| CAL-28 | The plan always reaches a year ahead. Each finished week adds one at the end, without asking. After an A race come its recovery (CAL-17) and then the next A race I entered or the same distance without a date, from 75% of the time before (CAL-18). On the Monday after the race this is planned again, from what I really did. A week more at the end changes no other week (P61) | M |
| CAL-29 | If my race, level and time to train don't fit together, Opeka says so when I enter them: what is likely (a slower race, or more strain than my body is ready for) and what would fit better. I can always continue anyway; my word counts. The plan stays careful: it never speeds up and never goes over my time. Too little time is under 80% of the distance's highest week or of its longest ride† (P62) | M |
| CAL-30 | My level goes up by itself: from beginner to intermediate after 6 good months, and to advanced after 12†. A week counts as trained with at least half of its planned workouts logged. One or two missed weeks in a month are fine; more take back one month, and a whole missed month starts the count again. A level never goes down by itself. Weeks in which I am ill, injured or travelling don't count. The next plan begins on a Monday with what I trained last and adds at most one workout in two weeks. Home says so, and I can undo it. If the first week of the next level doesn't fit my time to train, the level stays, and the monthly report mentions it as a plain note, never as a request (P63) | M |
| CAL-31 | From the calendar, I can add a workout once or for every week, and move, change or delete one workout or all of its kind: the same sport on the same weekday from that day on. Moving all of them by dragging one, within its week, keeps what each of them is. A workout that has no more of its kind can become one of every week. New days, lengths and efforts then apply to all of them. They are shorter in recovery and taper weeks, by the same share as the plan, and there are none in the week of an A race or the recovery after it. If a weekly workout meets a planned one, I choose for all days: add it, replace the planned one (first one of the same sport), leave out those days, or cancel. Races never change this way, and a test only after a warning. Weeks that are added later get them too | M |

### Time split between sports

| ID | Requirement | Priority |
|---|---|---|
| TIME-1 | Estimate race time per sport from fitness, body weight and course | M |
| TIME-2 | Rank sports by estimated race minutes saved per training hour | M |
| TIME-3 | Give more time to the highest-ranked sport; maintain or slowly progress the others. Swimming takes part like the others: it can gain or give time (P35) | M |
| TIME-4 | Keep a maintenance frequency: 1 swim, 2 bikes, 2 runs per week†, unless injured or tapering | M |
| TIME-5 | Recalculate every 4 weeks† and after tests; show the reasoning. The plan follows it through the weekly review, only with my approval | M |
| TIME-6 | Limit run growth by injury risk, even when running ranks highest | M |
| TIME-7 | Stop extending sessions at a useful length, then develop speed, technique and efficiency | M |

### Race results

| ID | Requirement | Priority |
|---|---|---|
| RACE-1 | A race keeps how it went: the times of the swim, T1, bike, T2 and run. On race day and for 3 days after it, Home asks for them. They can be entered or corrected at any time in User stats | M |
| RACE-2 | User stats lists past races with their date and times. Past races from before the app can be added. The earlier "last race" values fill in the first one | M |
| RACE-3 | Correct the race estimate of each sport by my real times: real time divided by what the formula gives for my FTP, paces and weight on that race day. Average the 3 newest races of the last 24 months, and change the estimate by at most 15%. Without a weight on race day, use the newest one before it. Leave out a sport if my FTP or pace then is unknown. A bike leg within 10% of 56 miles counts in full. A shorter one is ridden harder, so it is compared at 100% of FTP up to 15 miles and at 95% from 20 to 30 miles, changes the estimate by half the difference, and counts only until a full one does. Ask me to check a time that is more than 15% off | M |

The estimate uses today's fitness and is shown in Analytics: expected and poor conditions for each sport, the total, my goal time and which sport saves the most time (TIME-2). It never changes a workout.

Longest sessions†: swim 3,000 yd, bike 3.5 h, run 2 h for a 70.3. Sprint: 1,500 yd, 1.5 h, 1 h. Olympic: 2,500 yd, 2 h, 1.25 h. 140.6: 4,200 yd, 5.5 h, 2.5 h.

### Indoor and outdoor rides

| ID | Requirement | Priority |
|---|---|---|
| BIKE-1 | Default to indoors; plan an outdoor ride every 2-3 weeks† from late March to late October. In the week of any race, every ride is outdoors | M |
| BIKE-2 | Allow at most one outdoor changeover per week, there and back; remind me to clean the bike before it returns to the trainer | M |
| BIKE-3 | Set outdoor targets by RPE, with HR as a secondary check (P29); outdoor rides never trigger FTP changes | M |
| BIKE-4 | Winter: if I choose indoor rides, every ride from October to March is indoors, or from April to September south of the equator (CAL-22). If I turn it off, outdoor rides are planned all year. Without a choice, the dates of BIKE-1 apply, and in the south those of its winter. Rides in the week of a race stay outdoors | M |

## 5. Logging

| ID | Requirement | Priority |
|---|---|---|
| LOG-1 | Log any session in under 30 seconds† | M |
| LOG-2 | Prefill the duration, and the distance of a workout planned by distance, from the plan or the custom workout. What I save counts as real, also if I didn't change it. Durations saved before version 1.1 without a change stay marked as estimated and are never a pace. Every other field starts empty and is optional | M |
| LOG-3 | Allow later corrections. A workout belongs to the day it was done. A missed planned workout can be logged on any later day by opening it in the calendar. A future workout can never be logged. Unplanned workouts follow CUST-1 to CUST-7 | M |
| LOG-4 | Log injury, illness or travel on one page, "Log Injury, Illness or Travel". Injury: date, location, severity (0-10) and notes. Illness: whether I have a fever or chest symptoms, and notes. Travel: start and end date only. An injury counts for its date, which is today unless I change it, and an illness for the day I log it | M |
| LOG-5 | Let me skip RPE | M |
| LOG-6 | A workout with more than 10% less time or distance than planned, whichever it was planned by, was not finished; anything else was. Only then ask why: too hard, injury, illness, time or equipment. Injury and illness change the plan. On a ride-only device, the Pixel asks (SYS-21) | M |
| LOG-7 | When RPE is far higher than expected (RPE-5), ask for a reason straight away: injury, illness, weather, stress, difficulty or other. On a ride-only device, the Pixel asks (SYS-21) | M |
| LOG-8 | When RPE is far lower than expected (RPE-5), ask me to confirm it, for example "Did this really feel like 2/10?". On a ride-only device, the Pixel asks (SYS-21) | M |
| LOG-9 | Let me delete a logged workout, one at a time, after a confirmation. The app never deletes one by itself. It disappears from both devices, all totals, Analytics and future reviews, and the app can't bring it back. The NAS keeps the data, marked as deleted. The workout it was logged for stays and, if it can still be logged, can be done again. Workouts can't be hidden | M |
| LOG-10 | Offer the highest HR as an optional field, for a test, a workout with a hard part (RPE 8 or more, such as hill repeats or VO2 max intervals), and one I rate 8 or more. Outside tests, no workout asks for lap values: a log has the average HR, and this one | S |
| FUEL-1 | For bike, run and brick workouts over 90 minutes†, show a reminder in the preview to bring and practice fueling, and offer optional fields for carbs (g), fluids (fl oz), sodium (mg) and a note. Use them in reviews and to estimate race fueling from experience | S |

"Requested" fields are shown first. None except the duration is needed to save.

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
| CUST-1 | A "+ New workout" button on Home, always there, and in the calendar adds an unplanned workout, for example on a rest day or after the day's workouts. On the page of an unfinished workout, a pencil at the top right changes it; on that of a brick, it asks which part: its times, efforts, template or sport. The same works for a later day. My version replaces a planned workout for that day only. Home cards don't have the pencil | M |
| CUST-2 | Both open the same steps: choose swim, bike, run or strength, then a template or "Custom". The templates are every workout of the library except bricks, tests included, and my own three strength workouts. Each is a closed card with its name, a short summary and the effort graph of the Home cards (UI-3), and one tap chooses it. A template has the values of my newest planned workout of its kind up to today. Without one, it is as long as my average workout of that sport in the last 14 days, or my longest for a long workout, within the range of the library, with its blocks as the plan would start them (P21). They come with the plan and work offline | M |
| CUST-3 | The library is visible only there, never on the default screens | M |
| CUST-4 | Show the workout on its day in the calendar and among today's workouts, with "CUSTOM - " before its name | M |
| CUST-5 | Custom workouts are for today or a later day, never for a past day | M |
| CUST-6 | If nothing was logged by midnight of its day, remove the custom workout everywhere, as if it never existed. A ride that was started has recorded data and is always kept | M |
| CUST-7 | Every custom workout has a duration and an effort, so its stress can be estimated: from the template, or entered by me. A custom swim asks for its distance; my pool pace turns it into time, as in P55. A custom run asks for its distance or its time, distance first; my easy run pace gives the time, and without one I enter it too. A custom indoor ride starts with one empty step, and I can add more, each up to 150% of FTP. An easier first step counts as warm-up, an easier last step as cool-down, and an easier step between harder ones as recovery. A custom strength workout is built one exercise at a time: name, with weight, bodyweight or for time, per side, sets, reps or seconds, weight, and a "Lower body" switch for work that counts double (STR-20). It has no weekly increase. A new exercise in it never changes my regular weights, strength score or list of exercises. Its duration and effort follow STR-17 | M |

### Strength

| ID | Requirement | Priority |
|---|---|---|
| STR-1 | Ask for exercises, sets, reps and starting weights at setup; never rotate exercises automatically. I have three workouts: Upper body A, Upper body B and Lower body. An exercise is done with weight, with bodyweight for reps, or for time (a hold), and may be per side, where one set is both sides together | M |
| STR-19 | On the page of my exercises, each workout is closed at first and shows how many exercises and sets it has. I change the order by dragging an exercise by its handle | S |
| STR-21 | With one strength workout a week, it is the whole body: lower and upper body together, with half the sets of each exercise, rounded up, and upper body A and B in turn. Those sets count in full for the next weights. If there is still too little time, it has fewer sets, and then one part of the body in turn (CAL-27). With two a week, one is lower and one upper body; with three, one lower and both upper. In a recovery week, one workout becomes one of its parts, so that it is easier too | M |
| STR-20 | In load and stress, count only the working time of strength (STR-17), and count lower body double, because heavy leg work can cause injuries on hard runs. In a workout with both, only the exercises for the lower body count double. Upper body is never doubled | M |
| STR-2 | Replace, add or delete an exercise for this workout only (offline), or permanently (needs the NAS, if I use one) | M |
| STR-3 | All sets and reps of an exercise completed at the prescribed weight: add its step to that exercise next week (STR-10), normally 5 lb, or 2.5 kg and 1 kg below 25 kg. An exercise for time gets 5 more seconds instead, and a bodyweight exercise 5% more reps, rounded down but at least 1, up to 50 reps | M |
| STR-4 | Otherwise keep the weight. Every set done and none more than 3 reps short of its target is a **near miss** (5 of 8 reps, for example) and never lowers the weight. An exercise for time is a near miss up to 5 seconds short. A set missed by more than that, a set not done, or the whole exercise skipped is a **failed week**. A missed workout or a recovery week between two failed weeks is ignored, so they still count as 2 in a row. A break of 14 days or more (STR-9) restarts the count. After 2 failed weeks in a row, subtract its step (STR-10), normally 5 lb, from that exercise the next week and start counting again, so the weight drops by about 10 lb a month at most | M |
| STR-5 | Workout missed: no weight change, unless STR-9 applies | M |
| STR-6 | Exercise skipped once, or swapped: no change to the original; track the substitute separately. Skipping it 2 weeks in a row follows STR-4 | M |
| STR-7 | Exercise done more than once a week: all sessions must succeed to progress | M |
| STR-8 | Recovery week: same weight, half the sets†, no progression | M |
| STR-9 | Break of 14-28 days: 10% lighter and one fewer set†. Over 28 days: 20% lighter and half the sets†. This lasts one week. Then all sets return, and the weights grow from the lighter ones | M |
| STR-10 | Each exercise has its own step, set on its page: pounds, seconds or reps. The default is the one in STR-3. A failed exercise goes down by the same step (STR-4). With 0 it never changes, up or down | M |
| STR-11 | Follow the milestones: 1 workout a week from the first week (CAL-27), 2 from week 6 (one upper body and one lower body) and all 3 from week 13 to 34†. Regular weeks from week 13 average more than 2.5. Recovery, race and taper weeks may have fewer or none. A beginner has 2 from week 14, an advanced athlete 2 from week 3 and 3 from week 13. The plan for a 140.6 has at most 2 (P49, P50) | M |
| STR-12 | Before the A race, taper from 3 to 2 to 1, with none in race week†. From 4 weeks before the race, the one weekly session covers the whole body: lower and upper body together, with fewer sets per exercise | M |
| STR-13 | Include strength in total load; show sets × reps × weight over time | M |
| STR-14 | Apply increases of STR-3 by themselves as Monday begins, separate from other adjustments and the 5% limit. They don't ask for approval, and the review page doesn't show them, but they are recorded (REV-4). Decreases of STR-4 wait for my answer in the review; without one, ADJ-7 applies them | M |
| STR-15 | A ticked set counts with the reps and weight entered, even if the reps are below the target. An unticked set counts as not attempted | M |
| STR-16 | When whole exercises are skipped repeatedly, in 2 of the last 3 normal weeks, especially the last ones of a workout, flag it in the weekly review and suggest less strength volume: fewer sets per exercise or fewer exercises. Workouts missed for travel or illness don't count | M |
| STR-17 | Estimate the duration and effort of a strength workout from its sets: 30 seconds per set, 2 minutes of rest between sets, and 1 more minute between exercises. Each set counts as RPE 7 | M |
| STR-18 | Show a strength score that starts at 100. Each week it changes by the average change of the exercises done that week, each compared with its own last counted week. The change of an exercise is 75% the change in estimated one-rep max (best completed set, weight × (1 + reps / 30)) and 25% the change in total weight lifted (weight × reps over all completed sets). A new exercise is ignored in its first week and sets its baseline in the second, so it counts from the third. The changes multiply: +2% twice gives 104.04. Exercises for time, with bodyweight or per side are left out, and so are recovery weeks and the week in progress | M |

### Equipment

| ID | Requirement | Priority |
|---|---|---|
| GEAR-1 | User stats has a section "Equipment", without a page of its own in the menu. **Shoes:** any number, each with a name, an estimated lifespan and the miles they have now. **Bike:** one chain, one set of tires and one set of brakes. The chain and the tires have a name and the miles they have now, the brakes a name and a type, disc or rim. Everything can be changed later, for example after I buy other brakes | M |
| GEAR-2 | The log of a run, also the run of a brick, lets me choose one of my shoes. None chosen means other shoes, and counts for none | M |
| GEAR-3 | Miles come from the logs each time, on top of those I entered, so a corrected or deleted workout corrects them. A shoe counts the runs it was chosen for. The chain counts every ride, the tires only outdoor rides, both from the day I entered or replaced them. A workout without a distance adds nothing | M |
| GEAR-4 | An indoor ride counts for the chain: its recorded power gives the miles it would have been outdoors on a flat road, with the formula of the race estimate (P17). This is an estimate; the chain checker decides | M |
| GEAR-5 | The weekly review has a card for each part that is due (P48): a shoe from 80% of its lifespan and then every 25 miles, the chain and the tires from 2,000 miles and then every 100 miles. The card says what to look for. For shoes: new aches in these shoes, a worn outsole, a flat midsole, deep creases in the foam, or a lean. For the chain: a chain checker, and a new chain at 0.5%. For the tires: their signs of wear, and those of the brake pads for my type of brakes. The (!) badge of REV-9 counts it. Without an answer it comes back in the next review. It never changes training | M |
| GEAR-6 | Answers: "Still good" is quiet until the next step of GEAR-5. A shoe can be discarded, after a confirmation: its name, lifespan and miles are erased everywhere but in earlier backups, and it can't be chosen any more. Only its ID stays, marked as deleted, so that both sides remove it. "Replaced" starts the chain or the tires again at 0 miles | M |

### Body weight and sleep

| ID | Requirement | Priority |
|---|---|---|
| WT-1 | Prompt for weight daily with a card on Home, "Morning Stats". A new user first reads what it is for and chooses whether to track these, and sees no empty box before that. Settings can turn each reading on or off on this device; whoever used the app before keeps all of them. Earlier readings are only in Analytics. The card has no skip button and can be ignored. Saving a weight hides it on both devices, once synced, until midnight. If both devices save one for the same day, the later entry counts and the other stays in the history. Tapping the chart in Analytics opens the entries, to correct or delete. All of this also holds for sleep and Training Readiness. All three are read on waking, before breakfast or any workout | M |
| WT-2 | Judge trends on 7-day averages with at least 4 readings† | M |
| WT-3 | Support gain, hold and cut phases with start and end dates, and an optional weekly change that I enter. Phases never overlap | S |
| WT-4 | Aim for the weekly weight change set for the current phase, through race day | S |
| WT-5 | In the weekly review, suggest eating more or less when the trend is off target or too fast (P45), without calorie numbers | S |
| WT-6 | Allow a cut at any time except from week 30 through the A race, and during the active recovery after it (CAL-17). The app refuses one that overlaps | S |
| WT-7 | Calculate W/kg from the 7-day average | M |
| WT-8 | In the weekly review, recommend a gain, hold or cut phase with a reason, from the weight trend, strength, recovery signals, injuries and the training plan, towards my target weight over as many seasons as it takes. I approve every phase. Gain is the default until week 29, at most 0.5%† of body weight a week. Hold from week 30 through the A race, during the recovery after it, in B and C race weeks, and with an injury or illness. Recommend a cut only when the waist grows clearly faster than strength (P45): at most 0.5%† a week for 4-8 weeks†, and stop early if strength drops or recovery gets worse. Recommend a switch only after at least 4 weeks† of data | S |
| WT-9 | Offer an optional waist entry every week, on the Morning Stats card on Mondays. Without it, recommend no cut | S |
| SLEEP-1 | Let me enter a sleep score, a whole number from 0 to 100, on the Home card with weight. One per day. Weight and sleep are saved separately, and either can be left out. Saving one keeps what I typed in the others | M |
| SLEEP-2 | Show the sleep trend in Analytics, as a 7-day average with at least 4 scores on a fixed scale from 0 to 100, and in reviews beside RPE, HR, strength and weight. It never changes a target by itself | M |
| SLEEP-3 | Let me enter Training Readiness, the whole number from 0 to 100 that a Garmin watch shows, on the same card. One per day, with its own chart like sleep. It already contains sleep, recent load and HRV, so no rule may count those twice. It never changes a target by itself | M |
| SLEEP-4 | In the weekly review, judge how I adapt from all signals together: completed workouts, RPE, HR against RPE, HR at a given pace, pace, strength, sleep, Training Readiness and weight. Use fixed rules that I approve, and only data stored on my devices and the NAS (Phase 4) | M |

## 6. Indoor rides

| ID | Requirement | Priority |
|---|---|---|
| RIDE-1 | Connect to the trainer over Bluetooth (FTMS) and reconnect automatically | M |
| RIDE-2 | Run steady, interval and ramp steps in ERG mode | M |
| RIDE-3 | Show target/actual watts, cadence, time left and next step. A graph shows the planned steps with my power and cadence drawn over them; a tap switches between the whole workout and the current step. The graph of a finished ride also has a cadence line | M |
| RIDE-4 | The ride screen has no buttons, except the choices of a message. The ride pauses by itself when I stop pedaling and goes on when I pedal again. While it stands still, a popup says so and offers to end the workout early, which asks once more. Without a trainer nothing can tell that I stopped, so ending is always offered. A trainer that sends no cadence gets a Resume button. Steps can't be skipped or extended | M |
| RIDE-5 | Lower the intensity by 5% when I accept the offer after two releases in one step (RIDE-6), and record the change. By feel, I change the watts myself (RIDE-12) | M |
| RIDE-6 | Release resistance if cadence collapses, then ramp back over 10 seconds†. After a pause, a lost connection or a restart of the app, all of it is back in under 3 seconds† | M |
| RIDE-7 | Save locally and survive an app crash | M |
| RIDE-8 | Run fully offline from downloaded workouts | M |
| RIDE-10 | Build or edit workouts by hand | S |
| RIDE-11 | Run a complete ride on either the tablet or the Pixel. Everything else works fully on the Pixel; a ride-only tablet has only the ride (SYS-18) | M |
| RIDE-12 | Without an FTP, an indoor ride goes by feel, as long as the planned one: the trainer starts at 50 W, and I change it in steps of 5 W, up to 150 W. All other rules of a ride apply. It counts as the planned ride, but never as an FTP, and its load comes from RPE | M |

### Virtual ride view (Phase 6)

An optional 3D view on the tablet. A vehicle drives a generated road whose hills match the workout. It is only something to look at: the workout, the trainer and the recording work the same with or without it. Values marked † here are visual defaults, not training values, and are kept in one config file.

| ID | Requirement | Priority |
|---|---|---|
| VIEW-1 | Offer the 3D view on tablets only (smallest width 600 dp† or more). Every ride starts in 3D. Switch between it and the standard ride screen before or during a ride; the choice counts until its end. The Pixel keeps the standard screen, which still meets RIDE-11 | M |
| VIEW-2 | The view never affects the workout, the trainer or the recording. It only receives state and can send back only "ready", "error" and performance data. ERG alone sets the resistance; never use the trainer's slope or simulation mode | M |
| VIEW-3 | Work fully offline. The view has no network or file access and gets no personal data: whether I am on target is sent as yes or no, never as watts, FTP, heart rate or a name | M |
| VIEW-4 | If the view fails to load, crashes or loses its graphics, show the standard screen without interrupting the ride. If the whole app closes during 3D, Resume opens on the standard screen and lets me turn 3D back on (RIDE-7). The first ride after that starts on the standard screen too | M |
| VIEW-5 | Each expanded workout step is one stretch of road, as long as its duration times the theme's fixed visual speed. The vehicle's position comes only from workout progress, never from measured speed or power | M |
| VIEW-6 | Slope % = (% FTP after my intensity adjustment - 60) × 0.2, limited to -3 to 15†, the same in every theme. So 55% gives -1, 75% gives 3, 95% gives 7 and 120% gives 12. Ramps change the slope gradually and joins are smooth. Never add a hill that the workout doesn't call for. The land and the sea far from the road rise and fall slowly with it, so a coast stays a coast on a long climb | M |
| VIEW-7 | The start line is at the end of the opening warmup steps, or at the start of the ride without a warmup. The finish line is at the end of the last "work" step, else of the last "steady" step, else of the ride. The drive goes on through recovery and cooldown. Skipping the rest of the warmup moves the start line to the new step. A skip or an extension recalculates the finish. A test without a fixed end shows no finish line in advance | M |
| VIEW-8 | Keep every choice, number and warning of the ride screen, with the same actions, as native elements over the view. Panels are dark and mostly opaque (78%†), readable over snow and midday sun. The power, the step and the graph are at the bottom. The name of the workout and the state of the trainer fade out 5 seconds† into the workout and come back when something is wrong with the trainer. The switch to the standard view always stays. Warnings are always above everything else | M |
| VIEW-9 | Follow the ride. Pause, or a stopped workout clock: ease to a stop. Resume: pull away and return to the correct position. A lower intensity: reshape the road ahead. End ride: stop after the second tap. Cadence release: keep moving while the clock runs | M |
| VIEW-10 | When the 3-second average power is within 5% of the target†, show a small positive cue that fits the vehicle, and fade it out otherwise. Never show a negative cue. Missing power means no cue. Switching to the standard view and back doesn't interrupt it. Speed and position never change with it | S |
| VIEW-11 | Offer the 8 themes below. Pick one at random before each ride, never the same twice in a row, and let me change it. Long steady rides pass through different scenery, at random every 10 to 20 minutes† | M |
| VIEW-12 | Pick the time of day (dawn, midday, sunset, night) and weather (clear, cloudy, fog, rain, snow) at random from what the theme allows, and let me change them. They may change slowly during a ride but never signal effort | S |
| VIEW-13 | Save the theme, time, weather, random seed and generator version with the ride, on the device only, so that Resume rebuilds the same world. The same seed and workout always give the same road | M |
| VIEW-14 | Aim for a steady 60 frames per second, and never draw more, without the tablet getting too hot on a 90-minute ride. Offer two levels of detail, High (the default on tablets) and Low. Reduce particles, then shadows, then resolution before the picture stutters or when Android reports heat, and raise them slowly again. Save the speed of each ride in a file on the device, without personal data | M |
| VIEW-15 | Judge quality from 2 to 3 feet away. Put clean shapes, color, light and smooth movement before fine texture detail. App size matters little, but the view adds at most 500 MB to the APK | M |
| VIEW-16 | No other riders, scores, badges or sound. The view shows vehicles, not a cyclist, and moves nothing with cadence | M |
| VIEW-17 | Use only free asset packs under CC0, with source, license and download date in `docs/assets.md`. Game-inspired themes take only a general style, never characters, vehicles, tracks, logos, names or music from a game | M |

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

- Store ride targets as % of FTP. Save the FTP used with each completed ride.
- ERG mode holds the watts, so judge rides on completion, RPE, HR, cadence and mid-ride adjustments.
- Compare every planned session with recent training. Ask me to confirm anything outside the normal range.

| Session | Ask for confirmation when† |
|---|---|
| Bike | A target is over 150% of FTP, except in tests |
| Run | It exceeds the ADJ-2 limit or is faster than its zone allows; ignore races that caused injury when finding my longest recent run |
| Swim | It is over 15% longer than my longest in 30 days |
| Strength | Weight is over 10% above the last completed weight, except for a single 5 lb step |

### Zones and base RPE

RPE runs from 1 to 10 and covers the whole session. Runs use the same bands, with zones set from threshold pace. Each step of a run in the library has the midpoint of its zone and is shown as its normal range, for example "RPE 3-4". Swims have no zones: each has a planned RPE, because I can't control my swim speed precisely yet. A pool swim also shows my race target pace, which is my swim target divided by the distance of the A race. It is only a reference and never changes a workout (GOAL-8). They build distance, technique through drills, and the length and effort of sustained swimming.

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
| RPE-1 | **Duration.** For recovery, endurance and tempo work, adjust the base midpoint by total session time†: under 45 min, -1 for recovery and endurance; 45-119 min, 0; 120 min or more, +1. Never go below 1.5 | M |
| RPE-2 | **Intervals in one zone.** Use that zone's midpoint. Ignore warm-up, cool-down and recovery between repeats | M |
| RPE-3 | **Mixed zones.** Average the midpoints of the main-set blocks, weighted by minutes and by position. Position weight rises evenly from 1 at the start of the main set to 3 at the end†, so later work counts more | M |
| RPE-4 | **Result.** Difference = reported RPE - expected RPE. Below -1 is easier than expected; -1 to +1 is as expected; above +1 is harder than expected† | M |
| RPE-5 | **Far outside the normal range.** Trigger LOG-7 or LOG-8 when the difference is more than 4 either way†, or when a recovery or endurance session is rated 8 or higher† | M |
| RPE-6 | Include every RPE-5 report and its reason in the weekly review. It counts toward the weekly average like any other session and never raises an adjustment limit | M |
| RPE-7 | If the reason given is injury or illness, follow PAIN-1. Other reasons change nothing mid-week | M |
| RPE-8 | For the weekly average, count a mixed session once, under the zone with the most main-set minutes; on a tie, use the higher zone† | M |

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
| One workout cut short or lowered | Record it; no change by itself |
| Stopped for time or equipment | Record it; no change |

If more than one row applies, use the most cautious.

| ID | Requirement | Priority |
|---|---|---|
| ADJ-1 | Limit weekly increases in existing sessions to about 5% in intensity, duration or effort, or 10 minutes per sport if larger. A newly added session is exempt in the week it is added (see CAL-15), then counts as existing | M |
| ADJ-2 | Never increase a run session week over week by more than 5 minutes or 10%, whichever is smaller | M |
| ADJ-3 | Increase only one of intensity or duration per zone each week | M |
| ADJ-4 | Allow larger reductions for recovery, taper, illness, injury and breaks | M |
| ADJ-5 | Check every change against the race goal, time split and longest useful session | M |
| ADJ-6 | Show before, after and reason; let me approve, edit or reject each change, or approve all. Strength increases apply without asking (STR-14). Color shows the direction, always with words beside it: green for a larger step than planned, yellow for staying at last week's level instead of the planned step, red for a decrease | M |
| ADJ-7 | I have all of Monday to answer. If I don't by midnight at its end: apply proposed reductions; hold the level of any sport and zone rated harder than expected; continue the existing plan elsewhere; do not apply proposed extra increases, a new FTP or a new easy run pace. Mark these changes as automatic and let me undo them | M |
| ADJ-8 | After a recovery week, compare with the last normal week | M |

### Injury and running

Any abnormal pain that makes me skip or cut short a workout counts as an injury. Its rating is the 0-10 value from LOG-4.

| ID | Requirement | Priority |
|---|---|---|
| PAIN-1 | If I stop for injury or illness, hold hard sessions in that sport and ask me right away. A ride-only device marks the ride instead, and the Pixel asks (SYS-21) | M |
| PAIN-2 | At a foot, knee or hip injury rated 4/10 or more†, or a rating that rises over 2 runs, offer a bike or swim instead of the next run | M |
| PAIN-3 | Build running through short, frequent, easy runs before adding speed | M |
| PAIN-4 | Hold run increases until the injury rating is 2/10 or less for a week† | M |
| PAIN-5 | Suggest professional assessment if an injury lasts over 2 weeks† or affects walking | M |

### Tests and FTP

| ID | Requirement | Priority |
|---|---|---|
| TEST-1 | Bike: guided indoor ramp test or manual FTP. The ramp ends when I stop pedaling or my cadence collapses: resistance is released at once, then the cool-down starts. No target goes above 200% of FTP. The new FTP applies only after I accept it, and the app asks right after the ride. A ride-only device shows the result, and I accept it on the Pixel | M |
| TEST-2 | Run: 30-minute test or recent race; only after 4 weeks† of running with any injury at 2/10 or less. I enter the distance and the average HR of the last 20 minutes, which I get from the Laps feature of my watch. Once I accept the result, each effort of a run shows its pace range | M |
| TEST-3 | Swim: 200 yd easy warm-up, then a 400 yd and 200 yd test (the same numbers in meters for a pool in meters), to follow progress and estimate race time, never to set a target. I take the times from the laps of my watch. The result also gives my easy pool pace (P30) | M |
| TEST-4 | Test about every 8-12 weeks, after a recovery week, never two in one week. A test counts as a hard workout. The run test never follows a day that is hard on the legs | M |
| TEST-5 | No tests in recovery weeks, within 2 weeks before an A or B race†, or within 1 week of a C race† | M |
| TEST-6 | Calculate my other stats and save each only after I accept it. **Max HR:** the highest I logged, offered as soon as it is higher; until I have one, an estimate from my age, marked as such (P31), which only a ramp test may lower. **Bike LTHR:** 5 bpm below Run LTHR, marked as an estimate, until I enter one (P32). It follows each new Run LTHR I accept. **Easy run pace:** the average of my easy runs of the last 14 days, from at least 2 with a distance. The weekly review offers it when I have none yet, or when it differs by at least 5 s per mile (P40). **After the first weeks (CAL-26):** the review offers an FTP from the strongest steady ride that felt easy, as if it was 75% of FTP, so that it comes out low, and as easy run pace the slowest easy run that felt as expected (P59) | S |
| TEST-7 | Max HR never sets a zone or a target. It only checks threshold HR and effort. Zones follow FTP, threshold values, RPE and the paces from tests. Heart rate is usually about 5 bpm lower on the bike than on the run, so never treat that difference as a problem | M |
| TEST-8 | Without an FTP, a ramp test is one of two first tests, in watts and with the same steps, end and cool-down as TEST-1. **Gentle:** starts at 50 W, 10 W more each minute, at most 200 W. **Standard,** for someone who rides regularly: starts at 100 W, 20 W more each minute, at most 400 W. FTP is 75% of the best minute, as in P4, and applies only after I accept it. If the ramp reached its limit, the app says that the FTP may be higher and to ride the normal ramp test next. A beginner gets the first test only 4 weeks after the first logged workout | M |
| FTP-1 | Suggest an increase after 3† threshold or VO2 rides in a row, finished at full intensity, feel easier than expected. Only indoor rides count, and the count starts again after every FTP change. It replaces a larger step for hard rides that week | M |
| FTP-2 | Suggest a decrease after 2† consecutive threshold or VO2 rides cut short or lowered as too hard. The review shows it beside the time cut of that zone, as a separate item | M |
| FTP-3 | Limit each FTP change without a test to 3%†, and require approval, also for a decrease: without my answer the FTP stays. It doesn't count as a test, so the next test stays on schedule | M |
| FTP-4 | After an increase, also from a test, lower the % targets of tempo, threshold and VO2 rides so each zone restarts near its last completed watts. Easy rides keep their percentage | M |
| FTP-5 | Never drop below the zone's lower edge; if that edge is over 3% above the last watts, cut time in zone by 20%† | M |

Example: the last threshold ride was 133 W, or 95% of a 140 W FTP.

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

- **Indoor rides:** from recorded power. `stress = hours × (NP / FTP)² × 100`, with the FTP of that ride. NP (normalized power) is the fourth root of the average of the fourth powers of the 30-second rolling average power. For a planned ride, use the planned watts. RPE doesn't change it.
- **All other sports:** hours × the stress per hour for the RPE. For strength, only the working time counts: 30 seconds for each set (STR-17), without the rest. Lower body counts double (STR-20). A log without sets counts a fifth of its time, because each set and its rest take 2.5 minutes. Between two whole numbers, interpolate evenly.

| RPE | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Stress per hour† | 20 | 30 | 40 | 50 | 60 | 70 | 80 | 100 | 120 | 140 |

- If RPE was skipped, use the RPE the workout was designed for and mark the result as estimated.
- Always calculate from what I did, not from what was planned. For a workout cut short, use the actual minutes and the expected RPE of the part I did. If I stopped before the main set, use the expected RPE of the whole workout.
- An indoor ride without power readings uses the RPE table, marked as estimated.

| ID | Requirement | Priority |
|---|---|---|
| LOAD-1 | Show fitness (42-day† average stress), fatigue (7-day†) and form (yesterday's fitness minus yesterday's fatigue). Each day: `average = yesterday + (stress - yesterday) / 42`, or `/ 7` for fatigue, from 0 before the first workout | M |
| LOAD-2 | Show the load ratio, fatigue divided by fitness, as context, never as a predicted injury risk. Hide it for the first 42 days, when it is misleading | M |
| LOAD-3 | Show the share of training time that was easy, medium and hard, by the levels in UI-13. Each workout counts as a whole, by my RPE, or by its designed RPE if I skipped it | M |
| LOAD-4 | Show power per heartbeat (NP / average HR) for indoor rides with an average HR | M |
| LOAD-5 | Show the best average power for 1, 5 and 20 minutes from indoor rides | M |
| LOAD-6 | Show training time, distance or stress of each sport for each week, or each day or month in the shortest and longest period. Indoor rides have no distance | M |
| LOAD-7 | Show the longest swim, ride and run of each week, by time | M |

### Recovery and taper weeks

| Included | Excluded |
|---|---|
| Actual load, in 7-day and 42-day estimates | FTP suggestions and weekly adjustments |
| Injury, illness and body weight | RPE, progress and stall trends |
| | Baseline for weekly increase limits |

### Returning from a break

A **break** is counted separately for each sport. It runs from the first missed planned session to the day I train that sport again. Normal gaps between planned sessions, recovery weeks and taper are not breaks. Example: if an injury stops only running, running restarts below and the other sports continue. If all sports stop, each one restarts.

| Time off | Volume | Intensity |
|---|---|---|
| Up to 5 days | Full | Easy for as many days as were missed, then normal |
| 6-28 days | 50% for half as long as the break, then 75% for the same period | Easy until volume reaches 75%; lower bike targets and paces by about 1% at 7 days, 3% at 14, 5% at 21 and 7% at 28. The saved FTP stays |
| Over 28 days | 33%, then 50%, then 75%, each for a third of the break, at most 4 weeks | Easy, then retest before hard work |

- These stages follow Jack Daniels' guidance for runners. Using them for cycling and swimming is an assumption.
- If I complete under 60% of planned load for 2 normal weeks†, restart from the volume I actually completed.
- After an injury, or an illness with fever or chest symptoms, ask whether I am cleared to train before scheduling hard work.
- After a break, rebuild the remaining season and show how the race goal is affected.

### Progress and stalls

| ID | Requirement | Priority |
|---|---|---|
| PROG-1 | Track FTP, W/kg, pace, HR at similar pace, swim pace and strength over time. HR at similar pace is one chart with a line for each minute of pace (9:00-9:59 per mile and so on), only for paces I have run | M |
| PROG-2 | Aim for gradual progress in every area, with the fastest in the priority sport | M |
| PROG-3 | Show the estimated race-time range against the current race target and my goal time | M |
| PROG-4 | Flag a stall when 2 or more metrics are flat or worse for 3 normal weeks† with at least 80% of training completed†. What is compared and what counts as flat is in P44 | M |
| PROG-5 | Do not flag stalls explained by missed training, injury, illness, travel or recovery weeks | M |
| PROG-6 | When flagged, ask me to check sleep, nutrition, illness, stress and other recovery factors, at most once every 3 normal weeks. The plan stays as it is | M |

## 9. Reviews

| ID | Requirement | Priority |
|---|---|---|
| REV-1 | Run the weekly adjustment and review as Monday begins, for the week that just ended; recalculate if I log late. Monday is a rest day, so nothing is lost by waiting. If the rest day is on the weekend, Monday's workouts are as planned until I answer. Strength increases apply as Monday begins. If I approve a strength decrease before the first strength workout of the week is done, it changes too. One that is already done stays as I logged it. The rest of the week follows my answers | M |
| REV-2 | Open with a short overview: completed training time and stress, and one or two sentences on sleep, readiness, heart rate, weight, injury and effort, including any warning signs (P34). One more line, such as "3 notable workouts", opens the list of REV-8. Below it, show only changes that need my answer, or that applied without it and can be undone (ADJ-7), moved race targets (GOAL-7), a stall (PROG-6) and equipment to check (GEAR-5) | M |
| REV-3 | Show slight over- and under-performance and how it led to each proposal | M |
| REV-4 | Record every change of the week, also those the page doesn't show: strength increases and the planned steps in swim, bike and run. The monthly review counts them (REV-13) | M |
| REV-6 | After each planned recovery week, once its weekly review is there, produce a monthly review by fixed rules, and one more after the A race. It shows what single weeks can't: where the season is going. It opens with up to three findings: the biggest gain, what is lagging (under 1% better, as in P44), and the most frequent obstacle. If my time to train holds back my level or my goal, one plain sentence says so (CAL-30). Then come REV-10 to REV-13, and short facts on weight, sleep and fueling. It doesn't list the weekly changes, stalls and notable workouts again | M |
| REV-8 | List the notable workouts of the week (P43): far-from-expected RPE with the reason given, a workout cut short with its reason, a missed long workout or test, an easy workout with an unusually high heart rate, and test and race results | M |
| REV-9 | Show weekly and monthly reviews in Reports, the newest first, and keep all earlier ones there to read on any day. I also answer proposals there. While a weekly review waits for my answer, show a (!) badge on the Reports icon, until I act or ADJ-7 applies at the end of Monday. The monthly review (REV-6) follows late logs for 7 days (P47) and needs no answer. Reports has a weekly and a monthly page, and the menu always opens the weekly one. The weekly page has the overview, then what waits for my answer, then what I answered, each closed to one line, then information, then earlier weeks. The monthly page has the newest one, then earlier ones | M |
| REV-10 | **Performance:** each PROG-1 value now, 4 weeks† ago, 12 weeks† ago and at the start of the season, with its trend up to 12 months back. Normal weeks only, because a recovery week makes everything look worse. HR and swim speed are compared only between similar workouts | M |
| REV-11 | **Training:** planned and completed sessions, time and load of each sport, over the last 4† and 12 weeks†, and which sport falls short of its plan the most | M |
| REV-12 | **Race outlook:** how the estimated time range and the target of each sport moved, how far they are from my goal time, and which sport moved the estimate most. The goal time stays an aim, not a limit, and is entered in the app (SYS-17) | M |
| REV-13 | **Patterns:** increases, holds and reductions by sport and zone, the most common reasons for sessions that were cut short or felt far from expected, the history of pain, illness and breaks, and my notes word for word | M |
| REV-14 | The monthly review proposes and changes nothing. If there is too little history for a comparison, it says so instead of showing a trend | M |

## 10. Content library

| ID | Requirement | Priority |
|---|---|---|
| LIB-1 | Choose workouts and drills only from versioned, human-reviewed library files stored on the NAS. A device without a server uses the same files, which come with the app (SYS-24) | M |
| LIB-2 | Tag each workout with sport, zone, phase, duration range, purpose, and limits for injury | M |
| LIB-3 | Scale workouts by rule within their allowed range. Only values change, such as duration, watts, pace and weight. The structure, such as the number of intervals and the drills, stays as written in the library; for a different structure, choose another library workout | M |
| LIB-4 | Store all thresholds and formulas in one versioned rules file; record the version used for each decision | M |
| LIB-5 | Link each rule to a short evidence note with source and confidence, marking coaching conventions and assumptions | M |
| LIB-6 | Validate library and rules files before loading; reject invalid files and keep the last good version | M |
| LIB-7 | Import updated files without changing completed workouts; show plan effects for approval | S |
| LIB-8 | Write names, descriptions and drills for the athlete, in the tone of a professional trainer: direct, descriptive and short. Never mention how the app is built or planned, and never assume knowledge of it | M |

## 11. System and data

| ID | Requirement | Priority |
|---|---|---|
| SYS-1 | Run the server, database, planning and rules in Docker Compose on the NAS. The server is optional: without one, the app plans and reviews by itself (SYS-24) | M |
| SYS-2 | Keep on each device all history and the plan for a year ahead. A ride-only device keeps only what SYS-18 gives it | M |
| SYS-3 | Sync automatically when the NAS is reachable at home or by VPN | M |
| SYS-4 | Repeated syncs never create duplicates | M |
| SYS-5 | A plan change never overwrites a completed workout | M |
| SYS-6 | Show conflicting log edits to me; never drop them silently | M |
| SYS-7 | Require login; never expose the server directly to the internet. A ride-only device uses a code instead (SYS-19) | M |
| SYS-8 | Export everything as CSV with a command on the NAS. The app has no export button | M |
| SYS-9 | Publish a signed APK as a GitHub Release for each version. Obtainium installs and updates it from the private repository on both devices. A ride-only device can get the APK from the Pixel instead, so it needs no access to the repository | M |
| SYS-10 | Show the last sync time and warn about unsynced workouts before the weekly adjustment | M |
| SYS-11 | Back up the database automatically each day† to encrypted storage, and include those backups in the NAS's off-site and offline backups | M |
| SYS-13 | Encrypt all personal data at rest: live database, backups and off-site copies. If encrypted storage is locked or missing, the server must refuse to start and never create an empty or unencrypted database | M |
| SYS-14 | Encrypt all personal data in transit | M |
| SYS-15 | On devices, keep data in the app's private storage, exclude it from Google and Samsung cloud backups, and keep health details out of logs and lock-screen notifications. Warn that exported files are not encrypted | M |
| SYS-17 | Enter personal values at setup under "User stats" (UI-9), by typing them in the app. There is no import from a file. Races, time to train and the goal time count as personal. Never put them in the repository, the APK, build logs, tests or GitHub issues | M |
| SYS-16 | Follow the layout and conventions of the other services on the NAS (see `docs/architecture.md` section 7) | M |
| SYS-18 | Give each device a role, enforced by the server. **Full:** the Pixel, with everything. **Ride-only:** the tablet, which stays online and runs other apps. It gets only today's and the next 14 days'† indoor rides (name, steps, expected RPE and what a test result needs) and FTP, and can send its own rides. It never gets weight, pain, illness, notes, history, reviews, profile, races, conflicts, exports, the purpose of a workout or the name of a custom one. A missing or unknown role is refused | M |
| SYS-19 | Enroll a ride-only device with an 8-digit code made on the Pixel. It works once, for 5 minutes†, and is void after 5 wrong tries†. My password is never typed on the tablet. A ride-only device can't change its role | M |
| SYS-20 | A ride-only device removes its copy of a ride only after the server confirmed the whole record and the checksum of its samples, and a verified backup has both. Unsent and unfinished rides are never removed. This is not a deletion (LOG-9): the ride stays on the server and the Pixel. A ride that I deleted on the Pixel is hidden on the tablet from its next sync, so its workout is open again. Before the tablet becomes ride-only, sync, compare everything it holds with the server, make a verified backup, then ask me | M |
| SYS-21 | A ride-only device never asks why. A ride that stopped early or has an unusual RPE is marked "reason needed", and Home on the Pixel asks (LOG-6 to LOG-8). It offers only RPE and heart rates, on a built-in number pad. All its windows are blocked from screenshots, screen sharing and recording; autofill and content capture are off; numbers are marked as sensitive for accessibility services. There is no free text, export or sharing, and notifications say only "Ride in progress" or the sync status | M |
| SYS-22 | The app connects only to the server address I enter at login, or when I enroll a ride-only device. Another address needs a new login there. If Android doesn't already trust the server's certificate, the app shows the SHA-256 fingerprint of its root certificate once; after I confirm it, the app trusts only that one for that address. The first server's root certificate stays bundled in the app, only for its own name. No cleartext, and certificates installed on the device are never trusted. No analytics, ads, crash reporting or Firebase. Only components that Android requires are exported. CI checks the permissions, exported components, dependencies, certificate and build settings of the release against a reviewed list | M |
| SYS-23 | On a device that never connected to a server, Settings can save everything in one encrypted backup file, at a place I choose. The password has at least 12 characters and is never stored; without it nobody can open the file. After writing, the app reads the file back and compares it. A backup can be restored only at the first start, on a device without any data, and only by the same or a newer version of the app. It holds no login. With a server there is no such file, because the server makes the backups | M |
| SYS-24 | A device that never connected to a server makes the season plan, the weekly and monthly reviews, the race estimate and the equipment wear by itself, with the same rules and library as the server and with the same results. It needs no network. It does so after a change, when a new day begins and once in the background each day; never during a ride, and never by changing a completed workout. If an update of the app has other rules, the plan stays as it is until I saw the changes on Home and approved them (LIB-7). It is for one device: a ride-only tablet needs a server. Once a server is connected, its plan and reviews replace those of the device, and nothing is merged; my log is sent there, and I am asked about earlier rides as before | M |

### App screens

Layouts are in `docs/screens/app.html`. Phase 2 builds what works without a plan; planned workouts, instructions and effort graphs follow in Phase 3, reviews in Phases 4 and 5.

| ID | Requirement | Priority |
|---|---|---|
| UI-1 | Navigate between Home, Calendar, Analytics, Reports and Settings. The Workout page has no button: a workout is opened from Home or the calendar. Phone: a fixed bottom bar with icons only. Tablet: a menu that slides in from the left from a hamburger icon at the top left, with icons and names. Hide the navigation during a ride. A ride-only device has only today's rides, the ride and Settings for the trainer and sync | M |
| UI-2 | Home shows the weekday and date, the weight card (WT-1), after a race its times (RACE-1), then one card for each unfinished workout of the day. After I save a log I am back on Home: its card gets a check mark and leaves, and the others move up. After the last one of the day there is confetti for a moment. Nothing moves if Android's animations are off. At midnight, Home starts the new day | M |
| UI-3 | A workout card shows a short description, the duration, a small effort graph and icons for the sport, the difficulty and, for a bike workout, the place. An open-water swim has an extra icon; a pool swim has none. A brick is one card, green above red, and stays until both parts are logged. The card's background shows the sport: run red, swim blue, bike green, strength yellow. Text and graph colors are the same on every card | M |
| UI-4 | Draw every effort graph on a fixed scale of RPE 0-10, so height and color both show the effort and an easy workout stays low. Indoor rides convert each planned % of FTP to RPE with the zone table in section 7; other sports use roughly expected RPE. Standing rest is 0. Blocks touch, without gaps. Colors: grey 0-2, light blue 3-4, green 5-6, orange 7-8, red 9-10; a ramp blends from one to the next. The planned watts are in the instructions | M |
| UI-5 | The calendar scrolls by month over two years, one back and one ahead, with weeks from Monday and the morning workout on top. Completed workouts have a checkmark and missed ones are dimmed. Days with injury or illness have a red background, travel days a blue one. Tapping a workout opens it, and holding it moves it (CAL-4). It replaces the list of past rides | M |
| UI-6 | End each calendar week with one line: total time and stress. A coming week shows what is planned, the current and past weeks only what I did. Tapping it shows them for each sport. It never takes more room than the days. Stress is the load in section 8 | M |
| UI-7 | A workout has two tabs, "Workout" and "Log". The first starts with a graph of the expected effort, then says what to do. The calendar always opens the first one; Home does so the first time that day, and later opens the log. An indoor ride always opens the first one, with Ride, and makes its own log; its Log tab is for a ride without Opeka. A workout of a later day has no Log tab. Save is at the end of the page and never floats over it | M |
| UI-8 | If no workout is left today, Home says: "All of today's workouts are done. Enjoy and get some rest." On a day without any, it says that it is a rest day | M |
| UI-9 | Settings has "User stats", with my equipment (GEAR-1), a log of all injuries and one of all open-water swims: date of birth, gender, height, weight, FTP, paces, heart rates and the other values in section 2. It always shows the current values. A change applies from that day, and old values stay in the history. FTP and paces still change only by my edit, a test or an approved suggestion. The longest recent swim, ride and run come from my logged workouts of the last 14 days, without asking: a ride by time, the others by distance. After a break the last values stay, with how many days ago the last one was | M |
| UI-10 | Analytics shows charts over a week, a month, 3 months or a year, chosen from a drop-down menu. Icon buttons for swim, bike, run, strength and body filter the charts in any combination; with none chosen, all are shown. Charts: the PROG-1 values, weight, sleep, the race estimate, and LOAD-1 to LOAD-7 | M |
| UI-11 | Rate RPE on a 1-10 slider titled "How hard was the session?". I can slide or tap a number. It starts unrated and can be cleared (LOG-5). This slider and "How hard should it be?" of a custom workout have the colors of UI-4 | M |
| UI-12 | Show durations as "1 hr, 5 min", or "45 min" below an hour | M |
| UI-13 | Show the difficulty of a workout as one, two or three bars: easy for an expected RPE below 5, medium from 5 to below 8, hard from 8. A test is always hard. A brick has one for both parts, their average by time. This is only for display: the plan still counts threshold as hard (P11). Show a bike workout with a house for indoors or a sun for outdoors. Mark only an open-water swim with an icon of its own, because the pool is the default. Use these in the calendar, on cards and on the Workout page. On a phone, the calendar shows the bars instead of the duration. A brick has one icon of two halves in the calendar: the bike on green above the runner on red | M |
| UI-14 | On a device without an FTP, the first start asks for my level (CAL-19) and shows the days and sports of the first week it leads to, from Monday to Sunday, then for my A race with its date and course, a distance without a date, or no race (CAL-20). Then it asks for the four times to train, and for pool pace, FTP and easy run pace, each with "I don't know" (CAL-26). It then compares using only this device with using my own server, and ends by asking whether I want a tour (UI-18), on Home with a workout for today (CAL-25). If my race, level or time don't fit together, it says so (CAL-29). Each page has one idea, a picture, few words and large buttons, of which the main one stands out (UI-18 shows the app itself). It saves my answers only at the end. Before that it asks about symptoms such as chest pain or dizziness and about heart, kidney or metabolic disease, advises a doctor if anything applies, and stores nothing of it. Unless I am a beginner, it also asks whether I trained about as much last week (CAL-24). Without an FTP I ride by feel (RIDE-12). A device that joins my server skips the questions. Until there is a plan, Home lists what is still missing for it; I can hide that. A device that already has an FTP never shows the first start | M |
| UI-15 | One setting for units, US or metric, and one for the pool: 25 yd, 25 m or 50 m. A new device starts with the units of the phone's region; one that was already in use stays on US units and a 25 yd pool. Both are user stats, so they sync, and the server writes its texts in them. Changing them changes no logged value: distances stay in meters, and a weight keeps the unit it was entered in. Exercises that exist keep their unit. Swims planned in meters take the same time as in yards, rounded to whole lengths (P58) | M |
| UI-16 | Settings has "Appearance": dark, the default, or light. It is saved on each device. In both, text has a contrast of at least 4.5 to 1. In the light look, the edges of cards and boxes, icons and graphs have at least 3 to 1. There, the page is the lightest, cards are darker and buttons darker again. The ride screen is always dark (VIEW-8) | M |
| UI-17 | The page of a workout, the page to add or change one, and the page of a strength exercise have a rounded frame in the color of the sport (UI-3), like the border of a trading card. A brick has both of its colors | S |
| UI-18 | The first start ends by asking whether I want a visual tour. The tour runs by itself and speaks, with the voice of Android; without one, it only shows its text. Each step first shows and explains the page that is open. Only when that is done does a ring close in on the button for the next page, and Opeka taps it. It covers Home, a workout and its log, the calendar and how to change it, Analytics, Reports and Settings, in short sentences, with examples that are never saved. I can pause, go back, go on, mute or skip it at any time. It works on a phone and a tablet, upright and sideways. With a screen reader, it waits for me at each step. Settings can show it again. It never appears during a ride, on a ride-only device or after a restored backup | S |
| UI-19 | On a day with a workout, a notification at 8:00 says what it is, how long it takes and what it is for, and nothing else. If a workout is left at 18:00, there is another. It never says or implies that I missed or haven't finished something, and there are no notifications about missed workouts or trends. None during a ride, while I am ill, or on a ride-only device (SYS-21). Home offers it once if Android's permission is missing, and Settings can turn it off. If Android hides private content on the lock screen, it says only "Workout today". It needs no network | S |

On a device that never connected to a server, everything in this table works offline except the login (SYS-24). A ride-only device works offline for its downloaded rides, RPE and heart rates; the rest of this table is for full devices.

| Works offline | Needs the NAS, if I use one |
|---|---|
| Run a downloaded ride and adjust it mid-ride; add, move, change or remove planned workouts | First login |
| Log, correct or delete logged workouts, weight, sleep, injury, illness or travel; add or change a workout for today | Permanent exercise changes |
| Swap a strength exercise for today; add, change or discard equipment | Reviews and approvals, also of equipment; current miles |
| View cached plan and history | Recalculated plan and targets |

Main records: profile, race, availability, goal, FTP and pace history, test, plan version, planned workout, custom workout, completed workout, ride samples, exercise, strength sets, body weight, sleep score, weight phase, injury/illness/travel, break, library item, rules version, weekly adjustment, weekly review, monthly review, equipment.

## 12. Build order

1. **Ride:** run a workout on the trainer and save it reliably.
2. **Log and sync:** all sports, strength, body weight, NAS and backups.
3. **Season plan:** library and rules files, every workout to race day, tests, recovery weeks and time split.
4. **Weekly adjustment:** RPE averaging, limits, FTP, strength, injury and break rules.
5. **Reviews,** all by fixed rules: first the weekly review and stall checks, then the monthly review.
6. **Virtual ride view:** an optional 3D view on the tablet, in the stages of `docs/architecture.md` section 10.

### Supporting documents

| Document | What it contains | Needed before | Status |
|---|---|---|---|
| `docs/requirements.md` | This document | Phase 1 | Ready |
| `docs/development.md` | Project rules, tools, commands, conventions and writing style | Phase 1 | Ready |
| `docs/architecture.md` | Database, API, sync and conflict handling, releases | Phase 1 | Ready |
| `docs/trainer.md` | Bluetooth FTMS commands, reconnection and ERG safety | Phase 1 | Ready |
| `docs/screens/ride.html` | Ride screen sketch | Phase 1 | Ready |
| `docs/screens/virtual-ride.html` | Overlay of the 3D ride view | Phase 6 | Ready |
| `docs/assets.md` | Source, license and download date of each 3D asset | Phase 6, stage 3 | Ready |
| `docs/setup.md` | Building the app and running the server | Phase 1 | Ready |
| `docs/screens/app.html` | Sketches of all screens except the ride | Phase 2 | Ready |
| `docs/screens/review.html` | Weekly review sketch | Phase 4 | Approved |
| `docs/screens/reports.html` | Sketch of the additions to the weekly review and the waist entry. Its monthly review is from before REV-10 to REV-14 | Phase 5a | Approved |
| `docs/operations.md` | Backup and restore, updates, recovery | Phase 2 | Ready |
| `library/rules.yaml` + `docs/rules.md` | Every threshold and formula, with an ID and worked examples | Phase 3 | Ready |
| `library/workouts/` | Bike, run, swim and brick workouts, tagged | Phase 3 | Ready |
| `library/drills/` | Swim and run drills | Phase 3 | Ready |
| `docs/evidence.md` | Source, finding and confidence behind each rule | Phase 3 | Ready |
| `scenarios/` | Simulated seasons with expected results | Phase 3 | Ready |

## 13. Acceptance tests

### Rides and sync
- [x] A 60-minute ride finishes with Wi-Fi off and syncs later.
- [x] Bluetooth drops mid-interval; the ride recovers without losing data.
- [x] The app is force-closed mid-ride and can resume.
- [x] The plan changes on the NAS while my phone logs offline; both survive.
- [x] A deleted workout disappears from both devices and all totals, stays on the NAS marked as deleted, and doesn't return after a sync or restore.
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
- [ ] Swims stop growing at 3,000 yd and shift to speed and technique.

### Adjustments
- [ ] No workout changes mid-week without injury, illness, a break or my own edit.
- [ ] One ride cut short changes nothing; two in a row as too hard lower the next week, with the reason shown.
- [ ] A skipped RPE follows the plan.
- [ ] A sustained FTP rise makes the bike target faster at the next review; one unusually good ride does not.
- [ ] A long break makes the affected targets slower and does not raise any weekly limit.
- [ ] An unanswered review applies reductions and holds, but no extra increases.
- [ ] The worked RPE examples in section 7 give the values shown.
- [ ] RPE 8 on a 60-minute easy ride asks for a reason; RPE 2 on a VO2 max ride asks for confirmation; neither exceeds a weekly limit.
- [ ] A 30-minute run grows to no more than 33 minutes; a 60-minute run to no more than 65.
- [ ] Raising FTP from 140 to 144 W keeps the next threshold ride near 133 W.
- [ ] A new FTP does not alter completed rides.
- [ ] A recovery week changes 42-day load but not FTP suggestions or trends.
- [ ] A 14-day break lowers volume and intensity.
- [ ] Swimming once a week as planned never counts as a break.
- [ ] A running injury rated 4/10 offers a bike or swim instead of the next run.
- [ ] "Approve all" applies every proposal; rejecting one changes nothing.

### Race estimate
- [ ] A race 5% slower than its estimate makes the next estimate 5% slower.
- [ ] A race from before my first FTP entry is saved and changes no bike estimate.

### Strength
- [ ] A completed lift goes up 5 lb, and a missed workout changes nothing.
- [ ] Three sets of 5 when 8 were planned keep the weight, however often it happens.
- [ ] One failed week keeps the weight; a second in a row takes off 5 lb; a third doesn't take off another 5 lb.
- [ ] Skipping the last exercise repeatedly is flagged in the weekly review; missing whole workouts for travel is not.
- [ ] An offline exercise swap updates history after sync and leaves next week unchanged.

### Equipment
- [ ] A shoe of 400 miles asks at 320, and after "Still good" not before 345.
- [ ] An indoor ride adds miles to the chain and none to the tires.
- [ ] Deleting a run takes its miles off the shoe.
- [ ] A discarded shoe is gone from the run log and its name from the database.

### Library
- [ ] Every generated workout traces to a library item and rules version.
- [ ] An invalid rules file is rejected and the last good version stays active.

### Monthly review
- [ ] It appears after each planned recovery week, once that week's weekly review is there, and once more after the A race. An extra recovery week makes none.
- [ ] Each PROG-1 value is compared with 4 weeks ago, 12 weeks ago and the start of the season, from normal weeks only.
- [ ] Where there is too little history, it says so and shows no trend.
- [ ] Planned and completed sessions, time and load match the logs and the plan, for each sport.
- [ ] The estimate and each target are shown against my goal time, with what moved them.
- [ ] My notes appear word for word, and the reasons and changes are counted correctly.
- [ ] It asks for nothing, and making it changes no plan, target or log.
- [ ] Other numbers of weeks chosen in Settings apply to the next monthly review.

### Virtual ride view
- [ ] The slope examples in VIEW-6 hold, also for ramps, repeats and a changed intensity.
- [ ] Start and finish are right with and without a warmup, a cooldown or roles, and after a skip or extension.
- [ ] The same seed and workout always give the same road.
- [ ] Pause, disconnect and resume keep the position matched to workout progress.
- [ ] Killing the 3D view mid-ride loses no samples and shows the standard screen.
- [ ] Force-closing the app during 3D offers Resume, and turning 3D back on rebuilds the same world.
- [ ] With 3D off, the ride screen behaves exactly as before.
- [ ] Everything works in airplane mode, apart from the Bluetooth connection to the trainer.
- [ ] A 90-minute ride in the city on a rainy night, with the tablet charging, stays smooth.

## 14. Changes

### 0.46

**Decided by me**
- Every week has each sport and strength before any sport comes twice (CAL-27), and the plan always has a year, also after an A race (CAL-28).
- Opeka says what is likely if race, level and time don't fit, and I can continue anyway (CAL-29). My time to train is the last word (CAL-3).
- My level goes up by itself after good months (CAL-30).
- Workouts can repeat every week, and one or all of a kind can be changed or deleted from the calendar (CAL-31). Holding a card takes 0.2 seconds, and the order within a day can change (CAL-4).
- A workout has the tabs Workout and Log. What I save counts as real, and more than 10% less than planned means not finished (LOG-2, LOG-6, UI-7).
- A logged workout leaves Home with a check mark (UI-2). The tour runs by itself and speaks (UI-18).

**Starting defaults proposed while writing 0.46**
- The numbers of P60 to P63: the weeks for a beginner before a race, 80% of the time a distance needs, 6 and 12 months for a level, and half of the workouts for a week that counts.

### 0.45

**Decided by me**
- The first start also asks for the times to train and, if known, pool pace, FTP and easy run pace, so there is a plan at once (UI-14). The tour ends on Home (UI-18).
- The plan begins on the day of the first start, with easy days until the first full week (CAL-25).
- New users who don't know their values start carefully for two weeks, and the next workout adapts to how the last one felt (CAL-26, TEST-6, P59).
- New users choose whether to enter weight, sleep score, Training Readiness and waist, and Settings can turn each off (WT-1, WT-9, SLEEP-1, SLEEP-3).
- Reminders at 8:00 and 18:00 on days with a workout (UI-19).
- Darker, warmer cards and buttons in the light look (UI-16).

### 0.44

**Decided by me**
- One full rest day in every week. The third strength workout moves from Monday to Saturday evening (CAL-6, CAL-21, P12).
- The hard ride moves to Thursday, so an easy day lies between it and the hard run (CAL-7, P12, P52).
- A tempo session under 45 minutes no longer counts as easier (RPE-1).
- The effort of each run step is the midpoint of its zone, shown as a range. Before, a short steady tempo run said RPE 6 where the app expected 4.5, and a run over 2 hours said 3 where it expected 4.5, so doing it as written counted as harder or easier than expected (section 7).
- The sliders for effort have the colors of the graphs (UI-4, UI-11).
- New: a light look (UI-16), and a frame in the color of the sport on workout pages (UI-17).
- The first start has pictures, large buttons and one idea on each page (UI-14). A tour through the real app replaces its list of pages (UI-18).

### 0.43

**Decided by me**
- Importing .zwo workouts and exporting rides as FIT (RIDE-9) are dropped.
- Each vehicle in the 3D view has its own sign of being on target, instead of the same light trails (VIEW-10).
- The 3D view draws at most 60 pictures a second, has the presets High and Low, and saves the speed of each ride on the device (VIEW-14).

### 0.42

**Decided by me**
- Rain and snow in every theme that allows them. The weather stays the same during a ride (VIEW-12).

### 0.41

**Decided by me**
- A prefilled duration is marked as estimated until I change it, and is never used as a pace (LOG-2).
- The 3D view has all 8 worlds, with cloudy weather and fog. The city has a tram (VIEW-11, VIEW-12).

### 0.40

**Decided by me**
- The ride screen has no buttons any more. A pause shows a popup that can end the workout early (RIDE-4, RIDE-5, VIEW-8, TEST-1).
- Resistance is back in under 3 seconds after a pause, a lost connection or a restart (RIDE-6). After a release it still takes 10.
- Every ride starts in 3D, with clearer panels and a top line that fades out. The on-target glow survives a switch of the view (VIEW-1, VIEW-8, VIEW-10).
- Custom swims go by distance, custom runs by distance or time (CUST-7).

### 0.39

**Decided by me**
- The season after an A race: how long I recover, where the next build-up starts, what happens without a next race, and "I didn't start" (CAL-17, CAL-18, P56). The milestones of a new season follow these rules and no longer wait for my approval.
- Easy bricks for Sprint and Olympic (CAL-9, P57).
- Metric units and pools in meters (UI-15, P58), with steps in kg (STR-3).

### 0.38

**Decided by me**
- The app plans and reviews by itself on a device that never connected to a server: SYS-24 is new. SYS-1, LIB-1, STR-2 and the table of what works offline say so. New rules in an update are approved in the app.

### 0.37

**Decided by me**
- Someone without an FTP, paces or logged workouts can start: rides by feel, two first FTP tests, a pool pace of 3:00 per 100 yd until the first swim, and a question about last week (RIDE-12, TEST-8, CAL-24, P55).
- The first start asks about health problems and stores nothing of it (UI-14).
- The weekly review also offers a first easy run pace (TEST-6).
- An encrypted backup file for a device without a server (SYS-23). SYS-8 still holds: no readable export.

### 0.36

**Decided by me**
- Plans for other triathletes: three levels, four distances, an A race and its date are optional (CAL-16, CAL-19, CAL-20, CAL-23).
- Rest days follow the level and my time instead of always being Monday (CAL-6, CAL-21).
- Winter rides indoors can be turned on or off, and the time zone comes from the phone (BIKE-4, CAL-22).
- With one strength workout a week, it is the whole body (STR-21).
- Without a B race in week 28, week 29 is a normal week (P9, CAL-8).
- New: a guide at the first start (UI-14).

### 0.35

- A ride deleted on the Pixel can be ridden again on the ride-only tablet after its next sync (SYS-20).
- No AI or LLM features any more, and none planned. Removed: AI-1 to AI-7, REV-5, REV-7, the LLM computer and `llm/`. Their IDs are not used again.
- New monthly review, by fixed rules: REV-6 is redefined, and REV-10 to REV-14 are new. It is made after each planned recovery week instead of on the 1st (P47), and no longer repeats the weekly reviews.
- New: equipment with wear, GEAR-1 to GEAR-6 and P48. Changed with it: the run log, REV-2 and UI-9.

### 0.34

- In the 3D view, the land and the sea rise slowly with the road (VIEW-6).

### 0.33

- Monthly reviews have their own page in Reports, and the menu always opens the weekly one (REV-9).

### 0.32

**Decided by me**
- The weekly review has a line that opens the notable workouts (REV-2, REV-8, P43).
- What counts as a stall is defined. It asks questions and never changes the plan (PROG-4, PROG-6, P44).
- The waist can be entered every Monday, still optional (WT-9). A gain may be up to 0.5% of body weight a week, not 0.25% (WT-8).
- Reports is one page: the overview, what waits for my answer, what I answered as one closed line each, then information and earlier reviews (REV-9).
- Weight advice has fixed limits, and no phase changes without my answer (WT-5, WT-8, P45).
- Race targets move only once a trend is measured, at most 5% faster than the estimate (GOAL-6, P46).
- The monthly review covers a calendar month and needs no answer (REV-9, P47).

### 0.31

**Decided by me**
- The ride-only tablet shows only today's rides. It still stores the next 14 days, so it works offline (UI-1, SYS-18).
- After a break, the bike targets are lowered, and the saved FTP stays (P42).
- After a break of over 28 days, each stage lasts a third of the break, at most 4 weeks (P42).
- Strength after a break is lighter for one week. Then all sets return, and the weights grow from the lighter ones (STR-9, P42).
- Logging an illness asks about a fever or chest symptoms. Only a yes leads to the question whether I am cleared to train hard (LOG-4, PAIN-1).
- "Not yet" keeps hard workouts easy and asks again after a week. Without a check-in the last rating stays, so an injury never ends by silence (PAIN-4).
- If an injury and a break apply at once, the more careful one decides.
- Time moves between sports only with my approval (TIME-5, P35).

### 0.30

**Decided by me**
- A suggested FTP never applies without my answer, not even a decrease (FTP-3, ADJ-7). After 2 failed hard rides, the review shows the lower FTP and the time cut as two separate items (FTP-2).
- What counts for an FTP suggestion, and which rides restart lower after an increase, is defined (FTP-1, FTP-2, FTP-4, P39).
- Heart rate is compared only between easy workouts of the same sport at a similar pace or power (P38).
- The weekly review offers the easy run pace when it differs by at least 5 s per mile (TEST-6, P40).

### 0.29

**Decided by me**
- Every sport has templates and "Custom" (CUST-2, CUST-7). The three rides built into the app are gone.
- Custom strength workouts are built one exercise at a time, with a switch for the lower body (CUST-7).
- The weekly adjustment runs as Monday begins, and I have until the end of Monday to answer, instead of Sunday 9 PM to Monday 4 AM (REV-1, REV-9, ADJ-7).
- A set exactly 4 reps short is a failure, as STR-4 says. "Repeatedly" skipped means in 2 of the last 3 normal weeks (STR-16). 5% more reps is rounded down, but at least 1 (STR-3).
- A missed workout or a recovery week between two failed weeks doesn't restart the count; a break of 14 days or more does (STR-4).
- The rules for the planned step, all signals together and time for the priority sport are approved (P33 to P35). Swimming can now gain or give time by the ranking, which it couldn't before (TIME-3).
- Strength increases apply by themselves and are recorded, but not shown in the weekly review. Strength decreases wait for my answer (STR-14, REV-4).
- The weekly review shows only a short overview and what needs my answer (REV-2).
- Pool swims show the race target pace as a reference. RPE decides the effort (section 7, P2).
- An exercise for time is a near miss up to 5 seconds short, and failed beyond that (STR-4).
- Colors in the weekly review show the direction of a change (ADJ-6).

### 0.28

**Decided by me**
- The tablet becomes ride-only, because it stays online and runs other apps. The Pixel keeps full access (SYS-18 to SYS-22). This changes SYS-2, SYS-7, SYS-9, RIDE-11, LOG-6 to LOG-8, PAIN-1, TEST-1 and UI-1.
- A ride-only device may remove its own copy of a ride once it is safe on the server and in a backup (SYS-20). Nothing else is ever removed without me.
- Logging, corrections, deletion, conflicts, reports, weight, custom workouts, fueling and notes are only on the Pixel.

### 0.27

**Decided by me**
- Bike LTHR is an estimate, 5 bpm below Run LTHR, until I enter one (TEST-6, P32). There is no 30-minute test on the bike.
- Injury history and open-water experience are logs. They fill themselves from what I log, and I can add earlier entries. Notes I typed before stay as "Incomplete" and count for nothing until I complete them (UI-9, LOG-4).

### 0.26

**Decided by me**
- The swim test starts with a 200 yd warm-up at RPE 2 (TEST-3).
- User stats shows "Bike LTHR", "Run LTHR", "Run threshold pace" and "Swim threshold pace" (UI-9).

### 0.25

**Decided by me**
- All workout and drill texts are rewritten in the tone of a professional trainer (LIB-8). Steps, amounts and safety advice are unchanged.
- Run and swim tests have an effort graph: RPE 9 for the test itself, 3 for warm-up and cool-down, 2 for the easy swim between (UI-4).

### 0.24

**Decided by me**
- Regular weeks have all 3 strength workouts, on average more than 2.5 after the first weeks (STR-11). The 2nd starts in week 6 instead of 11, the 3rd in week 13 instead of 19, and the 3rd stays until week 34 instead of 28 (P14, P26).
- Strength counts as load only by its working time, and lower body double (STR-20).
- No field for the heart rate of threshold blocks: a watch doesn't show it without a lap for each block (LOG-10). Bike LTHR is estimated since 0.27 (TEST-6).

### 0.23

**Decided by me**
- Phase 5 has two parts. The AI text is postponed, because I have no local model (section 12).
- An intense workout has an optional field for its highest heart rate, and a threshold ride one for the average of its blocks (LOG-10).
- Max HR, threshold HR on the bike, easy run pace and pool pace are calculated and offered (TEST-6, TEST-3). Max HR is only a check: zones still follow FTP, threshold values, RPE and the paces from tests (TEST-7).

### 0.22

**Decided by me**
- I move a workout by dragging its card in the calendar, instead of a "Move" page. "Swap" is gone. A rule I break knowingly is an approved exception (CAL-4).
- "Edit workout" is the only button for a change, with a trash can on its page (CUST-1, CAL-4). A brick has "Edit ride" and "Edit run".
- New warnings: leg strength before a hard or long workout on the same day, two tests in a week, a test in a recovery week or too close to a race, and more hard workouts than the week allows (CAL-4).
- The longest recent swim, ride and run are always calculated (UI-9).
- The app asks right after a ramp test whether to use the new FTP (TEST-1).
- Strength workouts are closed at first, and exercises are dragged into order (STR-19).

### 0.21

**Decided by me**
- Outdoor rides show a heart rate range for each effort, from my threshold heart rate on the bike (BIKE-3, P29).
- Weekly cycling may be up to 10 minutes below the milestones from week 11 to 19 (section 4).
- A workout that had no room in a week may come back in the next one, on top of a new one (CAL-12).
- Planned workouts can be added, moved, changed and removed offline (section 11).
- A plan without a race waits until Phase 4 is finished (CAL-2).

### 0.20

**Decided by me**
- New workouts for VO2 max: 4 x 4 min on the bike and hill repeats, at most one a week. Some long rides have tempo blocks. The aim over a season is 80% easy, 15% tempo and threshold and 5% VO2 max (P20).
- The three tests are in different weeks, 12 weeks apart for each sport, and count as hard (TEST-4, P26).
- Every ride in the week of a race is outdoors, in any season (BIKE-1). The ramp test stays indoors.
- Each set of a strength workout counts as RPE 7 (STR-17), also the last one. Its stress counts only the 30 seconds of each set, not the rest: 30 sets give 20 (section 8). A logged workout counts with the RPE I give it.
- Medium goes up to an expected RPE below 8, a test is always hard, and a brick shows one difficulty (UI-13).

### 0.19

**Decided by me**
- I can move, swap, change or remove a planned workout from today on, and add one to a later day (CAL-4, CUST-1, CUST-5). Skip and delete are one button, "Remove", and a removed workout can be put back. The app warns me if a change breaks a rule, but lets me do it. A missed workout can't be moved (CAL-5). A brick always moves as one.
- The ramp test ends when I stop pedaling or my cadence collapses, and never goes above 200% of FTP (TEST-1).
- The results of a test apply only after I accept them. The run and swim tests say how to use the Laps feature of the watch (TEST-2, TEST-3).

### 0.18

**Decided by me**
- A brick is one card, green above red, with an icon split the same way in the calendar (UI-3, UI-13). Outdoors I log both parts at once; indoors I ride first and then log the run. Each part has its own rating.
- A coming week in the calendar shows what is planned, the current and past weeks only what I did (UI-6).
- "Change this workout" also works on planned workouts and replaces them for that day only (CUST-1).

### 0.17

**Decided by me**
- Races keep my times, and past races correct the race estimate (RACE-1 to RACE-3). There is no entry for the run climb.
- Until the first tests, the estimate takes the easy run pace as 114% of threshold pace, and the pool pace as threshold pace.
- Analytics adds distance and the longest session of each week (LOAD-6, LOAD-7).
- Phase 6 adds an optional 3D ride view on the tablet (VIEW-1 to VIEW-17). Only multiplayer or online virtual worlds stay out of scope.

### 0.16

**Decided by me**
- Race names and dates, time to train and the goal time are entered in the app and no longer in the repository (section 2, SYS-17). Weeks are counted back from the A race.
- The goal time is an aspiration and never overrides safe training (section 2, GOAL-9, PROG-3).
- The app goes on after the A race: seasons, each with one A race (CAL-16). A new season starts with active recovery and builds on the last one (CAL-17, CAL-18).
- Cuts are allowed except near the A race, and the weekly review recommends phases (WT-6, WT-8).
- B and C races can be in any week and always get the rules of a race week.
- Training Readiness is a third morning reading, and all signals are judged together (WT-1, SLEEP-3, SLEEP-4).

### 0.15

**Decided by me**
- The day before a hard or long run is easy on the legs (CAL-7).
- The long run moves to Saturday, and the long ride or brick to Sunday (CAL-9).
- On a day with several workouts: run, bike, swim, strength (CAL-11).
- Open-water swims are only on weekends and get their own icon (CAL-14, UI-3, UI-13).

### 0.14

**Decided by me**
- Swims go by effort, without zones or target paces, and get no extra time from the sport ranking (section 7, TEST-3, TIME-3).
- Strength has its full volume from the first session (CAL-15).
- From 4 weeks before the A race, one whole-body strength session a week (STR-12).
- The other values proposed in `docs/rules.md` are approved.

### 0.13

**Decided by me**
- The start of the plan is set.
- The week 7 run milestone is 74 minutes, not 80, which ADJ-2 doesn't allow.
- Strength follows the milestones, with at least 2 sessions a week from week 11 (STR-11).
- The time split is only shown until Phase 4 (TIME-5).
- Values missing here are proposed in `docs/rules.md`, and used only once I approve them.

### 0.12

**Decided by me**
- User stats holds a date of birth instead of an age, and separate threshold HR for bike and run (UI-9, section 2).
- Personal values are only typed in the app; importing them from a file is removed (SYS-17).
- Weight phases have an optional weekly change, and a cut before the A race is refused (WT-3, WT-6).
- Availability, races and current training are entered in Phase 3, which first uses them.

### 0.11

**Decided by me**
- Three strength workouts, at least two a week (STR-1, STR-11).
- Exercises for time and with bodyweight progress by seconds and reps (STR-3). Only exercises with weight on both sides at once count for the strength score (STR-18).
- Formulas for fitness, fatigue, the load ratio, time by difficulty and the strength score (LOAD-1 to LOAD-3, STR-18).
- HR by pace band (PROG-1), and how weight and sleep entries are corrected (WT-1, SLEEP-2).

**To decide before Phase 4**
- What a failed week does to an exercise for time or with bodyweight (STR-4), and how 5% is rounded (STR-3).

### 0.10

**Decided by me**
- I can delete a logged workout after a confirmation; nothing can be hidden (LOG-9).
- Unplanned workouts are created for today only, from a template or from scratch, and vanish at midnight if unused (CUST-1 to CUST-7). The built-in rides move into the library.
- A sleep score is entered with weight (SLEEP-1, SLEEP-2).
- Fueling is recorded as carbs, fluids and sodium, for bike, run and brick workouts (FUEL-1).
- "Pain" is now "injury" (LOG-4, LOG-6, PAIN-1 to PAIN-5). The rule IDs stay.
- Graph colors, calendar backgrounds, a two-year calendar, collapsed week totals and one way to write durations (UI-4 to UI-6, UI-12, SYS-2).
- The duration and effort of a strength workout come from its sets (STR-17). Drills are no longer logged.
- Stress uses the TSS scale, not RPE × minutes (section 8). The RPE table is Joe Friel's.
- New: a strength score (STR-18), difficulty and place icons (UI-13), and more Analytics charts (LOAD-1 to LOAD-5).
- Effort graphs always use the RPE scale, also for indoor rides (UI-4).
- A skipped RPE counts as the designed RPE, and a workout cut short counts as what was done (section 8).

### 0.9

**Decided by me**
- App screens and navigation (UI-1 to UI-11), and the review badge (REV-9).
- Strength weight drops only after 2 failed weeks in a row; near misses keep it (STR-4, STR-6). Repeated skipping leads to a suggestion for less volume (STR-16). Ticked and unticked sets are defined (STR-15).
- Missed workouts can be logged later, future ones never (LOG-3). Only the duration is prefilled (LOG-2). Heat also applies to outdoor rides.
- The weight prompt has no skip button (WT-1). The CSV export moves from the app to the NAS (SYS-8).
- Only the values of a library workout change, never its structure (LIB-3). The AI's role is unchanged, only spelled out (AI-1).

**To settle before Phase 4**
- A set exactly 4 reps short. STR-4 counts it as failed, because only up to 3 short keeps the weight; I described a failure as "more than 4".
- How many skipped exercises count as "repeatedly" (STR-16).
- Whether a missed workout or a recovery week between two failed weeks restarts the count (STR-4).

### 0.8

- Importing earlier workouts is removed: there are none to import. SYS-12 is retired and its ID is not reused.

### 0.7

- Personal details moved out of the repository into a private file (SYS-17).

### 0.6

- The race target moves weekly with my performance; the goal time stays (GOAL-1, GOAL-6 to GOAL-9).
- All personal data must be encrypted and backed up (SYS-11, SYS-13 to SYS-15).
- The server follows the NAS's existing conventions (SYS-16).
- Default to check: a 3-week trend is needed to move a target without a test.

### 0.5

**Decided by me**
- Milestones lowered so they are reachable under the weekly limits (section 4).
- New sessions are exempt from the weekly cap but start much shorter, with intensity unchanged (CAL-15, ADJ-1).
- Bike tests are skipped only if the last was less than 7 weeks ago.
- Workout count is compared with the last normal week (CAL-12).
- No response to a review no longer means increases continue after hard weeks (ADJ-7).
- RPE scales with duration and with the order of mixed work (RPE-1 to RPE-4).
- Extreme RPE prompts for a reason or confirmation and never breaks weekly limits (LOG-7, LOG-8, RPE-5 to RPE-7).
- The goal leaves room for setbacks (GOAL-1 to GOAL-4). No separate transition training (GOAL-5).
- Updates come through Obtainium from GitHub (SYS-9).

**Starting defaults proposed while writing 0.5; change any that look wrong**
- Starting race target and its splits (private profile).
- New sessions start at 50% of the sport's average duration, at least 15 minutes; first strength session 30 minutes.
- RPE duration steps at 45 and 120 minutes, and position weights of 1 to 3.
- "Easier than expected" means 1.5 times the planned step.
- Two workouts in a row that were too hard cut time in that zone by 10%.
- Unanswered reviews take effect at 4 AM Monday.
- Breaks are counted per sport, from the first missed session.
