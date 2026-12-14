# Next Descent

Shows the next downhill on your course before you reach it: how far it drops, how long it is, how steep it gets
and where the tight turns are. APK: `alpha800-descent`.

<img src="docs/ride-page.png" width="240" alt="Ride page with Next descent below the Headwind arrow, at night">
<img src="docs/settings.png" width="240" alt="Next Descent screen with the course status and a preview">

The ride page above was taken at home, far from the test course, so the bike computer shows its own off-route
banner. The course is a test route in Les Gavarres (Girona) built from OpenStreetMap tracks.

## What it adds

- **Next descent** (graphical): the next downhill within 10 km on the selected course.
  - Top line: the drop and length ("↓ 243 m in 2.7 km"), and how far until it starts. Once you're on it, the
    steepest grade instead.
  - The descent's profile, shaded by steepness (the steeper, the darker blue; purple above 18%), with the part
    already ridden faded and your position marked.
  - White triangles along the top for tight turns and switchbacks.
  - Messages when there's no course, no elevation in it, or no descent in the next 10 km.

The XCADEY app already shows climbs (Climb planner, route elevation, total descent). This field covers the
downhills, which it doesn't.

## Permissions

In **Extensions → Ride extensions → Next Descent**, allow *rider profile*, *ride location* and *ride navigation,
routes and map zoom*. Select a course before starting the ride.

## How it works

- Reads the selected course's points and elevation. Elevation is smoothed over about 150 m, so the steps in
  simplified routes don't show as alternating up and down.
- Your position along the course comes from the bike computer's navigation. Without it, from the nearest point of
  the course to you.
- A descent starts at a high point and runs until the course climbs more than 10 m again. Drops under 30 m are
  skipped.
- Steepest grade is measured over 100 m. A tight turn is a change of direction of 90° or more within about 40 m.
- Courses planned on a map get their elevation from terrain models, which can bump up and down along tracks on
  steep hillsides. Expect the shading and steepest grade to be rougher than on a recorded ride.

No data leaves the device.
