# MTB Dynamics

Jumps, airtime, Grit and Flow from the bike computer's own accelerometer. No sensors to pair. APK:
`alpha800-dynamics`.

<img src="docs/jump-alert.png" width="240" alt="Ride page with the jump alert: 0.55 s, 3.3 m long, 0.4 m high, landed 2.4 g">
<img src="docs/data-page-editor.png" width="240" alt="The MTB Dynamics field in the data page editor">
<img src="docs/settings.png" width="240" alt="MTB Dynamics field preview">

The jump in these screenshots is simulated (a debug-build button that plays a recorded-like jump through the
detector). Detection hasn't been tuned on real jumps yet: see [Status](#status).

## What it adds

- **MTB Dynamics** (graphical): four cells.
  - **Jumps** this ride, with the total airtime.
  - **Airtime** of the last jump, its distance and the ride's best.
  - **Grit** over the last minute, and the ride's average.
  - **Flow** over the last minute of descending, and the ride's average. Lower is smoother.
- Numeric fields: **Jumps**, **Last airtime**, **Max airtime**, **Last jump distance**, **Grit**, **Flow**.
- **Jump alert** after each landing: airtime, distance, height and landing force. Optional beep. Both can be
  turned off on the extension's screen.
- **How they're measured:**
  - *Airtime* is the time the bike reads under 0.5 g between take-off and a landing of at least 1.6 g, from
    0.2 to 2.5 s, above 9 km/h.
  - *Grit* is how rough and steep the riding was: 10 points per g of vibration plus a quarter point per percent
    of gradient above 2%.
  - *Flow* is braking on descents beyond what coasting slows you, times 10. Lower is smoother.
- **FIT file:** the ride's jumps, max and total airtime, Grit and Flow go into the session summary as developer
  fields, and each jump is a marked event with its airtime, distance and landing force.

## Permissions

In **Extensions → Ride extensions → MTB Dynamics**, allow:
- *ride location* and *rider profile*,
- *live metrics, laps and ride page* (speed and gradient for Grit and Flow),
- *alerts, sounds and notifications* for the jump alert (at the end of the list, under System features),
- *writing FIT developer data* to save the numbers with the ride.

## How it works

- The accelerometer runs only while a ride is recording. The ALPHA 800 delivers 20 readings a second, so airtime
  is measured in steps of 0.05 s.
- **Jump:** while flying, the bike and the computer fall together and read well under 1 g. A jump is at least
  0.2 s (and at most 2.5 s) under 0.5 g, ended by a landing of at least 1.6 g, at more than 9 km/h. Shorter dips
  are bumps; longer ones are the bike being carried or dropped. One mild reading in the air (a pedal kick) is
  allowed; anything harder counts as touching down, so a rock garden doesn't add up to airtime.
- **Distance** is take-off speed × airtime. **Height** is that of a ballistic arc with this airtime (g·t²/8), so a
  drop to a lower landing reads higher than it was.
- **Grit**, per second while moving: 10 points per g of vibration plus a quarter point per percent of gradient
  above 2%, up or down. Smooth tarmac is about 0–1, a rough, steep trail 5 or more.
- **Flow**, per second on descents (−3% or steeper, above 7 km/h): braking beyond the 0.3 m/s² coasting slows you
  anyway, × 10. A descent let run is near 0; hard braking into every corner is 5 or more.
- Totals are kept if the extension restarts during a ride.

No data leaves the device.

## Status

Tested on the device indoors: the accelerometer, ride start and end, the fields, the alert, FIT writes and a
restart during a ride. The detection itself is covered by unit tests with synthetic traces at 100 and 20
readings a second (jumps, bumps, soft landings, rock gardens, long falls, slow riding). Its thresholds still need
real jumps to tune.

## Credits

The idea, and the names Grit and Flow, come from Garmin's MTB Dynamics and from
[karoo-mtb](https://github.com/angkyria/karoo-mtb) for Hammerhead Karoo. The code and the formulas here are
written from scratch.
