#!/usr/bin/env python3
"""Local-only OVERMIND terminal worker.

This first-stage worker deliberately binds to loopback. A remote relay is not
implemented until the OVERMIND coordinator endpoint and authentication protocol
are defined.
"""
from __future__ import annotations

import argparse
import json
import os
import secrets
import subprocess
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

MAX_BODY = 16 * 1024
MAX_OUTPUT = 48 * 1024
MAX_TIMEOUT = 45
ALLOWED_COMMANDS = {
    "python", "python3", "git", "cmake", "ninja", "make",
    "gradle", "java", "node", "npm", "pytest"
}
DENIED_GIT_ARGS = {"push", "remote", "credential", "config"}
SENSITIVE_ENV_PREFIXES = ("GITHUB_", "GH_", "AWS_", "AZURE_", "GOOGLE_", "HF_")

def is_within(path: Path, root: Path) -> bool:
    try:
        path.resolve().relative_to(root.resolve())
        return True
    except ValueError:
        return False

def load_or_create_token(state_dir: Path) -> str:
    state_dir.mkdir(parents=True, exist_ok=True)
    try:
        os.chmod(state_dir, 0o700)
    except OSError:
        pass
    token_path = state_dir / "worker.token"
    if token_path.exists():
        token = token_path.read_text(encoding="utf-8").strip()
        if len(token) >= 40:
            return token
    token = secrets.token_urlsafe(36)
    token_path.write_text(token + "\n", encoding="utf-8")
    try:
        os.chmod(token_path, 0o600)
    except OSError:
        pass
    return token

def safe_environment() -> dict[str, str]:
    env = {}
    for key, value in os.environ.items():
        if key.upper().startswith(SENSITIVE_ENV_PREFIXES):
            continue
        if key in {"PATH", "HOME", "LANG", "LC_ALL", "TERM", "TMPDIR"}:
            env[key] = value
    env["PYTHONUNBUFFERED"] = "1"
    return env

def validate_command(command: Any) -> list[str]:
    if not isinstance(command, list) or not command or len(command) > 32:
        raise ValueError("command must be a non-empty argv array")
    if not all(isinstance(x, str) and x and len(x) <= 2048 for x in command):
        raise ValueError("invalid command argument")
    executable = Path(command[0]).name
    if executable not in ALLOWED_COMMANDS:
        raise ValueError("executable is not allowlisted")
    if executable == "git" and any(x.lower() in DENIED_GIT_ARGS for x in command[1:]):
        raise ValueError("git subcommand/argument is not allowed by this worker")
    if any("\x00" in x for x in command):
        raise ValueError("NUL byte is not allowed")
    return command

class Worker:
    def __init__(self, root: Path, token: str):
        self.root = root.resolve()
        self.token = token
        self.started = time.time()

    def execute(self, payload: dict[str, Any]) -> dict[str, Any]:
        argv = validate_command(payload.get("command"))
        requested_cwd = payload.get("cwd", ".")
        if not isinstance(requested_cwd, str) or len(requested_cwd) > 2048:
            raise ValueError("invalid cwd")
        cwd = (self.root / requested_cwd).resolve()
        if not is_within(cwd, self.root) or not cwd.is_dir():
            raise ValueError("cwd must be an existing directory inside the workspace")
        timeout = payload.get("timeout", 20)
        if not isinstance(timeout, (int, float)):
            raise ValueError("timeout must be numeric")
        timeout = max(1, min(int(timeout), MAX_TIMEOUT))
        started = time.monotonic()
        try:
            proc = subprocess.run(
                argv, cwd=str(cwd), env=safe_environment(),
                stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT, text=True, errors="replace",
                timeout=timeout, shell=False, check=False
            )
            output = proc.stdout or ""
            clipped = len(output) > MAX_OUTPUT
            return {
                "ok": proc.returncode == 0,
                "returncode": proc.returncode,
                "output": output[:MAX_OUTPUT],
                "output_truncated": clipped,
                "duration_ms": int((time.monotonic() - started) * 1000)
            }
        except subprocess.TimeoutExpired as exc:
            raw = exc.stdout or ""
            if isinstance(raw, bytes):
                raw = raw.decode("utf-8", "replace")
            return {
                "ok": False, "returncode": None,
                "output": str(raw)[:MAX_OUTPUT] + "\n[worker timeout]",
                "output_truncated": len(str(raw)) > MAX_OUTPUT,
                "duration_ms": int((time.monotonic() - started) * 1000)
            }

def make_handler(worker: Worker):
    class Handler(BaseHTTPRequestHandler):
        server_version = "OvermindWorker/0.1"
        def log_message(self, fmt: str, *args: Any) -> None:
            # Avoid logging authorization headers or request bodies.
            print("[worker]", fmt % args)

        def _send(self, status: int, data: dict[str, Any]) -> None:
            body = json.dumps(data).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def _authorized(self) -> bool:
            header = self.headers.get("Authorization", "")
            supplied = header[7:] if header.startswith("Bearer ") else ""
            return secrets.compare_digest(supplied, worker.token)

        def do_GET(self) -> None:
            if urlparse(self.path).path != "/health":
                self._send(404, {"error": "not_found"})
                return
            if not self._authorized():
                self._send(401, {"error": "unauthorized"})
                return
            self._send(200, {
                "ok": True, "worker": "overmind-terminal-worker",
                "version": "0.1.0", "uptime_seconds": int(time.time() - worker.started),
                "workspace": str(worker.root), "remote_relay": "not_configured"
            })

        def do_POST(self) -> None:
            if urlparse(self.path).path != "/exec":
                self._send(404, {"error": "not_found"})
                return
            if not self._authorized():
                self._send(401, {"error": "unauthorized"})
                return
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if size <= 0 or size > MAX_BODY:
                    self._send(413, {"error": "invalid_body_size"})
                    return
                payload = json.loads(self.rfile.read(size))
                if not isinstance(payload, dict):
                    raise ValueError("JSON body must be an object")
                self._send(200, worker.execute(payload))
            except (ValueError, json.JSONDecodeError) as exc:
                self._send(400, {"error": str(exc)})
            except Exception:
                self._send(500, {"error": "worker_internal_error"})

    return Handler

def main() -> None:
    parser = argparse.ArgumentParser(description="OVERMIND local terminal worker")
    parser.add_argument("--workspace", default=".", help="workspace root")
    parser.add_argument("--state-dir", default=".overmind-worker")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    if args.host not in {"127.0.0.1", "::1", "localhost"}:
        parser.error("remote bind is disabled; use a reviewed authenticated relay")
    root = Path(args.workspace).expanduser().resolve()
    if not root.is_dir():
        parser.error("workspace directory does not exist")
    state_dir = Path(args.state_dir).expanduser().resolve()
    token = load_or_create_token(state_dir)
    print("OVERMIND Worker listening on loopback only.")
    print(f"Workspace: {root}")
    print(f"Port: {args.port}")
    print(f"Bearer token stored at: {state_dir / 'worker.token'}")
    print("Do not share the token. Remote relay: not configured.")
    server = ThreadingHTTPServer((args.host, args.port), make_handler(Worker(root, token)))
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nWorker stopped.")
    finally:
        server.server_close()

if __name__ == "__main__":
    main()
