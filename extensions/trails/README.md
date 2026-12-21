# MTB Trails

Shows the trail you're riding, with its MTB difficulty, one-way warnings and the next junction, and draws graded
trails on the ride map. The trails come from the sources you switch on: your own trail files (Garmin `.img`),
OpenStreetMap, or both. APK: `alpha800-trails`.

<img src="docs/map.png" width="240" alt="Ride map with trails drawn in red (S2) and blue (S1)">
<img src="docs/ride-page-night.png" width="240" alt="Trail field on a ride page in the night theme">
<img src="docs/field-previews.png" width="288" alt="Trail field: on a trail, wrong way, an IMBA-rated trail, and off trail">

## What it adds

- **Trail field** (graphical): the trail's name, its grade badge and its difficulty in words (easy,
  intermediate, hard…).
  - A red **WRONG WAY** when you ride a one-way trail backwards.
  - "No bikes" where bicycles aren't allowed.
  - Off trail: the nearest trail within 500 m and how far it is.
- **Trails on the map:** graded trails within 1.5 km of you, coloured by difficulty. Trail files and IMBA ratings:
  easy green, intermediate blue, difficult and extreme black. OpenStreetMap's MTB scale: S0 green, S1 blue,
  S2 red, S3 black, S4–S6 purple. Black is light grey on the night map. The 16 nearest lines at a time (XCADEY's limit). The trail
  you're riding is drawn wider (in grey if it has no grade). With newer XCADEY apps, all of them at every zoom:
  see [Map layer](#map-layer).
- **Trail alert:** after about 4 s on a named trail, a short alert with a difficulty dot and the name:
  "🔴 Rollercoaster". 🟢 easy, 🔵 intermediate, 🔴 S2, ◆ black, 🟣 extreme. It shows again
  only for a different trail, or the same one after 2 minutes away. Turn it off on the extension's screen.
- **Next junction** (graphical): the next junction within 150 m on the trail you're riding. One row per way
  out, with a turn arrow, the grade badge and the trail's name. Trails you can't ride in that direction say
  "no entry", other one-way trails "one-way". The way that carries on your trail is muted.
- **Junction alert:** about 60 m before a junction where a named or graded trail branches off: the turn and the
  distance, "← 60 m", over the trail with its difficulty dot, "◆ Ridge Line". With several branches, each one
  with its arrow. ⛔ marks a one-way trail you can't ride in. Turn it off on the extension's screen.

## Trail sources

<img src="docs/settings.png" width="240" alt="MTB Trails screen: alerts and trail sources">

On the extension's screen, under **Trail sources**, switch on the ones to use. Any mix works:

- **Only your trail file:** switch off OpenStreetMap. Nothing is downloaded, and everything comes from your file.
- **Only OpenStreetMap:** import nothing, or switch off your files.
- **Both:** where a file that is on has trails, its trails are used and OpenStreetMap's are left out; elsewhere
  OpenStreetMap fills in.

Only sources that are on are used for the fields, the alerts and the map. The trash icon next to a source deletes its
trails from the device.

### Your trail files

**Import trail file** adds trails from a file you're allowed to use, such as a "trails only" Garmin export of
your region:

- **From storage:** copy the `.img` (or a `.zip` with one) over USB into `Download` on the bike computer, allow
  storage access the first time, and pick it from the list (`Documents` and the top folder are listed too). Where
  the firmware has a file picker, **Other file…** opens it. The file stays on the bike computer after the import:
  delete it over USB to free the space.
- **From a link:** any `http(s)` link to a `.img` or `.zip`. It downloads over the bike computer's own Wi-Fi, not
  the phone link: the SDK's requests through the host are limited to 100 KiB. Links that need a login don't work,
  and a link that returns a web page is refused with a message.

The file is converted on the device and stays there; a whole country (110,000 lines from a 16 MB export) takes
about a minute and 27 MB. Trails are coloured by the file's grade; bike paths, dirt roads and other lines are
matched in the Trail field but not drawn. A newer file of the same region (same map description) replaces the old
one. Only unencrypted IMG files are read, up to 120 MB. The line types follow the common "trails only" export
layout: a general Garmin map imports little or nothing.

### OpenStreetMap

- Small pre-built tiles from [trail-tiles](https://github.com/thestuffa/trail-tiles), rebuilt monthly from
  OpenStreetMap. Currently **Spain, Andorra and Italy**; elsewhere the field says "No trail data for this area
  yet".
- Downloaded around you as you ride, in squares of about 2 × 1.6 km (around 1 KB each), kept for 30 days.
- Tiles download over Wi-Fi or the phone link. Mountain ride mode turns Wi-Fi off when a ride starts, so without
  the phone link select your course first and tap **Download trails for** *course* on the extension's screen (it
  shows while some of the course's trails are missing).
- The data is only as good as OpenStreetMap's tagging. Trails without an MTB grade are matched but not drawn.
- Your position leaves the device only as the squares being downloaded.

## Permissions

In **Extensions → Ride extensions → MTB Trails**, allow *rider profile*, *ride location*, *ride navigation, routes
and map zoom* and *map controls and overlays*, plus *network requests* for OpenStreetMap. For the trail and junction
alerts, also allow *writing FIT developer data* and *alerts, sounds and notifications* (at the end of the list).
Importing a trail file from storage asks Android for storage access, to list the files in `Download`.

The bike computer keeps an extension running for the whole ride only while its field or map layer is on screen,
or if it writes FIT data. With *writing FIT developer data*, the alerts work on any ride page: MTB Trails writes an
event with the trail's name and grade (`trail`, `trail_grade`) each time the trail alert shows.

## Map layer

On an XCADEY app with offline map overlays (SDK protocol 1.59), allow *installing offline map overlays* too.
MTB Trails then writes the trails into Mapsforge map files on the device and installs them on the bike computer's
map. They show at every zoom from 12, with one-way arrows and names from zoom 15, and also when browsing the map
outside a ride. Each source that is on gets its own layer: one per trail file, and one for the downloaded OpenStreetMap
trails where no file that is on has trails. Switching a source off removes its layer; the others stay as
they are. The host keeps up to 8 layers per extension. Each layer is rebuilt between rides when its trails
changed; the extension's screen shows a note while it updates. Where a layer draws the trails, the live lines
leave them out, and only the trail you're riding is drawn wider on top. On older XCADEY apps the trails stay live lines near you.

A whole country's trail file (about 55,000 graded trails) makes a 15 MB layer. The files are written on the bike
computer and stay there.

## Junctions

- From where you are, the extension follows the trail you're riding ahead for 150 m, joining its pieces, and
  looks every 4 m for other trails within 8 m of it. Two meeting trails make a junction.
- Each way out is measured 25 m from the junction, so the arrow shows where the trail goes, not just its first
  metres. The way back where you came from isn't listed, and ways within 20° of each other count once.
- Garmin files often cut one trail into pieces at every junction. Pieces with the name of the trail you're on
  count as that trail.
- An alert needs a named or graded trail branching off, and each junction alerts once.
- Without the map layer below, one-way trails aren't marked on the live lines: the arrows tried there were too
  small to read, or the map drew them under the trail lines.

## Build settings for testing

Pass these with `-P` on the Gradle command line:

| Setting | Default | Use |
| --- | --- | --- |
| `trailTilesUrl` | `https://thestuffa.github.io/trail-tiles/v1/` | Another tile server, e.g. a local one through `adb reverse`. |
| `trailRadiusM` | `1500` | How far around the rider trails are loaded and drawn. |
| `trailMaxLines` | `16` | Most lines sent to the map. XCADEY refuses more than 16 per extension. |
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

OpenStreetMap trail data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), available under the
[Open Database License](https://opendatacommons.org/licenses/odbl/).
