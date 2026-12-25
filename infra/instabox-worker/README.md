# OVERMIND InstaBox integration

The Android app's terminal/file/resource tools use the one-time pairing bridge documented in [PAIRING.md](PAIRING.md). It is designed for InstaBox accounts that do not expose Machine ID or API key values.

## Terminal pairing
- Deploy the shared relay Worker from `infra/room-relay`.
- Android creates a 12-character one-time code, valid for five minutes.
- Run the generated command in the InstaBox Terminal. It downloads `bridge.py`, claims the code and polls for argv jobs over outbound HTTPS.
- The bridge token remains in process memory only. If the terminal process stops, create a new pairing code.
- Commands use argv, no shell, an executable allowlist, bounded output/timeouts, and a workspace root of `/data/home/project`.
- Android app token is encrypted with Android Keystore. Durable Object stores token hashes only.
- The bridge runs in the foreground. Keep the terminal tab open while tools are in use.

## What pairing supports
Terminal execution and the existing file/resource/project helpers implemented on top of argv execution. The Android UI does not request Machine ID or API key for this mode.

The separate InstaBox browser/computer-use API and desktop streaming endpoints are not part of this bridge. The Computer tab and browser tools still require that separate provider integration and must not be described as connected by terminal pairing alone.

## Optional AirLLM CPU benchmark
AirLLM remains a separate experiment and is not installed or launched automatically. The smoke test defaults to `Qwen/Qwen2.5-1.5B-Instruct`, CPU mode, a 256-token context ceiling and at most 48 generated tokens.

```bash
python3 -m venv .venv-airllm
source .venv-airllm/bin/activate
python -m pip install --upgrade pip
python -m pip install torch --index-url https://download.pytorch.org/whl/cpu
python -m pip install airllm
python infra/instabox-worker/airllm_smoke.py
```
