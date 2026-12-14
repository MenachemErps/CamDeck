#!/usr/bin/env python3
"""
Turns Android lint's XML into a short Markdown summary for the CI run (review CI-2).

Usage: lint-summary.py BASELINE_XML REPORT_XML

- BASELINE_XML (app/lint-baseline.xml): problems that were already in the code when lint was switched on. They don't fail the build;
  they are listed here, grouped by check, so they can be worked through over time.
- REPORT_XML (the lint run's report): problems lint found that are NOT in the baseline, i.e. new ones. A new error fails the build.

A missing or unreadable file is reported as such; this script never fails the build itself.
"""
import sys
import xml.etree.ElementTree as ET
from collections import Counter

MAX_NEW = 40
MAX_KNOWN_ERRORS = 60
MAX_CHECKS = 40


def issues(path):
    try:
        root = ET.parse(path).getroot()
    except Exception:
        return None
    out = []
    for i in root.iter("issue"):
        loc = i.find("location")
        file = loc.get("file", "") if loc is not None else ""
        line = loc.get("line", "") if loc is not None else ""
        if "/src/" in file:
            file = "src/" + file.split("/src/", 1)[1]
        out.append({
            "id": i.get("id", "?"),
            "severity": i.get("severity", "?"),
            "message": (i.get("message", "") or "").replace("\n", " ").replace("|", "/")[:200],
            "where": file + (":" + line if line else ""),
        })
    return out


def is_error(i):
    return i["severity"] in ("Error", "Fatal")


def main():
    base_path = sys.argv[1] if len(sys.argv) > 1 else "app/lint-baseline.xml"
    rep_path = sys.argv[2] if len(sys.argv) > 2 else "app/build/reports/lint/lint-release.xml"
    base = issues(base_path)
    new = issues(rep_path)
    print("## Lint")
    print()
    if new is None:
        print("The lint report wasn't found (lint didn't finish).")
    else:
        errs = [i for i in new if is_error(i)]
        print(f"**New problems (not in the baseline): {len(new)}**, of which {len(errs)} error(s). A new error fails the build.")
        for i in sorted(new, key=lambda x: (not is_error(x), x["id"]))[:MAX_NEW]:
            print(f"- {i['severity']} `{i['id']}` {i['where']}: {i['message']}")
        if len(new) > MAX_NEW:
            print(f"- ... and {len(new) - MAX_NEW} more")
    print()
    if base is None:
        print("No baseline file yet.")
        return
    errs = [i for i in base if is_error(i)]
    print(f"**Already known (baseline): {len(base)} problem(s)**, of which {len(errs)} error(s).")
    print()
    print("| Check | Severity | Count |")
    print("|---|---|---|")
    counts = Counter((i["id"], i["severity"]) for i in base)
    for (cid, sev), n in sorted(counts.items(), key=lambda kv: (kv[0][1] not in ("Fatal", "Error"), -kv[1]))[:MAX_CHECKS]:
        print(f"| `{cid}` | {sev} | {n} |")
    if len(counts) > MAX_CHECKS:
        print(f"| ... {len(counts) - MAX_CHECKS} more checks | | |")
    if errs:
        print()
        print("Known errors:")
        for i in errs[:MAX_KNOWN_ERRORS]:
            print(f"- `{i['id']}` {i['where']}: {i['message']}")
        if len(errs) > MAX_KNOWN_ERRORS:
            print(f"- ... and {len(errs) - MAX_KNOWN_ERRORS} more")


if __name__ == "__main__":
    try:
        main()
    except Exception as e:  # never break the build over the summary
        print(f"(The lint summary couldn't be made: {e})")
