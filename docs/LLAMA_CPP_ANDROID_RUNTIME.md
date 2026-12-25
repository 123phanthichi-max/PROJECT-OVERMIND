# In-app llama.cpp runtime

## Scope
OVERMIND builds upstream llama.cpp for Android arm64-v8a and loads verified GGUF files from the
app-private Model Library. The model remains on Android; InstaBox is not model storage or inference
host. The native dependency is pinned to upstream commit
5090ef2882aa8c665218b633b840ef48afd186c0 and fetched at CMake configure time, not vendored.
Preserve the upstream MIT license and notices in distributed binaries.

## Flow
1. Hugging Face metadata lists compatible GGUF files.
2. The resumable downloader stages the file and verifies size + SHA-256.
3. ModelLibraryStore registers only completed verified files.
4. LlamaCppRuntime.load re-checks path containment, size and SHA-256 before JNI loads GGUF.
5. JNI calls llama.cpp model loading, creates a bounded context and generates tokens.
6. Download/native load alone do not certify a model. Run a prompt smoke test and a separate
   reasoning benchmark before selecting it for agent work.

## Current limits
- Android ABI is arm64-v8a; CPU inference only, GPU offload disabled.
- One model loaded at a time.
- Context capped at 4096 tokens; generation capped at 512 tokens; JNI prompt is capped at 2048 tokens.
- The RAM guard is conservative but cannot guarantee Android will not terminate the process.
- The local runtime is selectable as an Agent provider (`llama_cpp`). Agent routes must use the
  loaded model's Hugging Face repository ID. The adapter combines system instructions and recent
  messages into a bounded prompt; model-specific structured tool calling is not yet implemented.
- llama.cpp is an inference engine, not a reasoning-training method. Reasoning capability still
  depends on model training, template and configuration.
- Native compilation passes CI, but on-device inference and the full local-agent tool loop still need
  physical-device verification before production readiness is claimed. This change does not produce a distributable APK.
