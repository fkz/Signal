"""Push HEAD or request an unsigned test build using a GitHub App."""
import argparse
import base64
import json
import os
import re
import subprocess
import time
import urllib.request

REPO = "fkz/Signal"


def encode(value):
    return base64.urlsafe_b64encode(value).rstrip(b"=")


def jwt():
    now = int(time.time())
    claims = {"iat": now - 60, "exp": now + 480, "iss": os.environ["SIGNAL_APP_ID"]}
    data = encode(b'{"alg":"RS256","typ":"JWT"}') + b"." + encode(json.dumps(claims).encode())
    signature = subprocess.check_output(
        [os.getenv("OPENSSL", "openssl"), "dgst", "-sha256", "-sign",
         os.environ["SIGNAL_APP_KEY"]], input=data
    )
    return (data + b"." + encode(signature)).decode()


def api(path, token, body=None):
    request = urllib.request.Request(
        "https://api.github.com" + path,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.loads(response.read() or b"{}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["push", "dispatch"])
    parser.add_argument("branch", help="update/signal-vX.Y.Z or main (push only)")
    args = parser.parse_args()
    push = args.action == "push"
    if not (push and args.branch == "main") and not re.fullmatch(
        r"update/signal-v[0-9]+\.[0-9]+\.[0-9]+", args.branch
    ):
        parser.error("Unexpected target branch")
    auth = jwt()
    installation = api(f"/repos/{REPO}/installation", auth)
    if installation["app_slug"] != "fkz-signal-patches" or installation["repository_selection"] != "selected":
        raise SystemExit("Unexpected GitHub App installation")
    permission = "contents" if push else "actions"
    token = api(f"/app/installations/{installation['id']}/access_tokens", auth, {
        "repositories": ["Signal"], "permissions": {permission: "write"}
    })["token"]
    if push:
        basic = base64.b64encode(("x-access-token:" + token).encode()).decode()
        env = dict(PATH=os.environ["PATH"], HOME=os.environ["HOME"],
                   GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1",
                   GIT_TERMINAL_PROMPT="0", GIT_CONFIG_COUNT="1",
                   GIT_CONFIG_KEY_0="http.https://github.com/.extraheader",
                   GIT_CONFIG_VALUE_0="Authorization: Basic " + basic)
        subprocess.run(["git", "push", f"https://github.com/{REPO}.git",
                        f"HEAD:refs/heads/{args.branch}"], env=env, check=True)
    else:
        api(f"/repos/{REPO}/actions/workflows/build.yml/dispatches", token,
            {"ref": args.branch, "inputs": {"sign": False}})
        print("Requested unsigned build for", args.branch)


if __name__ == "__main__":
    main()
