#!/usr/bin/env python3
"""Mint a short-lived GitHub App installation token for fkz/Signal and store it in RAM."""

import argparse
import base64
import json
import os
from pathlib import Path
import pwd
import subprocess
import tempfile
import time
import urllib.error
import urllib.request

REPO = "fkz/Signal"
REPO_NAME = "Signal"
DEFAULT_TOKEN_FILE = Path("/run/signal-github-auth/token.json")
USER_AGENT = "fkz-signal-github-token"


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b"=")


def create_jwt(app_id, key_path, openssl="openssl"):
    now = int(time.time())
    claims = {"iat": now - 60, "exp": now + 480, "iss": str(app_id)}
    header = b64url(b'{"alg":"RS256","typ":"JWT"}')
    payload = b64url(json.dumps(claims, separators=(",", ":")).encode("utf-8"))
    signing_input = header + b"." + payload
    signature = subprocess.check_output(
        [openssl, "dgst", "-sha256", "-sign", str(key_path)],
        input=signing_input,
    )
    return (signing_input + b"." + b64url(signature)).decode("ascii")


def github_api(path, bearer_token, body=None, api_base="https://api.github.com"):
    req = urllib.request.Request(
        api_base.rstrip("/") + path,
        data=json.dumps(body).encode("utf-8") if body is not None else None,
        headers={
            "Authorization": "Bearer " + bearer_token,
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
            "User-Agent": USER_AGENT,
            "X-GitHub-Api-Version": "2022-11-28",
        },
        method="POST" if body is not None else "GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read() or b"{}")
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"GitHub API {path} failed with HTTP {exc.code}: {detail}") from None


def write_token_atomic(token_file, data, owner="runner"):
    token_file = Path(token_file)
    parent = token_file.parent
    uid = gid = None
    if owner and os.geteuid() == 0:
        pw = pwd.getpwnam(owner)
        uid, gid = pw.pw_uid, pw.pw_gid

    parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(parent, 0o700)
    if uid is not None:
        os.chown(parent, uid, gid)

    fd, tmp_name = tempfile.mkstemp(prefix=".token-", dir=str(parent))
    tmp_path = Path(tmp_name)
    try:
        os.chmod(tmp_path, 0o600)
        if uid is not None:
            os.chown(tmp_path, uid, gid)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(data, handle)
            handle.write("\n")
        os.replace(tmp_path, token_file)
    except BaseException:
        tmp_path.unlink(missing_ok=True)
        raise


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--token-file", default=str(DEFAULT_TOKEN_FILE))
    parser.add_argument("--owner", default="runner")
    parser.add_argument("--api-base", default="https://api.github.com")
    args = parser.parse_args(argv)

    app_id = os.environ.get("AI_SECRET_SIGNAL_APP_ID", "").strip()
    secrets_dir = os.environ.get("AI_SECRETS_DIR", "").strip()
    key_path = Path(secrets_dir) / "signal-app-key" if secrets_dir else Path()

    if not app_id:
        raise SystemExit("Secret 'signal-app-id' fehlt (AI_SECRET_SIGNAL_APP_ID nicht gesetzt).")
    if not secrets_dir or not key_path.is_file():
        raise SystemExit("Secret 'signal-app-key' fehlt ($AI_SECRETS_DIR/signal-app-key nicht gefunden).")

    jwt_token = create_jwt(app_id, key_path, openssl=os.getenv("OPENSSL", "openssl"))
    installation = github_api(f"/repos/{REPO}/installation", jwt_token, api_base=args.api_base)
    installation_id = installation.get("id")
    if not installation_id:
        raise SystemExit(f"Keine GitHub-App-Installation für {REPO} gefunden.")

    resp = github_api(
        f"/app/installations/{installation_id}/access_tokens",
        jwt_token,
        body={"repositories": [REPO_NAME]},
        api_base=args.api_base,
    )
    token = resp.get("token", "")
    expires_at = resp.get("expires_at", "")
    permissions = resp.get("permissions") or {}
    if not token or not expires_at:
        raise SystemExit("GitHub lieferte kein gültiges Installation-Token zurück.")

    write_token_atomic(
        args.token_file,
        {"token": token, "expires_at": expires_at, "permissions": permissions},
        owner=args.owner,
    )
    perm_summary = ", ".join(f"{k}:{v}" for k, v in sorted(permissions.items())) or "keine"
    print(f"GitHub-Token für {REPO} aktualisiert (gültig bis {expires_at}, Berechtigungen: {perm_summary}).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
