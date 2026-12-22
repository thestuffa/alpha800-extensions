# Working on this repository

Instructions for coding agents (and people) changing this repository. Human-oriented setup is in
[CONTRIBUTING.md](CONTRIBUTING.md).

## What this is

Ride extensions for the XCADEY ALPHA 800 bike computer (Android 8.1, API 27, 480×800, 240 dpi), built on
XCADEY's extension SDK. Each extension is its own Android app (Java, no Kotlin) that the XCADEY app binds to: it
draws data fields, reacts to the ride, and has one settings screen. Nothing runs without the XCADEY app, so logic
is tested with JVM unit tests and screens with the emulator smoke test.

## Commands

```sh
./scripts/get-sdk.sh                          # once: XCADEY's SDK into ./maven (never commit it)
./gradlew testDebugUnitTest assembleDebug     # unit tests and APKs for every extension
./gradlew :trails:testDebugUnitTest           # one extension
python3 scripts/check-repo.py                 # wiring checks: manifest, extension_info.xml, README, installer
python3 scripts/check-repo.py --base origin/main  # and that changed extensions raised their versionCode
scripts/smoke-test.sh extensions out          # with an emulator or device on adb: opens every screen
```

Needs JDK 17 and the Android SDK (compileSdk 36). Pull requests must pass all four: CI runs them in the
**Build** workflow, the smoke test on an Android 11 emulator.

## Layout

```
common/                      shared code: HostLink (host connection), Ui (settings screens), Grants (XCADEY
                             switches), FieldCanvas/FieldTheme/PreviewSlot (drawing fields), Units
extensions/<name>/           one extension: build.gradle.kts, src/main, src/test, README.md, docs/ screenshots
installer/                   the web installer (WebUSB) and extensions.json, the list it offers
scripts/                     get-sdk.sh, check-repo.py, smoke-test.sh, build-site.sh (CI only)
```

In an extension: `*Extension.java` is the service the host binds (fields, alerts, FIT, map), `*Activity.java`
the settings screen, `res/xml/extension_info.xml` declares its fields. Look at `extensions/descent` for the
smallest complete one.

## Rules

- **Check the XCADEY app first.** Don't add what the app already does natively.
- **One host connection per process:** use `HostLink.acquire`/`release`, never a second `XcadeySystem`.
- **Settings screens are minimal** and look like the XCADEY app's own (its Material 3 colours, the `AlphaExt`
  theme from `common`). Build them with `common/Ui`: a header with the launcher icon's glyph and the title, one
  line under it, back in a bar at the bottom left (`Ui` adds both, like XCADEY's screens), a notice only when
  the rider has to act (with **Turn on in XCADEY** while switches are off), sections of rows on cards
  (`ui.section`, `ui.toggle`, `ui.add`, `Ui.choice` for a pick from a list), pill buttons, short labels with no
  explanations, field previews on their own screen (`ui.previewsButton()`). Keep text at 14 sp or more and rows
  at least 48 dp tall. No status chatter ("connected", "last download…").
- **Permissions:** each activity's `needed()` lists the `Grants.Grant` switches the extension uses, and the
  extension's README `## Permissions` section names the same switches. `extension_info.xml` declares their IDs
  (`Grant.id`) in `<permissions>`, plus switches the screen doesn't ask for (`BONUS_ACTIONS`, optional ones).
  XCADEY (protocol 1.60) shows only declared switches and revokes granted ones that aren't declared, so
  `check-repo.py` fails when one is missing. Record answers from SDK calls with `Grants.result(...)` so the
  screen can tell the rider what's off.
- **Fields** are drawn with `FieldCanvas` and follow `FieldTheme` (day/night). Keep text readable at 480 px wide.
- **Unit tests** for every piece of logic that doesn't need Android (`src/test`, JUnit 4, plain JVM:
  `unitTests.isReturnDefaultValues = true`, so Android calls return defaults instead of working).
- **Data:** only data with a licence that allows it (OpenStreetMap, Open-Meteo…), credited in the extension's
  README and screen footer. Never commit data from commercial providers, map tiles, or files riders import.
- **Privacy:** tests, docs and screenshots use made-up places far from anyone's home, never a real rider's
  location, name or ride.
- **Never commit** `maven/`, APKs, signing keys (`*.jks`, `*.keystore`), `local.properties`.
- **Versions:** a pull request that changes an extension's app (its `src/main`, `build.gradle.kts`, or
  `common/src/main` for all of them) raises that extension's `versionCode` and `versionName`. The installer
  shows *update available* when the published `versionCode` is higher than the installed one; CI's
  `check-repo.py --base` fails without the raise.
- **Updates that add fields** make the XCADEY app disable the extension until the rider enables it again:
  mention it in the PR.

## Adding an extension

1. Copy `extensions/descent` to `extensions/<name>`. Gradle includes any folder there with a
   `build.gradle.kts`, as module `:<name>`.
2. Set `namespace`, `applicationId` and `archivesName` (`alpha800-<name>`), rename the Java package, and set
   the `id`, fields and `<permissions>` in `extension_info.xml`.
3. Write `README.md` with `## Permissions`, add a row to the table in the top `README.md`, and an entry to
   `installer/extensions.json` (`name`, short `description`, `package`, `apk: apk/alpha800-<name>.apk`).
4. Add unit tests, then run `python3 scripts/check-repo.py` and the build.

## SDK

The version is pinned in `scripts/get-sdk.sh` and `gradle.properties`. XCADEY's documentation is in their
[SDK repository](https://github.com/XCADEY-Studio/xcadey-sdk) (mostly Chinese, `doc/`). Read the class
signatures with `javap` on the AAR in `maven/` when the docs aren't enough.
