# ALPHA 800 ride extensions

Two ride extensions for the **XCADEY ALPHA 800** bike computer, built on XCADEY's official
[extension SDK](https://github.com/XCADEY-Studio/xcadey-sdk) (`0.1.0-rc.1`). They run on the stock XCADEY app.

| Extension | Adds |
| --- | --- |
| **MTB Trails** (`alpha800-trails`) | A **Trail** data field: the OpenStreetMap trail you're riding, its MTB difficulty (`mtb:scale` S0–S6 or IMBA) and a WRONG WAY warning on one-way trails. A **map layer** draws the graded trails within 1.5 km in their difficulty colour. |
| **Headwind** (`alpha800-headwind`) | A **Headwind arrow** field showing where the wind blows relative to your direction of travel, plus **Headwind**, **Wind speed**, **Wind gusts** and **Air temperature** fields. |

## MTB Trails

<img src="docs/trails-map.png" width="240" alt="Ride map with trails drawn in red (S2) and blue (S1)">
<img src="docs/trails-field-previews.png" width="288" alt="Trail field: on a trail, riding a one-way trail the wrong way, an IMBA-rated trail, and off trail">
<img src="docs/trails-settings.png" width="240" alt="MTB Trails settings screen">

- **Trail field:** the trail's name (`mtb:name`, then `name`, then `ref`), its grade badge and how it's described
  (easy, intermediate, hard…). It shows a red **WRONG WAY** when you ride a one-way trail backwards and notes
  "No bikes" where bicycles aren't allowed. Off trail, it names the nearest trail within 500 m and how far it is.
- **Map:** graded trails within 1.5 km, coloured by difficulty: S0 green, S1 blue, S2 red, S3 black, S4–S6
  purple (IMBA: green, blue, black). Shown on the ride map.
- **Data:** small pre-built tiles from [trail-tiles](https://github.com/thestuffa/trail-tiles), rebuilt monthly
  from OpenStreetMap. Currently **Spain, Andorra and Italy**; elsewhere the field says "No trail data for this
  area yet". Each square is about 2 × 1.6 km and around 1 KB, so a whole course downloads in seconds. Squares
  are kept on the device for 30 days.
- **Downloads:** the bike computer fetches tiles over Wi-Fi or the phone link. Mountain ride mode turns Wi-Fi off
  when a ride starts, so without the phone link select your course first and tap **Download trails along the
  course** on the extension's screen.
- The data is only as good as OpenStreetMap's tagging. Trails without an MTB grade are matched but not drawn.

## Headwind

<img src="docs/headwind-ride-page.png" width="240" alt="Ride page with the Headwind arrow, wind gusts and air temperature">
<img src="docs/headwind-settings.png" width="240" alt="Headwind settings screen with a preview">

- **Arrow:** points where the wind is blowing relative to your heading. Down is a headwind (red), up is a
  tailwind (green). Next to it: wind speed, the headwind or tailwind component, and the temperature. Before
  you've moved far enough for a heading, the arrow is drawn relative to north, with an N at the top.
- **Weather:** current conditions from [Open-Meteo](https://open-meteo.com), every 15 minutes or 3 km. Your
  position is rounded to about 1 km before it's sent.
- **Heading:** the GPS course while moving, otherwise the bearing between fixes at least 15 m apart.

## Install

1. Build the APKs (below), or download `debug-apks` from the latest run of the **Build** workflow.
2. Install with `adb install -r alpha800-trails-debug.apk` (and `alpha800-headwind-debug.apk`).
3. On the ALPHA 800, open **Extensions → Ride extensions**, open each extension, tap **Enable extension**, and
   allow:
   - MTB Trails: *rider profile*, *ride location*, *ride navigation, routes and map zoom*, *map controls and
     overlays*, *network requests*.
   - Headwind: *ride location*, *rider profile*, *network requests*.
4. Add the fields in **Activity modes → Data pages → Extension fields**. The graphical fields (Trail, Headwind
   arrow) work best in a full-width slot.

Each extension's own screen shows its connection, permissions, status and a preview of its fields.

## Build

Needs JDK 17 and the Android SDK.

```sh
./scripts/get-sdk.sh          # downloads XCADEY's SDK release into ./maven
./gradlew :trails:assembleDebug :headwind:assembleDebug
./gradlew :trails:testDebugUnitTest :headwind:testDebugUnitTest
```

MTB Trails has a few build settings for testing (`-P` on the Gradle command line):

| Setting | Default | Use |
| --- | --- | --- |
| `trailTilesUrl` | `https://thestuffa.github.io/trail-tiles/v1/` | Another tile server, e.g. a local one through `adb reverse`. |
| `trailRadiusM` | `1500` | How far around the rider trails are loaded and drawn. |
| `trailMaxLines` | `120` | Most lines sent to the map. |
| `trailTestPosition` | unset | `lat,lon,heading`: act as if the rider were there. Used for the map screenshot above. |

Debug builds also have a network probe: `adb shell am start -n alphaext.trails/.TrailsActivity --es probe <url>`
requests the URL through the bike computer and shows the result.

## Known issues

- **Night theme:** the fields draw dark text, which is hard to read when the XCADEY app switches to its night
  theme. The SDK doesn't tell extensions which theme is on.
- The bike computer gives up on an HTTP request after about 10 s without an answer (the SDK documentation says
  30 s), which is why MTB Trails uses pre-built tiles rather than querying OpenStreetMap directly.

## Credits

- Trail data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the
  [Open Database License](https://opendatacommons.org/licenses/odbl/).
- Weather data by [Open-Meteo.com](https://open-meteo.com/), under
  [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/).
- Headwind's idea comes from [karoo-headwind](https://github.com/timklge/karoo-headwind) for Hammerhead Karoo.
  The code here is written from scratch.
- Built with XCADEY's extension SDK. This project isn't affiliated with XCADEY.
