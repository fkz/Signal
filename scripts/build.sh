#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
abi=${BIRD_ABI:-arm64-v8a}
case "$abi" in
  arm64-v8a|x86_64) ;;
  *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
esac
mapfile -t pin < upstream.lock
version_name="${pin[0]#v}-fkz.${pin[2]}"
if [[ ${1:-} == --preview ]]; then
  version_name+="-preview"
fi
[[ $(git -C work rev-parse HEAD) == "${pin[1]}" ]]
tools="${ANDROID_HOME:?}/build-tools/36.0.0"
mkdir -p out
(
  cd work
  ./gradlew --no-daemon --no-configuration-cache --max-workers=1 \
    -Pkotlin.compiler.execution.strategy=in-process -Dorg.gradle.parallel=false \
    "-Dorg.gradle.jvmargs=-Xmx${BUILD_HEAP_MB:-6100}m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -XX:MaxMetaspaceSize=1g -Dcom.android.tools.r8.deterministicdebugging=true -XX:+UnlockExperimentalVMOptions -XX:hashCode=3" \
    "-PforkRevision=${pin[2]}" -Pandroid.injected.testOnly=false \
    -Pandroid.injected.build.abi=${abi} :Signal-Android:assembleGithubProdRelease
)
shopt -s nullglob
apks=(work/app/build/intermediates/apk/githubProd/release/*${abi}*.apk)
[[ ${#apks[@]} == 1 ]] || { find work/app/build -name '*.apk'; exit 1; }
cp "${apks[0]}" out/unsigned.apk
"$tools/aapt2" dump badging out/unsigned.apk >out/badging.txt
grep -F "package: name='io.github.fkz.signal'" out/badging.txt
grep -F "versionName='$version_name'" out/badging.txt
grep -Fx "native-code: '${abi}'" out/badging.txt
"$tools/aapt2" dump xmltree out/unsigned.apk --file AndroidManifest.xml >out/manifest.txt
if grep -E ':(testOnly|debuggable|isSplitRequired)\(.*\)=true' out/manifest.txt; then exit 1; fi
grep -F 'io.github.fkz.signal.part"' out/manifest.txt
"$tools/zipalign" -c -P 16 4 out/unsigned.apk
sha256sum out/unsigned.apk
