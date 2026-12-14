# Service Tracker

Counts ride hours on each bike and reminds you when a ride starts if a service is due: fork and shock service,
brake pads, chain, tubeless sealant and more. APK: `alpha800-service`.

<img src="docs/alert.png" width="240" alt="Reminder at the start of a ride: Due, Fork lowers 2.1 h over">

<img src="docs/settings.png" width="240" alt="Service Tracker screen with the fork lowers overdue">
<img src="docs/field.png" width="240" alt="Service Tracker screen with the Next service field preview">

## What it adds

- **Service reminder** when a ride starts, if anything on the bike is due: "🔧 Due" and "Fork lowers · 2 h
  over", or "🔧 2 due" and the items. Turn it off on the extension's screen.
- **Next service** (graphical): the most worn item on the bike and what is left ("18 h left", or "Due · 2 h
  over" in red), with a bar that turns orange from 90% and red when due.
- On the extension's screen, each bike's items: tick the ones you want, tap an item's numbers to set its interval
  and what it has used since its last service, and press **Serviced** after a service.

| Item | Default | On by default |
| --- | --- | --- |
| Fork lowers | 50 h | yes |
| Fork full service | 125 h | |
| Shock air can | 50 h | yes |
| Shock full service | 125 h | |
| Dropper post | 150 h | |
| Brake pads check | 20 h | yes |
| Brake bleed | 365 days | |
| Chain wear check | 500 km | yes |
| Tubeless sealant | 90 days | yes |
| Pivot bearings | 100 h | |

The defaults are common intervals for mountain bikes. Check your fork, shock and dropper maker's manual and set
yours. A new bike starts with every item at 0: set what each has used since its last service.

The XCADEY app keeps an odometer per bike but has no service reminders.

## Permissions

In **Extensions → Ride extensions → Service Tracker**, allow *live metrics, laps and ride page*, *writing FIT
developer data*, *rider profile*, *saved bikes*, *ride location* and *alerts, sounds and notifications* (at the
end of the list).

The bike computer keeps an extension running for the whole ride only while one of its fields is on screen, or if
it writes FIT data. So the hours and the reminder need *writing FIT developer data*: Service Tracker writes the
bike's counted hours and how many items are due into the ride summary (`bike_hours`, `services_due`). Ride
location is only used to pick the field colours at sunrise and sunset.

## How it works

- **Which bike:** the active bike in the XCADEY app when the ride starts.
- **Hours:** the ride's timer. They count once the bike's odometer shows the ride was saved, so deleted rides
  don't count.
- **Distance:** the bike's own odometer in the XCADEY app, which counts saved rides only.
- **Days:** calendar days since the last service.
- **No saved bike:** the extension counts on its own "My bike", hours and distance, as each ride ends. It can't
  tell a deleted ride from a saved one, so those count too. Save your bike in the XCADEY app to use its
  odometer.
- Everything stays on the device. Uninstalling the extension deletes its counts.
