# OVERMIND InstaBox integration notes

The Android app now uses the official InstaBox HTTPS API directly from `InstaBoxClient.kt`. The old loopback worker prototype was removed because it was not connected to the cloud API and its process allowlist was not a reliable security boundary.

## Android connector

- API base: `https://api.instabox.sh`
- Authentication: `X-API-Key`
- Machine status: `GET /v1/machines/{machine_id}`
- Command execution: `POST /v1/machines/{machine_id}/exec` with an argv array, working directory and timeout.
- Command execution is not retried automatically.
- App-side project root is restricted to `/data/home/project`.
- File list/read/write helpers run fixed Python snippets through argv execution. File reads return SHA-256; writes require `expected_sha256=NEW` or the SHA-256 from the previous read to prevent silent overwrites.
- The API key is encrypted with Android Keystore. It is not included in model prompts, command arguments or logs.
- Builder terminal and file tools default to disabled and must be individually enabled in Security Center.

## Optional AirLLM CPU benchmark

AirLLM remains an optional, separate experiment. It is not part of the InstaBox connector and is not installed or launched automatically.

The smoke test defaults to `Qwen/Qwen2.5-1.5B-Instruct`, CPU mode, a 256-token context ceiling and at most 48 generated tokens. Check available disk space before the first run because the model must be downloaded and sharded.

```bash
python3 -m venv .venv-airllm
source .venv-airllm/bin/activate
python -m pip install --upgrade pip
python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
python -m pip install airllm
python infra/instabox-worker/airllm_smoke.py
```

AirLLM may reduce peak model-weight memory by loading layers from disk, but it can be slow on CPU and still requires memory for activations, context, tokenizer and runtime. Measure actual RSS and latency on the target machine before deciding whether to keep it.
