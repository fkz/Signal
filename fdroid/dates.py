"""Preserve first publication times across clean F-Droid builds."""
import hashlib
import json
import os
import sys
from pathlib import Path

# Original signed index for 8.39.2-fkz.1, before the first index rebuild.
FIRST_PUBLISHED = {
    "7a1c57e61f0d4c4a9afafcac9f1921b4a7cd539f62ef4b032a7bef35799b6e12": 1797358346000
}


def dates(index):
    versions = index["packages"]["io.github.fkz.signal"]["versions"]
    return {v["file"]["sha256"]: v["added"] for v in versions.values()}


def main():
    previous = dates(json.loads(Path(sys.argv[1]).read_text()))
    previous.update(FIRST_PUBLISHED)
    if len(sys.argv) == 3:
        for digest, added in dates(json.loads(Path(sys.argv[2]).read_text())).items():
            if digest in previous and previous[digest] != added:
                raise SystemExit(f"Publication date changed for {digest}")
        return
    for apk in Path("repo").glob("*.apk"):
        with apk.open("rb") as stream:
            digest = hashlib.file_digest(stream, "sha256").hexdigest()
        if digest in previous:
            stamp = previous[digest] // 1000
            os.utime(apk, (stamp, stamp))


if __name__ == "__main__":
    main()
