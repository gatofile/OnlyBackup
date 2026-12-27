#!/usr/bin/env python3
"""Check an OnlyBackup release APK and produce its update feed entry."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("tag")
parser.add_argument("apk", type=Path)
parser.add_argument("--aapt2", default="aapt2")
parser.add_argument("--check-only", action="store_true")
parser.add_argument("--notes", type=Path, default=None, help="text file with what this version adds")
args = parser.parse_args()

if not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+(?:\.[0-9]+)?(?:b[0-9]*)?", args.tag):
    parser.error("Use a release tag such as v1.0.0 or v1.1.20261226.001.")

badging = subprocess.check_output(
    [args.aapt2, "dump", "badging", str(args.apk)], text=True
)
match = re.search(
    r"^package: name='app\.onlybackup' versionCode='([0-9]+)' versionName='([^']+)'",
    badging,
    re.MULTILINE,
)
version = args.tag[1:]
# The version with text messages has an M after its number and is in the same release.
messages = re.sub(r"^([0-9.]+)", r"\1M", version)
if not match or match[2] not in (version, messages) or not 1 <= int(match[1]) <= 2147483647:
    parser.error("The APK must use app.onlybackup, match the tag, and have a valid version code.")
if not args.check_only:
    if args.apk.name != f"OnlyBackup-{match[2]}.apk":
        parser.error("The signed APK filename must match its release version.")
    with args.apk.open("rb") as stream:
        sha256 = hashlib.file_digest(stream, "sha256").hexdigest()
    feed = {
        "packageName": "app.onlybackup",
        "versionCode": int(match[1]),
        "versionName": match[2],
        # The version with messages is kept off the release page, on a branch of its own.
        "apkUrl": f"https://raw.githubusercontent.com/gatofile/OnlyBackup/message-version/{args.apk.name}"
        if match[2] != version else f"https://github.com/gatofile/OnlyBackup/releases/download/{args.tag}/{args.apk.name}",
        "sha256": sha256,
    }
    if args.notes:
        feed["notes"] = args.notes.read_text(encoding="utf-8").strip()
        if not 0 < len(feed["notes"]) <= 1500:
            parser.error("The notes must have 1 to 1500 characters.")
    print(json.dumps(feed, indent=2))
