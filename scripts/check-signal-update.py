"""Check for a newer stable Signal-Android release and trigger an ai-controller chat."""

import argparse
import json
import re
import subprocess
import sys
import urllib.parse
import urllib.request

FORK_REPO = "fkz/Signal"
FORK_BRANCH = "main"
UPSTREAM_REPO = "signalapp/Signal-Android"
HTTP_TIMEOUT = 25
USER_AGENT = "fkz-signal-update-check"


def parse_version(tag):
    if not isinstance(tag, str) or not re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", tag):
        raise ValueError(f"Invalid Signal version tag: {tag!r}")
    return tuple(map(int, tag[1:].split(".")))


def parse_lock(lock_text):
    lines = lock_text.splitlines()
    if len(lines) != 5:
        raise ValueError(f"Expected 5 lines in upstream.lock, got {len(lines)}")
    old_tag, commit, rev, source_hash, maven_hash = lines
    parse_version(old_tag)
    for name, digest in (("source", source_hash), ("Maven", maven_hash)):
        if not re.fullmatch(r"sha256-[A-Za-z0-9+/]{43}=", digest):
            raise ValueError(f"Invalid {name} hash in upstream.lock")
    if not re.fullmatch(r"[a-f0-9]{40}", commit):
        raise ValueError("Invalid commit SHA in upstream.lock")
    if not re.fullmatch(r"[0-9]+", rev) or not 1 <= int(rev) <= 99:
        raise ValueError("Invalid revision in upstream.lock")
    return old_tag, commit, int(rev)


def github_get(url, accept="application/vnd.github+json"):
    req = urllib.request.Request(
        url,
        headers={
            "Accept": accept,
            "User-Agent": USER_AGENT,
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT) as resp:
        return resp.read().decode("utf-8")


def fetch_lock(repo=FORK_REPO, branch=FORK_BRANCH):
    url = (
        f"https://api.github.com/repos/{repo}/contents/upstream.lock"
        f"?ref={urllib.parse.quote(branch, safe='')}"
    )
    return github_get(url, accept="application/vnd.github.raw+json")


def fetch_latest_release(repo=UPSTREAM_REPO):
    url = f"https://api.github.com/repos/{repo}/releases/latest"
    return json.loads(github_get(url))


def resolve_tag_commit(tag, repo=UPSTREAM_REPO):
    encoded_tag = urllib.parse.quote(tag, safe="")
    url = f"https://api.github.com/repos/{repo}/git/ref/tags/{encoded_tag}"
    obj = json.loads(github_get(url))["object"]
    for _ in range(5):
        obj_type = obj.get("type")
        if obj_type == "commit":
            sha = obj.get("sha", "")
            if not re.fullmatch(r"[a-f0-9]{40}", sha):
                raise ValueError(f"Unexpected commit SHA: {sha!r}")
            return sha
        if obj_type == "tag" and obj.get("url"):
            obj = json.loads(github_get(obj["url"]))["object"]
            continue
        break
    raise ValueError(f"Could not resolve commit SHA for tag {tag!r}")


def check_release(lock_text, release):
    old_tag, _, _ = parse_lock(lock_text)
    if release.get("draft") or release.get("prerelease") or not release.get("published_at"):
        raise ValueError("Latest GitHub release is not a published stable release")
    new_tag = release.get("tag_name")
    parse_version(new_tag)
    return old_tag, new_tag, parse_version(new_tag) > parse_version(old_tag)


def build_prompt(old_tag, new_tag, sha, release_url=""):
    lines = [
        f"Eine neue stabile Signal-Android-Version steht bereit: {old_tag} -> {new_tag} (Commit {sha}).",
    ]
    if release_url:
        lines.append(f"Release: {release_url}")
    lines.extend(
        [
            "",
            "Bitte führe das Update im Repository `signal` gemäß dem Skill `.agents/skills/signal-update/SKILL.md` durch:",
            "1. Prüfe den aktuellen Stand (`origin/main`, bestehende Update-Branches und Workflow-Läufe).",
            "2. Aktualisiere `upstream.lock`, portiere und prüfe die Patches sowie Tests und Nix-Hashes.",
            "3. Führe Test-Build und Promotion gemäß `SKILL.md` durch (oder stoppe und berichte klar, falls Konflikte, Sicherheitsprüfungen oder fehlende Freigaben einen Eingriff erfordern).",
        ]
    )
    return "\n".join(lines)


def trigger_update_chat(old_tag, new_tag, sha, release_url="", project=None, dry_run=False):
    title = f"Signal-Update {new_tag}"
    prompt = build_prompt(old_tag, new_tag, sha, release_url=release_url)
    cmd = ["ai-chat", "--new-chat", "--title", title, "--stdin"]
    if project:
        cmd[1:1] = ["--project", project]
    if dry_run:
        print("Dry-run, would invoke:", " ".join(cmd))
        print(prompt)
        return
    subprocess.run(cmd, input=prompt, text=True, check=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--project", default=None, help="Override ai-chat target project ID.")
    parser.add_argument("--dry-run", action="store_true", help="Check only; do not invoke ai-chat.")
    args = parser.parse_args(argv)

    lock_text = fetch_lock()
    release = fetch_latest_release()
    old_tag, new_tag, has_update = check_release(lock_text, release)
    print(f"{old_tag} -> {new_tag}")
    if not has_update:
        print("No newer stable release available")
        return 0

    sha = resolve_tag_commit(new_tag)
    print(f"Update {new_tag} {sha}")
    trigger_update_chat(
        old_tag,
        new_tag,
        sha,
        release_url=release.get("html_url", ""),
        project=args.project,
        dry_run=args.dry_run,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
