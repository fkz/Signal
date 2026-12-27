#!/usr/bin/env bash
# Preview builds only. Keep the patched checkout and Gradle outputs between runs.
set -euo pipefail
cd "$(dirname "$0")/.."
[[ $# == 1 && $1 == --preview ]] || { echo "Usage: scripts/incremental.sh --preview" >&2; exit 2; }
mkdir -p .local
echo "Preparing preview sources and tools with Nix"
dev=$(scripts/nix-build.sh --dev --out-link .local/dev --print-out-paths)
echo "Nix preparation finished in ${SECONDS}s"
if [[ ! -e work ]]; then
  cp -r "$dev/work" work
  chmod -R u+w work
  echo "$dev" > work/.git/signal-dev
elif [[ $(cat work/.git/signal-dev 2>/dev/null || true) != "$dev" ]]; then
  echo "Existing work/ or changed build inputs. Save edits and move work/ aside before rebuilding." >&2
  exit 1
fi
export JAVA_HOME="$dev/jdk" ANDROID_HOME="$dev/sdk" MAVEN_REPO="$dev/maven"
if [[ -L .local/gradle && ! -O .local/gradle ]]; then
  echo "Gradle cache link is missing its target or points to a directory owned by another user." >&2
  exit 1
fi
GRADLE_USER_HOME=$(realpath -m .local/gradle)
export GRADLE_USER_HOME
mkdir -p "$GRADLE_USER_HOME"
cat "$dev/offline.gradle" scripts/preview.gradle > "$GRADLE_USER_HOME/init.gradle.new"
mv "$GRADLE_USER_HOME/init.gradle.new" "$GRADLE_USER_HOME/init.gradle"
python3 -B -m unittest discover -s tests
echo "Starting offline Gradle preview build"
bash scripts/build.sh --preview

# Check the packaged version independently of the preview Gradle hook.
base=$(sed -n 's/^val canonicalVersionCode = \([0-9]\+\)$/\1/p' work/app/build.gradle.kts)
revision=$(sed -n '3p' upstream.lock)
[[ $base =~ ^[0-9]+$ && $revision =~ ^[1-9][0-9]?$ ]]
expected=$(((base * 100 + revision) * 2 - 1))
if [[ ${BIRD_ABI:-} == x86_64 ]]; then expected=$((expected + 1)); fi
grep -F "package: name='io.github.fkz.signal' versionCode='$expected'" out/badging.txt
