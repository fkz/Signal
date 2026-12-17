# Bird for Android

[Install with F-Droid](#install-with-f-droid) · [Download the latest signed preview APK](https://fkz.github.io/Signal/preview/) (GitHub sign-in required)

Bird is an unofficial ARM64 build of [Signal Android](https://github.com/signalapp/Signal-Android) that lets you share a single attachment, such as a voice message or photo, directly from a chat to another app. View-once media and albums are excluded.

The Bird icon adapts [Kingfisher icon.svg](https://commons.wikimedia.org/wiki/File:Kingfisher_icon.svg) (vector by Hogweard, silhouette by W.carter, photo by Andreas Trepte) under [CC BY-SA 2.5](https://creativecommons.org/licenses/by-sa/2.5/). The adapted icon is mirrored, recolored and paired with an envelope. The adapted icon artwork is also available under CC BY-SA 2.5.

This repository contains the [patches](patches), the [pinned upstream version](upstream.lock) and the tools to build and update the app. The build downloads Signal's source code and verifies the Gradle distribution checksum. Private keys and APKs stay out of Git.

The GitHub build uses `io.github.fkz.signal` for both the application ID and Android account type. It appears as **Bird** in the launcher and stores its data separately. You can install it alongside official Signal and the earlier `.teilentest` build. It cannot update either of them in place.

**Use a separate phone number for testing.** This build connects to Signal's production servers. Registering your active number again can disconnect your current primary device, even though the apps have different IDs.

## Install with F-Droid

Open the [repository page](https://fkz.github.io/Signal/) and scan the QR code or add `https://fkz.github.io/Signal/fdroid/repo` in F-Droid. Verify the SHA-256 fingerprint of the repository key before trusting it.

```text
BACC588E78F6BA9EE14C61C58FF6E125F2B0C4971AE7509E01F571B1D9F4A2E3
```

The repository serves up to three approved versions. The APK certificate stays the same across updates. F-Droid checks for updates according to your client settings.

## Transcribe an audio message

Install a provider for the [Open Transcribe API](https://github.com/23rd/Scrib/blob/master/CONTRACT.md)
and set up a local model. In Anti-Vocale, enable **Settings → Automation → Open Transcribe API**.
Long press a downloaded audio message, select **Transcribe** and choose a trusted app.
That app receives the recording and may retain its own copy or transcript.
View-once messages are excluded. The indicator and optional partial text appear
under the player. Progress shows elapsed time and, when timed segments and
audio duration are available, an estimated percentage. With only segment
times it shows the audio processed. Tap the banner in a chat or the chat list
to return to the message. Jobs run one at a time across chat changes while
the Signal process lives. Unfinished jobs do not survive process termination.

Long press the audio and choose **Transcribe** again to replace or delete a
saved transcript. A failed retry leaves the old result intact.

**Settings → Chats → Automatically transcribe incoming voice messages** is
off by default. Choosing an app sends it downloaded incoming voice notes from
accepted chats, including disappearing messages. This can expose recordings
to a provider that stores or uploads them. Stories, blocked contacts, view-once
media and backfill jobs are excluded. Turning the setting off prevents queued
automatic requests from starting. It cannot revoke audio already shared.

Tap **Transcript details** to read the transcript full screen. Play, pause
or drag the same audio waveform used in chat. Tap the speed next to the
waveform to cycle through 1×, 1.5×, 2× and 0.5×. Tap a timestamp or its text to
play from that point without leaving the screen. Provider and engine
information appear below the transcript.
During playback the current segment is centered and bold in the transcript.
Drag the audio slider to preview a timestamp even while paused. Scroll the
transcript to read ahead or back without changing playback. Tap **Live** to
follow playback again, or tap a segment to play from there. Recordings
without timed segments keep the plain transcript. The standard does not identify the exact model. Missing metadata
is never inferred from an engine name. A new successful run replaces the prior result.

The final transcript stays in the local SQLCipher database. It does not replace
the body or caption and is not sent to chat participants. The provider's
history is independent. Local transcript data is excluded from the legacy
backup export and has no field in the standard Signal chat backup.

Patch 0006 creates the fork-only table `fkz_audio_transcript` on opening the
primary database. It leaves Signal's database version, migrations and message
protobuf unchanged. Foreign keys remove the row when either the message or
the attachment is deleted. When updating upstream, check for changes to those
tables and backup handling. Test the schema after preparing the source with
`python3 tests/test_audio_transcript.py`.

## Linked devices in contact profiles

Open a one-to-one chat and tap the contact's name. The profile shows how many linked devices this app knows about, excluding the primary device. The count comes from local Signal sessions and may lag behind device changes. A zero means there are no known secondary sessions. The row stays hidden for groups, Note to Self, release notes, unregistered contacts and unavailable addresses.

This [patch](patches/0005-contact-linked-devices.patch) adapts [Molly's linked device count](https://github.com/mollyim/mollyim-android/commit/4c4bc29f2b6492e7bca0ced259b7b9c4b824b45f) to Signal's Compose contact screen.

## Internal details and Labs

This release build keeps Signal's **Internal Details** buttons for messages and conversations. In **Settings → Internal Settings**, use the **'Internal Details' button** switch to hide or show the conversation button. **Settings → Labs** exposes Signal's experimental features with their upstream defaults. Several start enabled, including plaintext chat export. Exported text can contain private messages.

The [UI patch](patches/0004-internal-details-and-labs.patch) leaves Android debugging and the global internal-user flag unchanged. Some internal controls still require a debug build or an internal account. **Disable internal user flag** temporarily hides these additions until the app process restarts.

## Build with GitHub Actions

Fresh builds use the same Nix flake as local builds through `scripts/nix-build.sh`.
Reusing a verified artifact skips Nix entirely. Signing runs on a separate runner.

Open [Signal Teilen ARM64](https://github.com/fkz/Signal/actions/workflows/build.yml), select **Run workflow** and choose `main`.

- **Unsigned build** — Leave signing unchecked. Pull requests targeting `main` also run unsigned builds. Download **unsigned-arm64** from **Artifacts** and extract `unsigned.apk`. Sign it before installing.
- **Signed build** — After configuring signing, select the signing checkbox. Review the commit and workflow after the build finishes. Under **Review deployments**, approve the **signing** environment. Download **Signal-Teilen-arm64**, extract the archive and open the APK. The archive also includes `SHA256SUMS`.
- **Sign and publish without rebuilding** — Enable signing, enter the successful main push run ID in `unsigned_run_id` and copy the SHA-256 next to `out/unsigned.apk` from its build log into `unsigned_apk_sha256`. The archive has a different checksum. Check the source commit and APK digest in the run summary before approving **signing**. Unsigned artifacts expire after seven days.

Every successful push build on `main` requests approval for signing and publication. Manual runs on `main` request approval only when signing is enabled. Reject the deployment to keep a build unsigned. The signing job requires approval in the **signing** environment. It runs on a fresh runner without running Gradle. It checks out publication tools only after signing the APK. It checks the APK digest, application ID and alignment before signing, then verifies the signing certificate fingerprint. After signing, the workflow publishes the APK and a signed F-Droid index to GitHub Pages. It does not create GitHub Releases.

## Build locally with Nix

On x86_64 Linux with flakes enabled, run

```bash
nix build
```

The flake enables the Android SDK license for this build and supplies JDK 21,
the SDK and the NDK. It applies the patches, runs the transcript tests and
checks the release APK. Find the unsigned ARM64 APK at `result/unsigned.apk`
alongside `badging.txt` and `manifest.txt`. Sign it separately before installing.

If Nix reports `unknown object format 'sha256'`, run `scripts/nix-build.sh`.
It copies the build inputs into a temporary directory and runs the same flake
without Git discovery. Avoid `nix build path:.` in a working checkout because
that can copy ignored files, including private keys, into the Nix store.

The flake offers the public [signal cache](https://app.cachix.org/cache/signal).
Accept its settings if you trust the cache and your Nix daemon permits it.
CI reads from the cache on fresh builds. To populate it, set the repository
secret `CACHIX_AUTH_TOKEN` to a write token scoped to `signal`. Cachix uploads Nix build
outputs as they finish on pushes to `main` and on pull requests from branches
in this repository, except Dependabot PRs.
This can include the unsigned APK and Android SDK components. Check
[Android SDK redistribution terms](https://developer.android.com/studio)
before publishing these outputs. Fork PRs, Dependabot PRs and manual builds only
read from the cache. Treat everyone who can push branches here as a trusted
cache writer. PR outputs are public even before merge. If the Nix inputs
(including the fork revision) stay unchanged, the main build can fetch the
unsigned APK from Cachix after merge. Signing runs separately without Cachix.

On a cold cache the first build runs Gradle twice. The network-enabled step collects a
hash-pinned Maven repository. The APK step uses that repository offline.
After an upstream update, set line four of `upstream.lock` to the SRI zero hash,
run `scripts/nix-build.sh --source --no-link` and record the reported hash after verifying the commit.
Line five pins the complete Maven repository used by the offline build. To refresh it,
set only line five to `sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=`
and run `scripts/nix-build.sh --deps --no-link -L`. Check the dependency changes
and the derivation name before recording the reported hash. Rebuild with the
pinned hash and verify the full ARM64 build. Never accept unexplained changes.

## Fast preview for manual installation

Bookmark [the latest signed preview](https://fkz.github.io/Signal/preview/) on your phone.
Open it while signed in to GitHub. It redirects to the newest available APK
from a successful preview build on `main`. Downloads expire after seven days.

On pushes to `main`, [ARM64 Preview](https://github.com/fkz/Signal/actions/workflows/preview.yml)
runs alongside the release workflow. You can also start it manually. Only
`main` can request signing. Review the commit and approve the preview's
**signing** deployment separately. While signed in to GitHub, tap
**Download signed ARM64 preview APK** in the run summary and open
`Signal-Teilen-Preview-arm64.apk` on your phone. The summary includes the
SHA-256 checksum. The download expires after seven days. Previews never publish to F-Droid or
advance the fork revision.

The preview skips R8 optimization and obfuscation. It keeps debugging off
and uses the release app ID, signing certificate and visible version name.
Its Android version code is one lower than the corresponding release.
For example, the preview of `8.39.2-fkz.13` uses `179412` and the release
uses `179413`. F-Droid can offer the optimized release as an update once
it is published and your repository index refreshes.

Install the preview manually over the previous release. Android accepts an
[equal version code](https://developer.android.com/google/play/app-updates#how-android-handles-app-updates).
If you already installed the corresponding release, wait for the next preview.
**Do not uninstall Bird.** The preview uses your existing app data and can
change your database. Installing the final release does not undo those changes.

```bash
adb install -r Signal-Teilen-Preview-arm64.apk
```

For local previews, run `scripts/incremental.sh --preview` in a fresh
worktree. Nix prepares the patched source and pinned tools. Gradle then runs
offline outside the Nix sandbox. Edit the sources in `work/` and repeat the
command to reuse local outputs. The unsigned APK is in `out/unsigned.apk`.
Save your edits as patches before moving `work/` aside if the inputs change.
CI restores Gradle task outputs across runs. It caches transformed dependencies
and compiled build scripts separately for each upstream commit and Nix toolchain.
A cold build or changes to the
large app module can still take several minutes. The release workflow
continues to use the isolated Nix build without the preview cache.

## Build locally with an existing Android SDK

On Linux, install Bash, Git, JDK 21, Android SDK Platform 37.0, Build Tools 36.0.0 and NDK 28.0.13004108. Set `ANDROID_HOME` to the SDK directory. Allow several gigabytes of RAM and free disk space.

```bash
scripts/prepare.sh
scripts/build.sh
```

The first script creates a separate Signal checkout in `work/`. Move it aside before running the script again. The second uses Signal's Gradle wrapper to build `githubProdRelease` and writes the unsigned APK and verification reports to `out/`. Adjust the heap with `BUILD_HEAP_MB=6100 scripts/build.sh` if needed. This build includes local patches, so its APK will differ from Signal's official APK.

## Set up signing

### Create a key once

**Reuse your existing key for updates.** For a new installation, run the following locally with JDK 21. On NixOS, `nix-shell -p jdk21 gh` provides the tools. Set `KS` to a secure location outside the repository. The command prompts for a password.

```bash
umask 077
read -r -p 'Absolute path for the new PKCS12 keystore: ' KS
keytool -genkeypair -storetype PKCS12 -keystore "$KS" -alias fkz \
  -keyalg RSA -keysize 4096 -validity 12000 -dname 'CN=FKZ Android'
keytool -list -v -keystore "$KS" -alias fkz
```

The key alias is `fkz`. Use the same password for the key and the keystore. Keep an encrypted backup in a second location and save the password in a password manager. Keep the keystore, its Base64 encoding and the password out of Git, chats, issues and build logs. GitHub Secrets cannot replace a backup.

### Option A — Sign locally

To keep the key off GitHub, extract the unsigned artifact and run the following with JDK 21 and Android Build Tools 36.0.0 under `ANDROID_HOME`. Set `KS` to your keystore path.

```bash
scripts/sign-local.sh /path/to/unsigned.apk "$KS"
```

Compare the printed SHA-256 certificate fingerprint with your own. Move the previous `Signal-Teilen-arm64.apk` aside before signing another build.

### Option B — Sign with GitHub Actions

The separate signing job keeps secrets away from Gradle. Anyone who can modify the workflow could still try to extract secrets or sign a different APK. Restrict write access, review workflow changes and remove unnecessary integrations. Configure the `signing` environment to require a trusted reviewer and allow only `main`. Choose local signing if you need stronger isolation.

Sign in with `gh auth login`. In the same Bash session, confirm that `KS` points to your keystore and check the repository owner before uploading anything. Change `REPO` if you maintain your own fork.

```bash
REPO=fkz/Signal
gh repo view "$REPO" --json nameWithOwner,visibility
```

```bash
set -o pipefail
CERT=$(keytool -exportcert -alias fkz -keystore "$KS" | sha256sum | cut -d' ' -f1) &&
  gh variable set FKZ_CERT_SHA256 --repo "$REPO" --body "$CERT"
base64 -w0 "$KS" | gh secret set FKZ_KEYSTORE_B64 --env signing --repo "$REPO"
gh secret set FKZ_STORE_PASSWORD --env signing --repo "$REPO"
```

The last command prompts for the keystore password without displaying it. The public Actions variable `FKZ_CERT_SHA256` contains 64 lowercase hexadecimal characters. The two environment secrets are available to the signing step. Base64 provides no encryption.

## Publish to GitHub Pages

Use GitHub Actions as the Pages source. Keep a separate RSA keystore with alias `repo` and matching key and store passwords. Back it up offline. Store the Base64 keystore as `FDROID_KEYSTORE_B64` and its password as `FDROID_PASSWORD` in the protected `signing` environment. The public certificate digest must match [fdroid/fingerprint](fdroid/fingerprint).

Approving a signed build also authorizes public distribution. To publish an existing signed artifact, run **Publish existing signed APK** on main with the original build run ID. A disposable key tests index generation before approval. The workflow verifies the APK certificate and package, refuses downgrades and publishes only static files. Keep the signing environment restricted to main.

## Update Signal Android

The [Codex update skill](.agents/skills/signal-update/SKILL.md) checks stable releases and tests each update on a separate branch before advancing `main`. Scheduling runs separately from the skill. To check for updates without changing the repository, use the following command.

```bash
python3 .agents/skills/signal-update/scripts/check.py upstream.lock
```

[upstream.lock](upstream.lock) records the release tag, full upstream commit ID, fork revision (1–99), Nix source hash (including the original commit object, excluding Git packfiles) and recursive Maven repository hash (both SHA-256 in SRI format), one per line. The first build used [v8.39.2](https://github.com/signalapp/Signal-Android/releases/tag/v8.39.2) at [a012ce59](https://github.com/signalapp/Signal-Android/commit/a012ce59ad3838d4fa90c0e899cf4c59774abb6f). Resolve annotated tags in the upstream checkout with `git rev-parse 'v8.39.2^{commit}'`.

1. After either successful Pages deployment, the workflow advances the revision on main by one if the published APK version still matches upstream.lock. The GitHub Actions token needs Contents write access to main. Its push does not trigger a new build. At revision 99 the check fails and requires a newer upstream base. For unpublished builds, increment manually if needed. Reset it to 1 on a new base only if the Android version code increases. The formula is `canonicalVersionCode × 100 + revision`.
2. Run `scripts/prepare.sh` to apply patches in filename order. A moved tag, version mismatch or patch conflict stops the build. Refresh patches in a clean checkout. If Gradle changes, update the checksum patch using the official SHA-256 digest for that distribution.
3. Commit only the updated patches and lock file for a version bump. Check the artifact and version code before signing with the existing key.

## License

Signal Android is licensed under the [AGPL-3.0](https://github.com/signalapp/Signal-Android/blob/v8.39.2/LICENSE). The patches are licensed under AGPL-3.0-only. When distributing builds, include the applicable license and make the complete corresponding source available.
