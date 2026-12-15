# ALPHA 800 ride extensions

Ride extensions for the **XCADEY ALPHA 800** bike computer, built on XCADEY's official
[extension SDK](https://github.com/XCADEY-Studio/xcadey-sdk) (`0.1.0-rc.2`). They run on the stock XCADEY app.
Each extension is its own app, so install only the ones you want.

| Extension | What it adds |
| --- | --- |
| [**MTB Trails**](extensions/trails) | The trail you're riding with its MTB difficulty and one-way warnings, the next junction and where each way goes, and graded trails on the ride map. Trails from your own trail files (Garmin `.img`), OpenStreetMap, or both. |
| [**MTB Dynamics**](extensions/dynamics) | Jumps and airtime, Grit (how rough and steep) and Flow (braking on descents), from the built-in accelerometer. |
| [**Next Descent**](extensions/descent) | The next downhill on your course: drop, length, steepest grade and tight turns. |
| [**Headwind**](extensions/headwind) | Where the wind blows relative to your direction of travel, plus wind speed, gusts, air temperature, and a rain forecast with an alert before it rains. |
| [**Service Tracker**](extensions/service) | Ride hours per bike and service reminders when a ride starts: fork, shock, brake pads, chain, sealant. |

<img src="extensions/trails/docs/map.png" width="200" alt="MTB Trails on the ride map">

## Install

1. Open the [**installer**](https://thestuffa.github.io/alpha800-extensions/) in Chrome or Edge on a computer
   and connect the ALPHA 800 with its USB cable.
2. Click **Connect bike computer**, pick it in the list, and tap **Allow** on the bike computer if it asks.
3. Tick the extensions you want and click **Install**. Run it again any time to update them.
4. On the ALPHA 800, open the extension: its screen lists the switches to turn on in
   **Extensions → Ride extensions**, starting with **Enable extension**.
5. Add its fields in **Activity modes → Data pages → Extension fields**. Graphical fields work best in a
   full-width slot.

If **Connect** finds nothing, close other Android tools on the computer (`adb kill-server`). The installer can
also install another project's extensions (**Another source…**) or APK files you already have.

Without the installer: download `debug-apks` from the latest run of the **Build** workflow, or build them
(below), and install each one with `adb install -r <apk>`. These are signed with a different key than the
installer's, so switching between the two means uninstalling the extension first.

Installing an update that adds fields makes the XCADEY app disable the extension and clear its permissions:
enable it and allow them again.

Each extension's own screen shows its connection, permissions and status, a preview of its fields, and the
**Field colours** setting. Fields follow the XCADEY app's night theme: **Auto (sunrise/sunset)** matches the
app's automatic theme. If you've fixed the app to light or dark, pick the same here.

## Build

Needs JDK 17 and the Android SDK.

```sh
./scripts/get-sdk.sh                      # downloads XCADEY's SDK release into ./maven
./gradlew testDebugUnitTest assembleDebug # every extension
./gradlew :trails:assembleDebug           # one extension
```

APKs end up in `extensions/<name>/build/outputs/apk/debug/`. The **Build** workflow runs the same on every push.

## Layout

```
common/              shared code: host connection, field drawing, units, previews, field colours
extensions/<name>/   one extension per folder: its app module, README.md and docs/ screenshots
scripts/get-sdk.sh   fetches the SDK from XCADEY's release (it isn't redistributed here)
```

### Adding an extension

1. Copy an existing folder in `extensions/` to `extensions/<name>`. Gradle picks up any folder there that has
   a `build.gradle.kts`, as the module `:<name>`.
2. Change `namespace`, `applicationId` and `archivesName` in its `build.gradle.kts`, the package of its Java
   sources, and the `id` and fields in `src/main/res/xml/extension_info.xml`.
3. Write its `README.md` (what it adds, permissions, how it works) and add a row to the table above.

Before writing one, check that the XCADEY app doesn't already do it natively.

## Licence

The code is under the [MIT License](LICENSE). Data the extensions download keeps its own licence: see each
extension's README.

## Credits

- Built with XCADEY's extension SDK. This project isn't affiliated with XCADEY.
- Each extension's README credits its data sources.

## Publishing your own extensions to the installer

The installer reads an `extensions.json` from a GitHub Pages site (or any site that allows cross-origin
downloads), with the APKs beside it:

```json
{ "extensions": [
  { "name": "My extension", "description": "What it adds.", "package": "com.example.ext", "apk": "apk/my-extension.apk" }
] }
```

Riders add it with **Another source…** and your repository's `owner/name`. This repository's site is built by
`scripts/build-site.sh` in the **Build** workflow.

