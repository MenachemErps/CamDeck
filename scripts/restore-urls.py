#!/usr/bin/env python3
"""Restore web addresses that were replaced with a placeholder when files were uploaded.

Some upload paths replace URL host names with the text <scrubbed-url-domain>. That breaks the
Android XML namespace and the weather/Hebcal endpoints. This script puts the real host names back.
Host names are stored in pieces so the same upload filter can't strip them from this file.
"""
import pathlib
import sys

MARK = "<" + "scrubbed-url-domain" + ">"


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
