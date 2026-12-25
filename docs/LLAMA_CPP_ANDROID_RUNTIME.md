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
- Context capped at 4096 tokens; generation capped at 512 tokens; first JNI prompt is capped at 512 tokens.
- The RAM guard is conservative but cannot guarantee Android will not terminate the process.
- JNI currently accepts a raw prompt. Model-specific chat templates and tool calling must be
  implemented before wiring this runtime into the full Agent Orchestrator.
- llama.cpp is an inference engine, not a reasoning-training method. Reasoning capability still
  depends on model training, template and configuration.
- Native compilation and on-device inference must pass CI/device verification before production
  readiness is claimed. This change does not produce a distributable APK.
