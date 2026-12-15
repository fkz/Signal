#!/usr/bin/env bash
set -euo pipefail
sudo apt-get update -qq
sudo apt-get install -y --no-install-recommends qrencode libmagic1
python3 -m venv "$RUNNER_TEMP/venv"
"$RUNNER_TEMP/venv/bin/pip" install --quiet fdroidserver==2.4.6
echo "$RUNNER_TEMP/venv/bin" >> "$GITHUB_PATH"
