---
name: signal-update
description: Check fkz/Signal (Bird for Android) for stable Signal Android releases, port its patches, and diagnose or resume update builds. Use for both scheduled checks and manual updates.
---

# Update Bird

Use a fresh clone of https://github.com/fkz/Signal.git at `origin/main` with SHA-256 support. Read the README and inspect the current build workflow. Use public endpoints for reads. For status requests, report findings without changing anything.

## Check for a release

From the repository root, run the bundled [release checker](scripts/check.py).

```bash
python3 .agents/skills/signal-update/scripts/check.py upstream.lock
```

The checker compares the pinned version with the latest published stable GitHub release of `signalapp/Signal-Android`. Report lookup failures explicitly. Never downgrade or push when there is no newer stable release. Check for an existing candidate and workflow run before starting more work.

## Prepare the patch set

1. Verify the release tag, its resolved commit and the version name. Compare `canonicalVersionCode` in `app/build.gradle.kts` at the old and new upstream commits. Write the new tag, full commit ID, revision `1`, the Nix fetchgit SHA-256 (including the original commit object, excluding Git packfiles) and the recursive Maven repository SHA-256 (both hashes in SRI format) to `upstream.lock`, one per line. Confirm that the resulting Android version code increases ((upstream code × 100 + revision) × 2 for ARM64, plus 1 for x86_64).
2. Run `scripts/prepare.sh` in a clean checkout. Resolve mechanical patch conflicts and repeat the check from a clean tree. Preserve `io.github.fkz.signal`, ARM64 and x86_64 support and sharing for individual attachments. Keep view-once media and albums excluded. Verify the official SHA-256 checksum for the exact Gradle distribution.
3. To recalculate a hash, temporarily set only its line to `sha256-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=`. Use `scripts/nix-build.sh --source --no-link -L` for line 4, then `scripts/nix-build.sh --deps --no-link -L` for line 5. Verify the source commit before recording its hash. Never commit placeholder hashes. Check upstream dependency changes before accepting a new Maven hash. For a confirmed hash mismatch in the matching signal-maven derivation, update line 5 of `upstream.lock` and retest the new commit. Stop if the difference is unexplained or the result changes again with identical inputs.
4. Keep all safety checks in place. Stop and report any moved tag, ambiguous behavior change or required workflow change. Review the diff and commit only `upstream.lock` and necessary files under `patches/*.patch`.

## Test and promote

Use the [GitHub App helper](scripts/github_app.py) from the root of the candidate checkout. It needs Python 3, Git, OpenSSL and the `fkz-signal-patches` installation. Set `SIGNAL_APP_ID` and `SIGNAL_APP_KEY` (path to the App PEM) in the environment. Optionally set `OPENSSL` to the executable path. Load these settings only from a trusted local configuration, such as the maintainer's ignored `.local/app.env`. Keep the key outside the checkout.

The helper requests a short-lived installation token scoped to Signal with Contents write for pushes or Actions write for dispatches. Never fall back to personal credentials, expose tokens in URLs, logs or Git, or read Android signing keys.

Run the following commands after reviewing the candidate. Replace the example branch with the actual release branch.

```bash
helper=.agents/skills/signal-update/scripts/github_app.py
branch=update/signal-vX.Y.Z
python3 "$helper" push "$branch"
python3 "$helper" dispatch "$branch"
```

1. Push the candidate to `update/signal-vX.Y.Z`. Dispatch `build.yml` on that branch with `sign=false`. Reuse an identical candidate and its run when available.
2. Require successful ARM64 and x86_64 builds for the exact candidate commit. Leave `main` unchanged on failure. Avoid retrying unchanged failures. Wait up to 120 minutes, then resume the check on the next run.
3. Confirm that `main` has not moved and the release is still current. With HEAD at the tested commit, run `python3 "$helper" push main` to fast-forward `main`. Never force-push. Verify the remote commit and report the version, commit and build link.

Leave signing and publication to the maintainer. Never approve deployments or change secrets.
