#!/usr/bin/env bash
# Older libgit2 versions cannot load a SHA-256 checkout as a Git flake.
set -euo pipefail
cd "$(dirname "$0")/.."
src=$(mktemp -d)
trap 'rm -rf -- "$src"' EXIT
mkdir "$src"/{scripts,patches,tests}
cp flake.nix flake.lock offline.gradle upstream.lock "$src/"
cp scripts/{prepare.sh,build.sh,maven-aliases.py} "$src/scripts/"
cp patches/*.patch "$src/patches/"
cp tests/test_audio_transcript.py "$src/tests/"
target=default
if [[ ${1:-} == --deps || ${1:-} == --source || ${1:-} == --dev ]]; then
  target=${1#--}
  shift
fi
nix build "path:$src#$target" "$@"
