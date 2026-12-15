#!/usr/bin/env bash
set -euo pipefail
export FDROID_PASSWORD=disposable
ks="$RUNNER_TEMP/test.jks"
keytool -genkeypair -storetype JKS -keystore "$ks" -alias repo -keyalg RSA -keysize 2048 -validity 10 -dname CN=Test -storepass:env FDROID_PASSWORD -keypass:env FDROID_PASSWORD
keytool -exportcert -alias repo -keystore "$ks" -storepass:env FDROID_PASSWORD | sha256sum | cut -d' ' -f1 | tr a-f A-F > publisher/fdroid/fingerprint
FDROID_KEYSTORE_B64=$(base64 -w0 "$ks")
export FDROID_KEYSTORE_B64
bash publisher/fdroid/publish.sh
