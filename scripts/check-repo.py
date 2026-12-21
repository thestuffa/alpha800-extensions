#!/usr/bin/env python3
"""Checks that every extension is wired up the way the XCADEY app and the installer expect.

Run from anywhere: python3 scripts/check-repo.py. Exits 1 and lists the problems if there are any.
With --base <git ref> (CI passes the pull request's base branch), it also checks that every extension whose
app changed since that ref has a higher versionCode, so the installer offers riders the update.
"""
import json
import pathlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
ANDROID = "{http://schemas.android.com/apk/res/android}"
BIND = "com.xcadey.bike_computer.permission.BIND_XCADEY_EXTENSION"
# XCADEY's permission IDs (protocol 1.60), from its SDK documentation.
PERMISSION_IDS = {
    "LIVE_RIDE", "RIDE_CONTROL", "RIDE_UI", "BONUS_ACTIONS", "FIT", "ACTIVE_PROFILE", "RIDE_WORKOUT",
    "PUBLISH_FIELD_STREAMS", "READ_FIELD_STREAMS", "PUBLISH_NAMED_FIELDS", "READ_NAMED_FIELDS",
    "RIDER_PROFILE", "BIKES", "SAVED_SENSORS", "LOCATION", "NAVIGATION", "MAP_ZOOM", "MAP", "OFFLINE_OVERLAYS",
    "IMPORT_COURSE", "SAVED_POIS", "EXTENSION_SENSORS", "RADIOS", "DEVICE_INFO", "DEVICE_SERIAL", "NETWORK",
    "REMINDERS", "WALLPAPER", "AUDIO_SETTINGS",
}
problems = []


def problem(where, text):
    problems.append(f"{where}: {text}")


def gradle_value(text, name):
    m = re.search(name + r'\s*=\s*"([^"]+)"', text) or re.search(name + r'\.set\("([^"]+)"\)', text)
    return m.group(1) if m else None


def version_code(gradle):
    m = re.search(r"versionCode\s*=\s*(\d+)", gradle or "")
    return int(m.group(1)) if m else None


def git(*args):
    return subprocess.run(["git", "-C", str(ROOT), *args], capture_output=True, text=True, check=True).stdout


def check_versions(base, modules):
    """Every extension whose APK contents changed since base needs a higher versionCode than base has."""
    try:
        since = git("merge-base", base, "HEAD").strip()
        changed = git("diff", "--name-only", since, "--", "common/src/main", "common/build.gradle.kts",
                      "extensions").split()
    except (subprocess.CalledProcessError, FileNotFoundError) as e:
        return problem("--base", f"can't compare with {base}: {e}")
    common = any(path.startswith("common/") for path in changed)
    for d in modules:
        name = d.name
        mine = (f"extensions/{name}/src/main/", f"extensions/{name}/build.gradle.kts")
        if not common and not any(path.startswith(mine) for path in changed):
            continue
        try:
            before = version_code(git("show", f"{since}:extensions/{name}/build.gradle.kts"))
        except subprocess.CalledProcessError:
            continue  # a new extension
        now = version_code((d / "build.gradle.kts").read_text())
        if before is not None and (now is None or now <= before):
            why = "common/ changed" if common else "its app changed"
            problem(f"extensions/{name}/build.gradle.kts",
                    f"{why} since {base}: raise versionCode above {before} (and versionName) so riders get the update")


def check_manifest(name, path):
    where = f"extensions/{name}/src/main/AndroidManifest.xml"
    try:
        app = ET.parse(path).getroot().find("application")
    except (ET.ParseError, OSError) as e:
        return problem(where, f"unreadable: {e}")
    if app.get(ANDROID + "theme") != "@style/AlphaExt":
        problem(where, 'the application needs android:theme="@style/AlphaExt" (common\'s XCADEY-style theme)')
    launcher = False
    for activity in app.findall("activity"):
        for f in activity.findall("intent-filter"):
            actions = {a.get(ANDROID + "name") for a in f.findall("action")}
            categories = {c.get(ANDROID + "name") for c in f.findall("category")}
            if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
                launcher = True
                if activity.get(ANDROID + "exported") != "true":
                    problem(where, "the launcher activity must be exported")
    if not launcher:
        problem(where, "no launcher activity: riders open the settings screen from it")
    services = [s for s in app.findall("service")
                if any(a.get(ANDROID + "name") == "com.xcadey.sdk.action.EXTENSION"
                       for f in s.findall("intent-filter") for a in f.findall("action"))]
    if len(services) != 1:
        return problem(where, f"needs exactly one service with action com.xcadey.sdk.action.EXTENSION, "
                              f"found {len(services)}")
    service = services[0]
    if service.get(ANDROID + "permission") != BIND:
        problem(where, f"the extension service must be protected by {BIND}")
    if service.get(ANDROID + "exported") != "true":
        problem(where, "the extension service must be exported")
    info = [m for m in service.findall("meta-data") if m.get(ANDROID + "name") == "com.xcadey.sdk.EXTENSION_INFO"]
    if not info or info[0].get(ANDROID + "resource") != "@xml/extension_info":
        problem(where, "the extension service needs meta-data com.xcadey.sdk.EXTENSION_INFO = @xml/extension_info")


def grant_ids():
    """Grant enum constant → the permission ID it declares, from common's Grants.java."""
    text = (ROOT / "common/src/main/java/alphaext/common/Grants.java").read_text()
    return dict(re.findall(r'^\s+([A-Z_]+)\("[^"]*", "([A-Z_]+)"\)', text, re.M))


def needed_grants(src):
    """Every Grant an extension's settings screen can ask for, from its needed() methods."""
    found = set()
    for java in src.rglob("*Activity.java"):
        for body in re.findall(r"needed\(\)\s*\{(.*?)\n    \}", java.read_text(), re.S):
            found.update(re.findall(r"Grant\.([A-Z_]+)", body))
    return found


def check_info(name, path):
    where = f"extensions/{name}/src/main/res/xml/extension_info.xml"
    try:
        root = ET.parse(path).getroot()
    except (ET.ParseError, OSError) as e:
        return problem(where, f"unreadable: {e}")
    if root.tag != "xcadey-extension":
        problem(where, f"the root element must be xcadey-extension, not {root.tag}")
    if not root.get("id"):
        problem(where, "xcadey-extension needs an id")
    ids = set()
    for field in root.iter("data-field"):
        fid = field.get("id")
        if not fid:
            problem(where, "a data-field has no id")
        elif fid in ids:
            problem(where, f"data-field id {fid} is used twice")
        ids.add(fid)
        for attr in ("label", "description"):
            if not field.get(attr):
                problem(where, f"data-field {fid} needs a {attr}")
    check_permissions(name, root, where)


def check_permissions(name, root, where):
    """The XML must declare every switch the extension uses: XCADEY revokes granted switches it doesn't list."""
    blocks = root.findall("permissions")
    if len(blocks) != 1:
        return problem(where, "needs one <permissions> element listing the XCADEY switches the extension uses")
    declared = [p.get("id") for p in blocks[0].findall("permission")]
    for pid in declared:
        if pid not in PERMISSION_IDS:
            problem(where, f"unknown permission id {pid}")
    if len(set(declared)) != len(declared):
        problem(where, "a permission is declared twice")
    ids = grant_ids()
    for grant in sorted(needed_grants(path_of(name) / "src" / "main" / "java")):
        if grant not in ids:
            problem(where, f"Grant.{grant} has no permission id in Grants.java")
        elif ids[grant] not in declared:
            problem(where, f"the settings screen asks for Grant.{grant}: declare {ids[grant]}")
    if root.findall("bonus-action") and "BONUS_ACTIONS" not in declared:
        problem(where, "has bonus actions: declare BONUS_ACTIONS")
    if root.get("fitFile") == "true" and "FIT" not in declared:
        problem(where, "writes FIT data: declare FIT")
    if root.get("mapLayer") == "true" and "MAP" not in declared:
        problem(where, "has a map layer: declare MAP")


def path_of(name):
    return ROOT / "extensions" / name


def main():
    base = sys.argv[sys.argv.index("--base") + 1] if "--base" in sys.argv[:-1] else None
    catalog_path = ROOT / "installer" / "extensions.json"
    catalog = json.loads(catalog_path.read_text())["extensions"]
    listed = {e.get("apk"): e for e in catalog}
    readme = (ROOT / "README.md").read_text()
    modules = sorted(d for d in (ROOT / "extensions").iterdir() if (d / "build.gradle.kts").exists())
    if not modules:
        problem("extensions/", "no extension modules found")

    for d in modules:
        name = d.name
        gradle = (d / "build.gradle.kts").read_text()
        app_id = gradle_value(gradle, "applicationId")
        archive = gradle_value(gradle, "archivesName")
        where = f"extensions/{name}/build.gradle.kts"
        if not app_id:
            problem(where, "no applicationId")
        if archive != f"alpha800-{name}":
            problem(where, f'archivesName must be "alpha800-{name}" (the installer and CI look for that APK)')
        if not re.search(r'implementation\(project\(":common"\)\)', gradle):
            problem(where, 'should depend on project(":common") for the host connection and screens')

        check_manifest(name, d / "src" / "main" / "AndroidManifest.xml")
        check_info(name, d / "src" / "main" / "res" / "xml" / "extension_info.xml")

        ext_readme = d / "README.md"
        if not ext_readme.exists():
            problem(f"extensions/{name}", "no README.md")
        elif not re.search(r"^## Permissions\b", ext_readme.read_text(), re.M):
            problem(f"extensions/{name}/README.md", 'needs a "## Permissions" section listing the XCADEY switches')
        if f"](extensions/{name})" not in readme:
            problem("README.md", f"the extension table has no row linking extensions/{name}")
        if not (d / "src" / "test").exists():
            problem(f"extensions/{name}", "no unit tests in src/test")

        entry = listed.pop(f"apk/alpha800-{name}.apk", None)
        if entry is None:
            problem("installer/extensions.json", f'no entry with "apk": "apk/alpha800-{name}.apk"')
        else:
            if entry.get("package") != app_id:
                problem("installer/extensions.json", f"{name}: package {entry.get('package')} isn't {app_id}")
            for key in ("name", "description"):
                if not entry.get(key):
                    problem("installer/extensions.json", f"{name}: needs a {key}")

    for apk in listed:
        problem("installer/extensions.json", f"{apk} has no extension module")

    if base:
        check_versions(base, modules)

    for secret in ROOT.rglob("*"):
        if secret.suffix in (".jks", ".keystore") and ".gradle" not in secret.parts and "build" not in secret.parts:
            problem(str(secret.relative_to(ROOT)), "signing keys must never be in the repository")

    if problems:
        print("Repository check failed:")
        for p in problems:
            print("  - " + p)
        return 1
    print(f"Repository check passed: {len(modules)} extensions.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
