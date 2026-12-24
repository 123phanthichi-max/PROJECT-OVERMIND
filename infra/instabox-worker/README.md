# OVERMIND InstaBox Terminal Worker (prototype)

This is the first-stage worker prototype for an InstaBox Linux VM.

## Terminal worker

Requires Python 3.10+.

```bash
python3 infra/instabox-worker/worker.py --workspace /data/home/project
```

It listens on `127.0.0.1:8765` only. It exposes authenticated `GET /health` and `POST /exec` endpoints, uses an argv array rather than a shell string, applies an executable allowlist, caps execution time/output, and confines the requested working directory to the selected workspace.

The worker is **local-only** at this stage. It has no OVERMIND coordinator connection, reverse tunnel, public listener, or background-service installer. A future remote bridge needs a defined coordinator endpoint, one-time pairing, revocable credentials, and a stronger execution sandbox. The current workspace check is not an OS security sandbox: do not point it at untrusted code or expose it to a network.

## Optional AirLLM CPU smoke test

AirLLM is separate from the terminal worker and is not required to start it. The smoke test defaults to `Qwen/Qwen2.5-1.5B-Instruct`, CPU mode, a 256-token context ceiling and at most 48 generated tokens. The first run downloads and shards model weights, so check free disk space first.

Create an isolated Python environment and install CPU PyTorch before AirLLM:

```bash
python3 -m venv .venv-airllm
source .venv-airllm/bin/activate
python -m pip install --upgrade pip
python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
python -m pip install airllm
python infra/instabox-worker/airllm_smoke.py
```

To choose another compatible model:

```bash
python infra/instabox-worker/airllm_smoke.py --model Qwen/Qwen2.5-1.5B-Instruct --max-seq-len 256 --max-new-tokens 32
```

On CPU, omit AirLLM's bitsandbytes 4-bit/8-bit compression option; it is not the CPU memory solution. AirLLM streams model layers from disk, but CPU inference can be slow and still needs memory for activations, tokenizer, runtime and context. This script measures peak process RSS on the actual machine rather than promising a fixed RAM saving.

## Local worker smoke test

The worker creates a random token in `.overmind-worker/worker.token`. Keep it private.

```bash
TOKEN="$(cat .overmind-worker/worker.token)"
curl -sS -H "Authorization: Bearer $TOKEN" http://127.0.0.1:8765/health
```

```bash
curl -sS -X POST http://127.0.0.1:8765/exec \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"command":["python3","--version"],"cwd":"."}'
```

The API rejects shell command strings such as `"ls && ..."`. It is a prototype, not yet the remote AI terminal connection.
