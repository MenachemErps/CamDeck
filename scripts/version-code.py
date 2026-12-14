#!/usr/bin/env python3
"""
The versionCode (and the 1.0.N in the release tag) for this build. Review item BUG-1.

It used to be the workflow's run number alone. GitHub starts run numbers at 1 again in a new repository or after the
workflow is renamed, and the repository has moved before. New builds would then look older than the installed one, and
the tablet would say "Up to date" forever.

Now it is the larger of the run number and one more than the highest v1.0.N release tag already in the repository, so
it only ever goes up. While the run number is ahead (the normal case) nothing changes: the number is the run number,
exactly as before. The app reads the same number back from the tag (UpdateManager.versionFromTag), so the two agree.

Usage: version-code.py RUN_NUMBER   (prints the number)
       version-code.py --self-test
"""
import re
import subprocess
import sys

TAG = re.compile(r"^v1\.0\.(\d+)$")


def next_code(run_number, tags):
    highest = 0
    for t in tags:
        m = TAG.match(t.strip())
        if m:
            highest = max(highest, int(m.group(1)))
    return max(run_number, highest + 1)


def self_test():
    assert next_code(5, []) == 5
    assert next_code(400, ["v1.0.350", "v1.0.399"]) == 400, "run number ahead: unchanged"
    assert next_code(1, ["v1.0.350", "junk", "v2.0.999", "v1.0.12x"]) == 351, "restarted run number"
    assert next_code(350, ["v1.0.350"]) == 351, "never the same as a published tag"
    print("version-code self-test passed")


if __name__ == "__main__":
    if sys.argv[1:] == ["--self-test"]:
        self_test()
        sys.exit(0)
    run = int(sys.argv[1])
    out = subprocess.run(["git", "tag", "-l", "v1.0.*"], capture_output=True, text=True, check=True).stdout
    print(next_code(run, out.splitlines()))
