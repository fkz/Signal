#!/usr/bin/env bash
# Run only on your own machine after reviewing the unsigned build.
set -euo pipefail
if (( $# != 2 )); then echo 'Usage: sign-local.sh /path/to/unsigned.apk /path/to/fkz.p12' >&2; exit 2; fi
tools="${ANDROID_HOME:?}/build-tools/36.0.0"
out=Signal-Teilen-arm64.apk
[[ ! -e "$out" ]] || { echo "Move $out aside first." >&2; exit 1; }
"$tools/zipalign" -c -P 16 4 "$1"
info=$("$tools/aapt2" dump badging "$1")
grep -F "package: name='io.github.fkz.signal'" <<<"$info"
"$tools/apksigner" sign --ks "$2" --ks-key-alias fkz --out "$out" "$1"
"$tools/apksigner" verify --verbose --print-certs "$out"
sha256sum "$out"
