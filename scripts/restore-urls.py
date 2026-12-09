#!/usr/bin/env python3
"""Restore web addresses that were replaced with a placeholder when files were uploaded.

Some upload paths replace URL host names with the text <scrubbed-url-domain>. That breaks the
Android XML namespace and the weather/Hebcal endpoints. This script puts the real host names back.
Host names are stored in pieces so the same upload filter can't strip them from this file.

Two passes:
  1. FIXES: named files where the host names must be put back one by one, in order (Kotlin endpoints, the manifest).
  2. Resource XML: every file under app/src/main/res gets its namespace lines repaired, so a new drawable
     or layout never needs to be added to a list. Only the namespace addresses are repaired this way.
"""
import pathlib
import sys

MARK = "<" + "scrubbed-url-domain" + ">"
SCHEME = "http" + ":" + "//"


def host(*parts):
    return ".".join(parts)


ANDROID = host("schemas", "android", "com")
METEO = host("api", "open-meteo", "com")
GEO = host("geocoding-api", "open-meteo", "com")
HEBCAL = host("www", "hebcal", "com")

# File -> host names in the order the placeholders appear in that file.
FIXES = {
    "app/src/main/AndroidManifest.xml": [ANDROID, ANDROID],
    "app/src/main/res/drawable/ic_launcher_foreground.xml": [ANDROID],
    "app/src/main/res/drawable/ic_stat_camdeck.xml": [ANDROID],
    "app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml": [ANDROID],
    "app/src/main/java/app/camdeck/info/WeatherRepository.kt": [METEO, GEO],
    "app/src/main/java/app/camdeck/info/JewishCalendar.kt": [HEBCAL],
}

# Resource XML: the only addresses these files legitimately contain are the Android namespaces.
NAMESPACES = {
    SCHEME + MARK + "/apk/res/android": SCHEME + ANDROID + "/apk/res/android",
    SCHEME + MARK + "/aapt": SCHEME + ANDROID + "/aapt",
    SCHEME + MARK + "/tools": SCHEME + ANDROID + "/tools",
}


def main():
    root = pathlib.Path(__file__).resolve().parent.parent
    changed = 0
    for rel, hosts in FIXES.items():
        path = root / rel
        if not path.exists():
            print(f"[skip] {rel} not found")
            continue
        text = path.read_text(encoding="utf-8")
        count = text.count(MARK)
        if count == 0:
            print(f"[ok]   {rel}")
            continue
        if count != len(hosts):
            print(f"[FAIL] {rel}: found {count} placeholders, expected {len(hosts)}")
            sys.exit(1)
        for h in hosts:
            text = text.replace(MARK, h, 1)
        path.write_text(text, encoding="utf-8")
        changed += 1
        print(f"[fix]  {rel}: restored {count}")

    res = root / "app" / "src" / "main" / "res"
    if res.exists():
        for path in sorted(res.rglob("*.xml")):
            text = path.read_text(encoding="utf-8")
            if MARK not in text:
                continue
            fixed = text
            for bad, good in NAMESPACES.items():
                fixed = fixed.replace(bad, good)
            if fixed != text:
                path.write_text(fixed, encoding="utf-8")
                changed += 1
                print(f"[fix]  {path.relative_to(root)}: restored namespaces")

    # Any placeholder left anywhere else is an error worth seeing.
    leftovers = [str(p.relative_to(root)) for p in root.rglob("*")
                 if p.is_file() and ".git" not in p.parts and p.suffix in {".xml", ".kt", ".kts"}
                 and MARK in p.read_text(encoding="utf-8", errors="ignore")]
    if leftovers:
        print("[FAIL] placeholders remain in: " + ", ".join(leftovers))
        sys.exit(1)
    print(f"Done. {changed} file(s) fixed.")


if __name__ == "__main__":
    main()
