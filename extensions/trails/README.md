# MTB Trails

Shows the OpenStreetMap trail you're riding, with its MTB difficulty and one-way warnings, and draws graded trails
on the ride map. It can also import your own trail files (Garmin `.img`). APK: `alpha800-trails`.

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
  (light grey on the night map), S4–S6 purple. IMBA ratings: green, blue, black. Up to 120 lines at a time. The
  trail you're riding is drawn wider (in grey if it has no grade).
- **Trail alert:** after about 4 s on a named trail, a short alert with a difficulty dot and the name:
  "🔴 Rollercoaster". 🟢 easy, 🔵 intermediate, 🔴 S2, ◆ black, 🟣 extreme. It shows again
  only for a different trail, or the same one after 2 minutes away. Turn it off on the extension's screen.
- **Next junction** (graphical): the next junction within 150 m on the trail you're riding. One row per way
  out, with a turn arrow, the grade badge and the trail's name. Trails you can't ride in that direction say
  "no entry", other one-way trails "one-way". The way that carries on your trail is muted.
- **Junction alert:** about 60 m before a junction where a named or graded trail branches off: the turn and the
  distance, "← 60 m", over the trail with its difficulty dot, "◆ Ridge Line". With several branches, each one
  with its arrow. ⛔ marks a one-way trail you can't ride in. Turn it off on the extension's screen.

## Permissions

In **Extensions → Ride extensions → MTB Trails**, allow *rider profile*, *ride location*, *ride navigation, routes
and map zoom*, *map controls and overlays* and *network requests*. For the trail and junction alerts, also allow
*writing FIT developer data* and *alerts, sounds and notifications* (at the end of the list).

The bike computer keeps an extension running for the whole ride only while its field or map layer is on screen,
or if it writes FIT data. With *writing FIT developer data*, the alerts work on any ride page: MTB Trails writes an
event with the trail's name and grade (`trail`, `trail_grade`) each time the trail alert shows.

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

## Your trail files

On the extension's screen, under **Your trail files**, you can add trails from a file you're allowed to use, such
as a "trails only" Garmin export of your region:

- **Import a file from storage:** copy the `.img` (or a `.zip` with one) to the bike computer, e.g. into
  `Download`, and pick it. The picker's file list may ignore taps on some builds; the arrow keys and Enter work.
- **Download from the link and import:** any `http(s)` link to a `.img` or `.zip`. It downloads over the bike
  computer's own Wi-Fi, not the phone link: the SDK's requests through the host are limited to 100 KiB. Links
  that need a login don't work, and a link that returns a web page is refused with a message.

The file is converted on the device into the same squares as the OpenStreetMap tiles, compressed into one file
(a whole country, 110,000 lines from a 16 MB export, takes about a minute and 27 MB). Its trails are matched in
the Trail field and drawn on the map with the OpenStreetMap ones: easy green, intermediate blue, difficult and
extreme black. Bike paths, dirt roads and other lines are matched but not drawn. Where both cover the same spot,
the closer line wins, and the file's line wins a tie. A newer file of the same region (same map description)
replaces the old one; each file can be deleted. Imported files never leave the device.

Only unencrypted IMG files are read, up to 120 MB. The line types follow the common "trails only" export layout:
a general Garmin map imports little or nothing.

## Junctions

- From where you are, the extension follows the trail you're riding ahead for 150 m, joining its pieces, and
  looks every 4 m for other trails within 8 m of it. Two meeting trails make a junction.
- Each way out is measured 25 m from the junction, so the arrow shows where the trail goes, not just its first
  metres. The way back where you came from isn't listed, and ways within 20° of each other count once.
- Garmin files often cut one trail into pieces at every junction. Pieces with the name of the trail you're on
  count as that trail.
- An alert needs a named or graded trail branching off, and each junction alerts once.
- One-way trails aren't marked on the map. The arrows tried were too small to read, or the map drew them under
  the trail lines.

## Build settings for testing

Pass these with `-P` on the Gradle command line:

| Setting | Default | Use |
| --- | --- | --- |
| `trailTilesUrl` | `https://thestuffa.github.io/trail-tiles/v1/` | Another tile server, e.g. a local one through `adb reverse`. |
| `trailRadiusM` | `1500` | How far around the rider trails are loaded and drawn. |
| `trailMaxLines` | `120` | Most lines sent to the map. |
| `trailTestPosition` | unset | `lat,lon,heading`: act as if the rider were there, from the start of a ride even without a GPS fix. Used for the screenshots above. Debug builds log the matched trail and map lines under the `TrailsMap` tag. |

Debug builds also have a network probe: `adb shell am start -n alphaext.trails/.TrailsActivity --es probe <url>`
requests the URL through the bike computer and shows the result.

## Notes

- The bike computer gives up on an HTTP request after about 10 s without an answer (the SDK documentation says
  30 s). That's why MTB Trails uses pre-built tiles instead of querying OpenStreetMap's Overpass servers.
- The host silently drops a batch of map lines if any line id has characters outside letters, digits and `_`.
- Sometimes the first map view after starting a ride doesn't draw extension lines at all, though the bike computer
  has them: swipe to another ride page and back, and they appear. Sending the lines again or zooming doesn't help.

## Credits

Trail data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the
[Open Database License](https://opendatacommons.org/licenses/odbl/).
