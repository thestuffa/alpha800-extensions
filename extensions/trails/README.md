# MTB Trails

Shows the OpenStreetMap trail you're riding, with its MTB difficulty and one-way warnings, and draws graded trails
on the ride map. APK: `alpha800-trails`.

<img src="docs/map.png" width="240" alt="Ride map with trails drawn in red (S2) and blue (S1)">
<img src="docs/ride-page-night.png" width="240" alt="Trail field on a ride page in the night theme">
<img src="docs/field-previews.png" width="288" alt="Trail field: on a trail, wrong way, an IMBA-rated trail, and off trail">

## What it adds

- **Trail field** (graphical): the trail's name (`mtb:name`, then `name`, then `ref`), its grade badge and its
  difficulty in words (easy, intermediate, hard…).
  - A red **WRONG WAY** when you ride a one-way trail backwards.
  - "No bikes" where bicycles aren't allowed.
  - Off trail: the nearest trail within 500 m and how far it is.
- **Map layer:** graded trails within 1.5 km of you, coloured by difficulty: S0 green, S1 blue, S2 red, S3 black
  (light grey on the night map), S4–S6 purple. IMBA ratings: green, blue, black. Up to 120 lines at a time.

## Permissions

In **Extensions → Ride extensions → MTB Trails**, allow *rider profile*, *ride location*, *ride navigation, routes
and map zoom*, *map controls and overlays* and *network requests*.

## Trail data

- Small pre-built tiles from [trail-tiles](https://github.com/thestuffa/trail-tiles), rebuilt monthly from
  OpenStreetMap. Currently **Spain, Andorra and Italy**; elsewhere the field says "No trail data for this area
  yet".
- Each square is about 2 × 1.6 km and around 1 KB. Squares are kept on the device for 30 days.
- Tiles download over Wi-Fi or the phone link. Mountain ride mode turns Wi-Fi off when a ride starts, so without
  the phone link select your course first and tap **Download trails along the course** on the extension's screen.
- The data is only as good as OpenStreetMap's tagging. Trails without an MTB grade are matched but not drawn.
- Your position leaves the device only as the squares being downloaded.

<img src="docs/settings.png" width="240" alt="MTB Trails settings screen">

## Build settings for testing

Pass these with `-P` on the Gradle command line:

| Setting | Default | Use |
| --- | --- | --- |
| `trailTilesUrl` | `https://thestuffa.github.io/trail-tiles/v1/` | Another tile server, e.g. a local one through `adb reverse`. |
| `trailRadiusM` | `1500` | How far around the rider trails are loaded and drawn. |
| `trailMaxLines` | `120` | Most lines sent to the map. |
| `trailTestPosition` | unset | `lat,lon,heading`: act as if the rider were there. Used for the screenshots above. |

Debug builds also have a network probe: `adb shell am start -n alphaext.trails/.TrailsActivity --es probe <url>`
requests the URL through the bike computer and shows the result.

## Notes

- The bike computer gives up on an HTTP request after about 10 s without an answer (the SDK documentation says
  30 s). That's why MTB Trails uses pre-built tiles instead of querying OpenStreetMap's Overpass servers.
- The host silently drops a batch of map lines if any line id has characters outside letters, digits and `_`.

## Credits

Trail data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the
[Open Database License](https://opendatacommons.org/licenses/odbl/).
