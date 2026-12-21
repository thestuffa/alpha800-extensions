# E-bike Range

How much e-bike battery you'll have at the end of your course, and how far and how much climbing it has left,
learned from how you ride. APK: `alpha800-range`.

<img src="docs/fields.png" width="240" alt="E-bike Range fields: battery at finish, battery left for, battery use">
<img src="docs/settings.png" width="240" alt="E-bike Range screen">

It reads the battery of the e-bike the XCADEY app is connected to (**Sensors**), so it works with the e-bikes
the app supports. The app shows the motor's own range estimate; this extension adds what that estimate
leaves out: your course, its climbing, and how you ride.

## What it adds

- **Battery at finish** (graphical): the battery you'll have when you reach the end of the selected course, what
  the rest of the course takes (distance and climbing), and a bar of the battery now split into what's left at
  the finish and what the course still needs. Green, amber within 10% of your reserve, red under it. A `?` after
  the climbing means the bike computer gave no remaining climbing and the ride's own mix was used.
- **Battery range** (graphical): the climbing and distance the battery has left if the rest of the ride is like
  what you've ridden so far. On a flat ride, only the distance. Grey until the ride has used enough battery
  (about 8%) for the estimate to be mostly yours.
- **Battery use** (graphical): Wh per km and Wh per 100 m of climbing on this ride, and the battery used. In
  percent when the bike doesn't report its battery size.
- **Alert**: once when the battery at the finish drops under your reserve (5–30%, 10% by default), and once more
  if it won't last to the end, with how far short. Again only after the estimate recovers.

## Permissions

In **Extensions → Ride extensions → E-bike Range**, allow *live metrics, laps and ride page*, *writing FIT
developer data*, *rider profile*, *saved bikes*, *ride navigation, routes and map zoom* and *alerts, sounds and
notifications* (at the end of the list; only with the alert on). *Ride location* is optional: with it the fields
switch to the night colours at sunset where you are, without it at a sunset guessed from the time zone (within about an hour).

FIT writing keeps the extension running for the whole ride, so it keeps learning while its fields are off
screen. It writes the battery used, per km and per 100 m of climbing into the ride summary (`battery_used`,
`battery_per_km`, `battery_per_100m`).

## How it works

- Battery use is modelled as an amount per km plus an amount per 100 m climbed. It starts from typical e-MTB
  figures (5 Wh per km and 11 Wh per 100 m at a middle assist level) for the bike's battery size, or 625 Wh when
  the bike doesn't report one.
- During the ride, it compares the battery used with what those figures expected and scales them. The first
  8% of battery count as a guess, so the whole-percent steps the bike reports don't swing the estimate.
- After three rides on a bike that used at least 10% of the battery, it fits the per-km and per-100 m amounts
  to those rides instead (the last 20 are kept). Rides with different mixes of distance and climbing teach it
  most. Bikes are told apart by the active bike in the XCADEY app.
- The rest of the course comes from the bike computer's navigation: distance and climbing to the end.
- A charge or battery swap during the ride (the battery rising 3% or more) keeps what was learned and counts
  on from the new level.
- Everything stays on the device. Uninstalling the extension deletes what it learned.
