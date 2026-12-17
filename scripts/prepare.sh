#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
cd "$(dirname "$0")/.."
mapfile -t pin < upstream.lock
sri="^sha256-[A-Za-z0-9+/]{43}=$"
[[ ${#pin[@]} == 5 && ${pin[0]} =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ && ${pin[1]} =~ ^[0-9a-f]{40}$ && ${pin[2]} =~ ^[1-9][0-9]?$ && ${pin[3]} =~ $sri && ${pin[4]} =~ $sri ]] || { echo "Invalid upstream.lock" >&2; exit 1; }
if [[ ${1:-} != --existing ]]; then
  [[ ! -e work ]] || { echo "Move work/ aside before preparing a new checkout." >&2; exit 1; }
  git clone --depth 1 --branch "${pin[0]}" https://github.com/signalapp/Signal-Android.git work
fi
[[ $(git -C work rev-parse HEAD) == "${pin[1]}" ]] || { echo "Tag does not match pinned commit" >&2; exit 1; }
grep -Fxq "val canonicalVersionName = \"${pin[0]#v}\"" work/app/build.gradle.kts
empty=$(mktemp -d)
trap 'rmdir "$empty"' EXIT
for patch in patches/*.patch; do
  echo "Applying $patch"
  git -C work apply --index --whitespace=error "../$patch"
  files=${patch%%-*}
  if [[ -d $files ]]; then
    # Diff against an empty directory so Git rejects existing targets.
    # Strip b/patches/NNNN/ and accept diff's exit code 1 for differences.
    { git diff --no-index --binary --dst-prefix=b/ -- "$empty" "$files" || [[ $? == 1 ]]; } |
      git -C work apply -p3 --index --whitespace=error
  fi
done
git -C work diff --cached --check
git -C work diff --cached --stat
