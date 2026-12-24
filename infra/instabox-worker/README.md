# OVERMIND InstaBox Terminal Worker (prototype)

This is the first-stage, local-only terminal worker for an InstaBox Linux VM.

## What it does
- Exposes `GET /health` and `POST /exec` on loopback only.
- Requires a random bearer token stored in `.overmind-worker/worker.token`.
- Restricts working directories to the selected workspace.
- Uses argv execution (`shell=False`), an executable allowlist, a 45-second timeout ceiling and a bounded output size.
- Filters common cloud-provider credential environment variables from child processes.

## What it does NOT do yet
- It does not connect to the Android app or an OVERMIND cloud coordinator.
- It does not expose a public network port or create a reverse tunnel.
- It does not run AirLLM or download a model.
- It does not run as root or persist as a background service.

These are deliberate boundaries. The coordinator URL, pairing protocol and platform's background-process policy must be confirmed before enabling remote control.

## Run on the VM

Requires Python 3.10+.

```bash
python3 infra/instabox-worker/worker.py --workspace /data/home/project
```

The service listens at `127.0.0.1:8765`. Keep the token file private.

## Local smoke test

In another terminal, read the token locally and call health:

```bash
TOKEN="$(cat .overmind-worker/worker.token)"
curl -sS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8765/health
```

Execute a safe read-only command:

```bash
curl -sS -X POST http://127.0.0.1:8765/exec \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"command":["python3","--version"],"cwd":"."}'
```

The worker deliberately does not accept shell command strings such as `"ls && rm ..."`.
