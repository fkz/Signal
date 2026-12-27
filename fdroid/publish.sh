#!/usr/bin/env bash
set -euo pipefail
base=https://fkz.github.io/Signal
url=$base/fdroid/repo
tools="$ANDROID_HOME/build-tools/36.0.0"
src=$(dirname "$(realpath "$0")")
site="$RUNNER_TEMP/site"
mkdir -p "$site/fdroid/repo" "$site/fdroid/metadata"
cp "$src/io.github.fkz.signal.yml" "$site/fdroid/metadata/"
cp Bird-arm64.apk Bird-x86_64.apk "$RUNNER_TEMP/"
cd "$site/fdroid"
verify() {
  "$tools/apksigner" verify --print-certs "$1" > "$RUNNER_TEMP/cert"
  grep -Fxq "Signer #1 certificate SHA-256 digest: $APK_FP" "$RUNNER_TEMP/cert"
  "$tools/aapt2" dump badging "$1" > "$RUNNER_TEMP/info"
  head -1 "$RUNNER_TEMP/info" | grep -q "^package: name='io.github.fkz.signal' "
  code=$(sed -n "1s/.*versionCode='\\([0-9]*\\)'.*/\\1/p" "$RUNNER_TEMP/info")
  version=$(sed -n "1s/.*versionName='\\([^']*\\)'.*/\\1/p" "$RUNNER_TEMP/info")
  [[ "$code" =~ ^[1-9][0-9]{0,9}$ && "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+-fkz\.[0-9]+$ ]]
}
verify "$RUNNER_TEMP/Bird-arm64.apk"
grep -Fxq "native-code: 'arm64-v8a'" "$RUNNER_TEMP/info"
arm=$code
name=$version
verify "$RUNNER_TEMP/Bird-x86_64.apk"
grep -Fxq "native-code: 'x86_64'" "$RUNNER_TEMP/info"
latest=$code
[[ "$version" == "$name" ]]
(( arm % 2 == 0 && latest == arm + 1 ))
cp "$RUNNER_TEMP/Bird-arm64.apk" "repo/io.github.fkz.signal_$arm.apk"
cp "$RUNNER_TEMP/Bird-x86_64.apk" "repo/io.github.fkz.signal_$latest.apk"
printf '%s\n' "$latest" "$arm" > ../versions.txt
status=$(curl -sSL --retry 3 -o "$RUNNER_TEMP/previous" -w '%{http_code}' "$base/versions.txt")
if [[ "$status" == 200 ]]; then
  curl -fsSL --retry 3 "$url/index-v2.json" -o "$RUNNER_TEMP/previous.json"
  while read -r old; do
    [[ "$old" =~ ^[1-9][0-9]{0,9}$ ]]
    (( old <= latest )) || { echo "Refusing downgrade"; exit 1; }
    file="io.github.fkz.signal_$old.apk"
    curl -fsSL --retry 3 "$url/$file" -o "$RUNNER_TEMP/old.apk"
    verify "$RUNNER_TEMP/old.apk"
    [[ "$code" == "$old" ]]
    if [[ -f "repo/$file" ]]; then
      cmp "$RUNNER_TEMP/old.apk" "repo/$file"
      continue
    fi
    cp "$RUNNER_TEMP/old.apk" "repo/$file"
    echo "$old" >> ../versions.txt
    if [[ $(wc -l < ../versions.txt) -ge 4 ]]; then break; fi
  done < "$RUNNER_TEMP/previous"
elif [[ "$status" != 404 ]]; then
  exit 1
fi
printf 'CurrentVersion: %s\nCurrentVersionCode: %s\n' "$name" "$latest" >> metadata/io.github.fkz.signal.yml
fp=$(cat "$src/fingerprint")
[[ "$fp" =~ ^[0-9A-F]{64}$ ]]
link="$url?fingerprint=$fp"
qrencode -s 10 -o ../repo.png "$link"
sed -e "s|REPO_LINK|$link|g;s|REPO_FP|$fp|g;s|APK_FP|$APK_FP|g;s|VERSION_NAME|$name|g" "$src/index.html" > ../index.html
umask 077
ks=$(mktemp "$RUNNER_TEMP/repo-key.XXXXXXXX")
trap 'rm -f "$ks" config.yml; rm -rf metadata tmp stats' EXIT
printf '%s' "$FDROID_KEYSTORE_B64" | base64 -d > "$ks"
unset FDROID_KEYSTORE_B64
actual=$(keytool -exportcert -alias repo -keystore "$ks" -storepass:env FDROID_PASSWORD | sha256sum | cut -d' ' -f1)
[[ "${actual^^}" == "$fp" ]]
cat > config.yml <<CONFIG
repo_url: $url
repo_name: Bird
repo_description: Unofficial ARM64 and x86_64 builds of Bird
repo_keyalias: repo
keystore: $ks
keystorepass: '$FDROID_PASSWORD'
keypass: '$FDROID_PASSWORD'
sdk_path: $ANDROID_HOME
apksigner: $tools/apksigner
CONFIG
unset FDROID_PASSWORD
if [[ -f "$RUNNER_TEMP/previous.json" ]]; then
  python3 "$src/dates.py" "$RUNNER_TEMP/previous.json"
  fdroid update --use-date-from-apk
  python3 "$src/dates.py" "$RUNNER_TEMP/previous.json" repo/index-v2.json
else
  fdroid update
fi
jarsigner -verify repo/entry.jar
jarsigner -verify repo/index-v1.jar
jq -e --argjson arm "$arm" --argjson x86 "$latest" --arg name "$name" '
  .packages["io.github.fkz.signal"].versions
  | map(.manifest | select(.versionName == $name))
  | any(.versionCode == $arm and .nativecode == ["arm64-v8a"])
    and any(.versionCode == $x86 and .nativecode == ["x86_64"])
' repo/index-v2.json
mkdir -p "$RUNNER_TEMP/public/fdroid"
cp -r repo "$RUNNER_TEMP/public/fdroid/"
cp -r "$src/preview" "$RUNNER_TEMP/public/"
cp ../{index.html,repo.png,versions.txt} "$RUNNER_TEMP/public/"
test "$(du -sb "$RUNNER_TEMP/public" | cut -f1)" -lt 990000000
if [[ -n ${GITHUB_OUTPUT:-} ]]; then
  echo "published=$name" >> "$GITHUB_OUTPUT"
fi
