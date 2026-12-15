# Contributing

Fixes, new extensions and ideas are welcome. Coding agents: the rules are in [AGENTS.md](AGENTS.md).

## Before you start

- For a new extension, open an issue first with what it adds, and check the XCADEY app doesn't do it already.
- Keep pull requests to one change each.

## Set up

Needs JDK 17 and the Android SDK (Android Studio installs both).

```sh
./scripts/get-sdk.sh                        # XCADEY's SDK into ./maven
./gradlew testDebugUnitTest assembleDebug   # tests and APKs for every extension
python3 scripts/check-repo.py               # checks every extension is wired up
```

## Try it on an ALPHA 800

Install your build with the [installer](https://thestuffa.github.io/alpha800-extensions/) (**APK files on
this computer…**) or `adb install -r extensions/<name>/build/outputs/apk/debug/alpha800-<name>-debug.apk`.

The installer's versions are signed with a different key than your builds: uninstall an extension before
switching between the two. This clears its settings.

Then enable it in **Extensions → Ride extensions**. Its settings screen lists the switches to turn on.

## What CI checks

Every pull request runs the **Build** workflow:

1. Unit tests and a build of every extension.
2. `scripts/check-repo.py`: manifests, `extension_info.xml`, READMEs and the installer list.
3. A smoke test on an Android 11 emulator: installs every extension and opens its settings and previews
   screens. Screenshots of each screen are attached to the run as `smoke-screenshots`.

## Pull requests

- Say what changed for riders and how you tested it (unit tests, emulator, a real ALPHA 800).
- Add or update unit tests for the logic you changed.
- Screenshots of changed screens or fields help, taken somewhere made up.
- By contributing you agree your work is published under the [MIT License](LICENSE).
