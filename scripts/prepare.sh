#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
cd "$(dirname "$0")/.."
mapfile -t pin < upstream.lock
[[ ${#pin[@]} == 3 && ${pin[0]} =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && ${pin[1]} =~ ^[0-9a-f]{40}$ && ${pin[2]} =~ ^[1-9][0-9]?$ ]] || { echo "Invalid upstream.lock" >&2; exit 1; }
[[ ! -e work ]] || { echo "Move work/ aside before preparing a new checkout." >&2; exit 1; }
git clone --depth 1 --branch "${pin[0]}" https://github.com/signalapp/Signal-Android.git work
[[ $(git -C work rev-parse HEAD) == "${pin[1]}" ]] || { echo "Tag does not match pinned commit" >&2; exit 1; }
grep -Fxq "val canonicalVersionName = \"${pin[0]#v}\"" work/app/build.gradle.kts
# Review upstream field numbers and reserved ranges before reusing the fork's local tag.
extras=$(sed -n '/^message MessageExtras {/,/^}/p' work/app/src/main/protowire/Database.proto | sha256sum)
if [[ ${extras%% *} != 93008e9c76d9d4a318bced48c6bdb94e8ac5b16d1eedaeb0681e6b400dc8f326 ]]; then
  echo "Upstream MessageExtras changed. Check tag 51060001 and fkzAudioTranscript before updating this guard." >&2
  exit 1
fi
for patch in patches/*.patch; do
  echo "Applying $patch"
  git -C work apply --index --whitespace=error "../$patch"
done
git -C work diff --cached --check
git -C work diff --cached --stat
