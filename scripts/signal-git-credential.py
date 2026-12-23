"""Git credential helper for fkz/Signal using short-lived tokens minted by signal-github-token."""

from datetime import datetime, timezone
import json
import os
from pathlib import Path
import sys

TOKEN_FILE = Path(os.environ.get("SIGNAL_GITHUB_TOKEN_FILE", "/run/signal-github-auth/token.json"))
ALLOWED_PATHS = {"fkz/Signal", "fkz/Signal.git"}
SCRIPT_NAME = "signal-github-token"
EXPIRY_SKEW_SECONDS = 30


def read_attrs(stream):
    attrs = {}
    for line in stream:
        line = line.rstrip("\r\n")
        if not line:
            break
        if "=" in line:
            key, val = line.split("=", 1)
            attrs[key] = val
    return attrs


def matches_signal_repo(attrs):
    if attrs.get("protocol") != "https":
        return False
    if attrs.get("host", "").lower() != "github.com":
        return False
    path = attrs.get("path", "").lstrip("/")
    return path in ALLOWED_PATHS


def parse_expires_at(value):
    if not isinstance(value, str) or not value:
        return None
    text = value[:-1] + "+00:00" if value.endswith("Z") else value
    dt = datetime.fromisoformat(text)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return dt.timestamp()


def fail_and_quit(message):
    print(message, file=sys.stderr)
    print("quit=true")
    return 0


def handle_get(token_file=TOKEN_FILE, now=None):
    if not token_file.is_file():
        return fail_and_quit(
            f'Kein GitHub-Token für fkz/Signal vorhanden. '
            f'Bitte zuerst das ai-controller-Skript "{SCRIPT_NAME}" (via MCP run_script) ausführen, '
            f'um ein kurzlebiges GitHub-App-Token anzufordern.'
        )

    try:
        data = json.loads(token_file.read_text("utf-8"))
        token = data.get("token", "")
        expires_at_str = data.get("expires_at", "")
        expires_ts = parse_expires_at(expires_at_str)
    except (OSError, ValueError):
        return fail_and_quit(
            f'Die GitHub-Token-Datei für fkz/Signal konnte nicht gelesen werden. '
            f'Bitte das ai-controller-Skript "{SCRIPT_NAME}" (via MCP run_script) erneut ausführen.'
        )

    if not isinstance(token, str) or not token or expires_ts is None:
        return fail_and_quit(
            f'Ungültiges GitHub-Token für fkz/Signal. '
            f'Bitte das ai-controller-Skript "{SCRIPT_NAME}" (via MCP run_script) erneut ausführen.'
        )

    current = datetime.now(timezone.utc).timestamp() if now is None else float(now)
    if current >= expires_ts - EXPIRY_SKEW_SECONDS:
        try:
            token_file.unlink(missing_ok=True)
        except OSError:
            pass
        return fail_and_quit(
            f'Das GitHub-Token für fkz/Signal ist abgelaufen (gültig bis {expires_at_str}). '
            f'Bitte das ai-controller-Skript "{SCRIPT_NAME}" (via MCP run_script) erneut ausführen, '
            f'um ein neues kurzlebiges Token anzufordern.'
        )

    print("username=x-access-token")
    print(f"password={token}")
    return 0


def handle_erase(token_file=TOKEN_FILE):
    try:
        token_file.unlink(missing_ok=True)
    except OSError:
        pass
    print(
        f'GitHub hat das Token für fkz/Signal abgelehnt (möglicherweise abgelaufen oder widerrufen). '
        f'Bitte das ai-controller-Skript "{SCRIPT_NAME}" (via MCP run_script) erneut ausführen.',
        file=sys.stderr,
    )
    return 0


def main(argv=None):
    args = sys.argv[1:] if argv is None else argv
    if not args:
        return 0
    action = args[0]
    attrs = read_attrs(sys.stdin)
    if not matches_signal_repo(attrs):
        return 0
    if action == "get":
        return handle_get()
    if action == "erase":
        return handle_erase()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
