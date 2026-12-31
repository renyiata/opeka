#!/usr/bin/env python3
"""Checks what the released app may do (SYS-22). Run it from app/:

    ./gradlew :mobile:processReleaseManifest -PreleaseVersion=0.0.2
    ./gradlew -q :mobile:dependencies --configuration releaseRuntimeClasspath > build/dependencies.txt
    ../.github/scripts/check-release.py

Build the 3D view before this: `npm run build` in world/. `--apk <file>` also looks for it in a built app.

After a deliberate change of the dependencies, `check-release.py --accept-dependencies` rewrites the reviewed list.
Review its diff: everything in it runs with the user's health data. docs/architecture.md section 6 gives the reasons.
"""

import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from datetime import datetime, timedelta
from pathlib import Path

ANDROID = "{http://schemas.android.com/apk/res/android}"
MANIFEST = Path("mobile/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml")
RESOLVED = Path("build/dependencies.txt")
REVIEWED = Path("../.github/release-dependencies.txt")
WORLD = Path("../world/dist/app")
CERTIFICATE = Path("mobile/src/main/res/raw/caddy_root.pem")
FINGERPRINT = Path("../.github/caddy-root.sha256")

PERMISSIONS = {
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.WAKE_LOCK",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.USE_EXACT_ALARM",
    "app.opeka.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
# Android itself must be able to start these. The permission is one that only Android has.
EXPORTED = {
    "app.opeka.mobile.MainActivity": None,
    "androidx.work.impl.background.systemjob.SystemJobService": "android.permission.BIND_JOB_SERVICE",
}
INITIALIZERS = {"androidx.work.WorkManagerInitializer", "androidx.lifecycle.ProcessLifecycleInitializer"}
LOGGING = re.compile(r"\bLog\.[a-z]+\(|\bprintln\(|\bprintStackTrace\(|\bSystem\.(out|err)\b|android\.util\.Log\b|\bTimber\b")

problems: list[str] = []


def expect(ok: bool, problem: str) -> None:
    if not ok:
        problems.append(problem)


def check_manifest() -> None:
    root = ET.parse(MANIFEST).getroot()
    used = {e.get(ANDROID + "name", "") for tag in ("uses-permission", "uses-permission-sdk-23") for e in root.iter(tag)}
    expect(used == PERMISSIONS, f"Permissions changed: {sorted(used ^ PERMISSIONS)}")
    scan = next(e for e in root.iter("uses-permission") if e.get(ANDROID + "name", "").endswith("BLUETOOTH_SCAN"))
    expect(scan.get(ANDROID + "usesPermissionFlags") == "neverForLocation", "BLUETOOTH_SCAN must be neverForLocation")

    app = root.find("application")
    assert app is not None
    expect(app.get(ANDROID + "debuggable", "false") == "false", "The release is debuggable")
    expect(app.get(ANDROID + "testOnly", "false") == "false", "The release is testOnly")
    expect(app.get(ANDROID + "allowBackup") == "false", "allowBackup must be false")
    expect(bool(app.get(ANDROID + "dataExtractionRules")), "Data extraction rules are missing")
    expect(app.get(ANDROID + "usesCleartextTraffic", "false") == "false", "Cleartext is allowed")
    expect(bool(app.get(ANDROID + "networkSecurityConfig")), "The network security configuration is missing")

    settings = {m.get(ANDROID + "name"): m.get(ANDROID + "value") for m in app.findall("meta-data")}
    expect(settings.get("android.webkit.WebView.MetricsOptOut") == "true", "The web view reports how it is used")
    expect(settings.get("android.webkit.WebView.EnableSafeBrowsing") == "false", "The web view reports addresses")

    exported = {}
    for tag in ("activity", "activity-alias", "service", "receiver", "provider"):
        for part in app.iter(tag):
            name = part.get(ANDROID + "name", "")
            if part.get(ANDROID + "exported", "true" if part.find("intent-filter") is not None else "false") == "true":
                exported[name] = part.get(ANDROID + "permission")
            expect(tag != "provider" or "FileProvider" not in name, f"File provider: {name}")
            if name == "androidx.startup.InitializationProvider":
                found = {m.get(ANDROID + "name") for m in part.iter("meta-data")}
                expect(found == INITIALIZERS, f"Started with the app: {sorted(map(str, found ^ INITIALIZERS))}")
    expect(exported == EXPORTED, f"Exported components changed: {exported}")
    expect(not list(root.iter("data")), "There is a deep link")
    actions = {a.get(ANDROID + "name") for f in app.iter("activity") for a in f.iter("action")}
    expect(actions == {"android.intent.action.MAIN"}, f"The app answers other apps: {actions}")


def check_resources() -> None:
    config = ET.parse("mobile/src/main/res/xml/network_security_config.xml").getroot()
    expect(all(e.get("cleartextTrafficPermitted") == "false" for e in config), "Cleartext is allowed")
    expect([c.get("src") for c in config.iter("certificates")] == ["system", "@raw/caddy_root"], "Another certificate is trusted")
    expect([d.text for d in config.iter("domain")] == ["brickyard.home.arpa"], "Another host is trusted")
    expect(config.find("debug-overrides") is None, "There are debug overrides")
    rules = ET.parse("mobile/src/main/res/xml/data_extraction_rules.xml").getroot()
    for way in ("cloud-backup", "device-transfer"):
        section = rules.find(way)
        excluded = set() if section is None else {e.get("domain") for e in section.iter("exclude")}
        expect(
            {"root", "file", "database", "sharedpref", "external"} <= excluded and next(section.iter("include"), None) is None,
            f"{way} is not fully off",
        )


def check_world() -> None:
    files = {p.relative_to(WORLD).as_posix(): p.read_bytes() for p in WORLD.rglob("*") if p.is_file()}
    expect("world/app.html" in files and any(name.endswith(".js") for name in files), "The 3D view is not built")
    expect(all(name.startswith("world/") for name in files), "There are other files beside the 3D view")
    if "--apk" in sys.argv:
        with zipfile.ZipFile(sys.argv[sys.argv.index("--apk") + 1]) as apk:
            bundled = {n.removeprefix("assets/"): apk.read(n) for n in apk.namelist() if n.startswith("assets/world/")}
        expect(bundled == files, "The app doesn't have the 3D view that was built")


def check_code() -> None:
    for file in [*Path("mobile/src/main").rglob("*.kt"), *Path("core/src/main").rglob("*.kt")]:
        for number, line in enumerate(file.read_text().splitlines(), 1):
            expect(not LOGGING.search(line), f"{file}:{number} writes to the log")


def check_dependencies() -> None:
    found = set()
    for line in RESOLVED.read_text().splitlines():
        # A constraint (c) names a version, but adds nothing.
        match = re.search(r"--- ([\w.-]+:[\w.-]+)(?::([^ ]+))?(?: -> ([^ ]+))?", line)
        if match and not line.endswith("(c)"):
            expect("FAILED" not in line, f"Not resolved: {line}")
            found.add(f"{match[1]}:{match[3] or match[2]}")
    expect(len(found) > 50, "The list of dependencies is not complete")
    if "--accept-dependencies" in sys.argv:
        REVIEWED.write_text("\n".join(sorted(found)) + "\n")
    changed = found ^ set(REVIEWED.read_text().split())
    expect(not changed, f"Dependencies differ from .github/release-dependencies.txt: {sorted(changed)}")
    watched = re.compile(r"firebase|gms|analytics|crashlytics|sentry|bugsnag|appcenter|admob|play-services", re.I)
    expect(not any(watched.search(d) for d in found), "There is a tracking, advertising or crash reporting library")


def check_certificate() -> None:
    text = CERTIFICATE.read_text()
    expect("PRIVATE KEY" not in text and text.count("-----BEGIN ") == 1, "Only one public certificate may be bundled")
    raw = [p.name for p in CERTIFICATE.parent.iterdir()]
    expect(raw == [CERTIFICATE.name], f"Other raw files: {raw}")
    shown = subprocess.run(
        ["keytool", "-J-Duser.language=en", "-J-Duser.timezone=UTC", "-printcert", "-file", str(CERTIFICATE)],
        capture_output=True, text=True, check=True,
    ).stdout
    expect("CA:true" in shown, "The certificate is not a root")
    until = re.search(r"until: \w+ (\w+ \d+ [\d:]+) \w+ (\d+)", shown)
    sha = re.search(r"SHA256: ([0-9A-F:]+)", shown)
    assert until and sha
    ends = datetime.strptime(f"{until[1]} {until[2]}", "%b %d %H:%M:%S %Y")
    expect(ends > datetime.now() + timedelta(days=180), f"The certificate ends on {ends:%Y-%m-%d}")
    known = FINGERPRINT.read_text().strip() if FINGERPRINT.exists() else "none"
    expect(sha[1] == known, f"The bundled certificate is {sha[1]}, but .github/caddy-root.sha256 says {known}")


for check in (check_manifest, check_resources, check_world, check_code, check_dependencies, check_certificate):
    check()
for problem in problems:
    print(f"::error::{problem}")
if not problems:
    print("The release asks for, opens, contains and trusts only what was reviewed.")
sys.exit(1 if problems else 0)
