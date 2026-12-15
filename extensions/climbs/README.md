# Climbs Ahead

The next climb on the road ahead, also when you're riding without a course: how much it climbs, how long and
steep it is, and how far until it starts. APK: `alpha800-climbs`.

<img src="docs/fields.png" width="240" alt="Next climb field, wide and short">
<img src="docs/settings.png" width="240" alt="Climbs Ahead screen">

The XCADEY app shows the climbs of a selected course (**Climb planner**). Without a course it shows none; this
extension guesses the road ahead from where you are and which way you're riding.

## What it adds

- **Next climb** (graphical): before a climb, "Climb in 600 m ↑142 m" with its length, average grade and
  steepest 100 m. On it, what's left to the top. Below, the profile of the next 5 km with the climbs shaded by
  grade (same colours as Next Descent) and your position at the left. In a short slot, the text only.
- With a course selected and followed, the climbs come from the course. Off course or without one, from the
  road guessed ahead.

## Permissions

In **Extensions → Ride extensions → Climbs Ahead**, allow *rider profile*, *ride location*, *ride navigation,
routes and map zoom* and *network requests*.

## How it works

- **Roads:** squares of about 2 × 2 km with the roads, tracks and paths bikes can ride, from OpenStreetMap, and
  the elevation of each point, from the Copernicus GLO-90 terrain model. They're built monthly by the
  [trail-tiles](https://github.com/thestuffa/trail-tiles) project for the regions listed there, and downloaded
  around you and up to 6 km ahead through the bike computer's Wi-Fi or phone link. Downloaded squares are kept,
  so a ride without signal uses what was fetched before. Outside those regions the field says
  "No road map here".
- **The road ahead:** from the road you're on (within 30 m, running your way), it carries on as straight as
  possible at each junction, preferring the same kind of way (road, track or path). Where another way is nearly
  as straight, the guess is unsure: the profile is faded from there, and a climb after it shows "?".
- **Climbs:** the elevation is smoothed over about 160 m. A climb runs from where the road starts rising to its
  top, and ends where the road drops 10 m below it. Climbs under 25 m of gain, 250 m long or 3% are left out.
- Terrain models are rough along roads on steep hillsides: expect grades to be a little off on short ramps.

Roads © OpenStreetMap contributors (ODbL). Elevation: Copernicus GLO-90, © DLR e.V. 2010–2014 and © Airbus
Defence and Space GmbH 2014–2018, provided under COPERNICUS by the European Union and ESA.
