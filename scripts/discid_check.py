#!/usr/bin/env python3
"""Reference implementation of the MusicBrainz disc ID, used to produce the expected values in DiscIdTest.kt.

Run:  python3 scripts/discid_check.py

Expected output:
  six-track example : 49HHV7Eb8UKF3aQiNmu1GR8vKTY-
  enhanced CD       : yx3WMFPw7g5gea_dUr.zZO2Sqkw-

The first value is the one I remember from MusicBrainz's "Disc ID Calculation" page for its 6-track example. When I
fetched that page the text was cut off before its printed answer, so that match is NOT independently confirmed.
Compare it against the page (or run a real disc through libdiscid or a lookup) before relying on it.
"""
import base64
import hashlib


def disc_id(first, last, leadout, starts):
    """starts: {track_number: start_lba}; every offset gets +150 (the lead-in)."""
    s = "%02X%02X" % (first, last)
    for i in range(100):
        off = leadout + 150 if i == 0 else (starts[i] + 150 if i in starts else 0)
        s += "%08X" % off
    d = hashlib.sha1(s.encode("ascii")).digest()
    return base64.b64encode(d).decode().replace("+", ".").replace("/", "_").replace("=", "-")


if __name__ == "__main__":
    six = {1: 0, 2: 15213, 3: 32164, 4: 46442, 5: 63264, 6: 80339}
    print("six-track example :", disc_id(1, 6, 95312, six))
    # Enhanced CD: 3 audio tracks and a data track at 60000, so the audio part ends 11400 sectors earlier.
    print("enhanced CD       :", disc_id(1, 3, 60000 - 11400, {1: 0, 2: 15000, 3: 30000}))
