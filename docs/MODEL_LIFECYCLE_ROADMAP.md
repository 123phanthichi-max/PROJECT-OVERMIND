# Model Lifecycle & Inference Roadmap

This document records the implementation boundary for the Model Hub expansion.

## Implemented in this slice
- Platform-independent model metadata for source-format and llama.cpp/GGUF artifacts.
- Explicit quantization choices: Q4_K_M, Q5_K_M, Q8_0, or no quantization.
- Lifecycle states and promotion gates requiring checksum verification and a smoke test.
- Safe deletion policy: a retired model is not eligible while pinned or used by agents; a replacement must be verified and active.
- Benchmark records and deterministic task-profile ranking based on measured quality, latency, throughput, and RAM. Popularity is not treated as reasoning quality.
- Resumable app-local Hugging Face downloads scheduled through WorkManager.

## Not implemented yet
- Hugging Face repository write authorization and publication of staged model bytes. The current OAuth flow remains read-only; do not silently broaden scopes.
- GGUF conversion. Selecting llama.cpp means selecting a compatible GGUF artifact; conversion must run only on a suitable machine and only where the model licence permits it.
- Android/remote llama.cpp runtime, model serving, and OpenAI-compatible endpoint registration.
- Full model lifecycle controls and quality-scored benchmark suites.

## Safety invariants
1. Never delete a source model before the replacement is downloaded, checksum-verified, smoke-tested, and marked active.
2. Never delete a pinned model or one with active agent references.
3. Never delete remote Hugging Face files automatically until the app can verify ownership, repository identity, revision, and actual storage reclamation behavior.
4. Treat model cards, metadata, tokenizer files, templates, and licences as part of the artifact review. A GGUF weight file alone may not be a runnable model.
5. Do not equate parameter count, downloads, or likes with reasoning ability.
6. Keep transfer chunks idempotent and resume from the first unacknowledged chunk.

## Intended architecture
OVERMIND Model Hub -> Model Lifecycle Manager -> InstaBox transfer worker -> Hugging Face model repository.
Inference is separate: OVERMIND -> Inference Router -> llama.cpp server or another compatible backend.
Hugging Face is storage/discovery, not an inference runtime.


## Added in this branch: install profile and runtime readiness gates

- Model Hub persists the requested engine format: llama.cpp GGUF or original source format.
- llama.cpp mode filters Hugging Face search results to GGUF and exposes Q4_K_M, Q5_K_M, and Q8_0 as requested quantization profiles.
- Original-source mode removes the GGUF-only filter and explicitly warns that source-format artifacts are not currently runnable in the app.
- Changing quantization is only a selection preference. It does not convert an artifact or claim that a matching file exists.
- Runtime activation policy requires a verified artifact, a measured benchmark, and a RAM safety margin. It refuses activation when benchmark data is missing or memory headroom is insufficient.
- These gates are pure policy code and UI preferences. Downloading is handled by the Model Download Core below; conversion and llama.cpp launch remain separate, unimplemented runtime steps.


## Added: Model File Manager Core

- Reads repository siblings from the Hugging Face model metadata endpoint with bounded response size and entry count.
- Displays actual repository filenames and available size metadata.
- llama.cpp mode only presents GGUF files whose filename matches the requested quantization.
- Source-format mode only presents recognized weight-file extensions, not README/tokenizer/config metadata.
- Persists the chosen repository file and any SHA-256 digest exposed by LFS metadata.
- This is discovery and selection only. A listed LFS digest is metadata, not proof that a downloaded file has been verified. No download or runtime activation is implied.


## Added: Resumable Model Download Core

- Downloads a selected Hugging Face file directly to app-private staging storage; InstaBox is not used as permanent model storage.
- Resumes from an existing partial file only when the server confirms HTTP 206 and the returned Content-Range starts at the exact local offset. If the server returns HTTP 200, the partial is restarted instead of appended.
- Follows a bounded number of HTTPS redirects and only permits Hugging Face/CDN hostnames. The Hugging Face bearer token is sent only to huggingface.co, never forwarded to the CDN.
- Requires a valid SHA-256 from repository LFS metadata before download. Checks the expected size when supplied, hashes the completed file, and only then moves it from staging to the completed directory.
- Interrupted or failed downloads remain in staging. No partial file is marked installed, activated, or eligible for deletion.
- The core is connected to Model Hub download/resume and pause controls. It is not a background WorkManager job and is not connected to InstaBox upload. End-to-end network download has not yet been exercised by CI.


## Added: Model Hub Download Controls

- The selected repository file carries its metadata (size and SHA-256) into the download action and persists that selection across app restarts.
- The Model Hub exposes a download/resume action with byte progress and an explicit pause action.
- Pause cancels the coroutine cooperatively; the verified downloader leaves the partial file in app-private staging so a later start can request the remaining byte range.
- Switching to a different repository clears the old file selection and checksum metadata to prevent downloading a stale path from the previous repository.
- Download is blocked when the selected file has no valid SHA-256. The completed state is shown only after checksum verification and file promotion.
- The transfer remains app-local. It does not upload to InstaBox, activate a model, or delete old model files.
- Network behavior and Compose interaction still require CI/device testing. This is not yet a background WorkManager task, so leaving the screen or process may interrupt the active transfer.


## Added: Local Model Library Registry

- A model is registered only after the downloader has moved a fully size-checked and SHA-256-verified file into app-private completed storage.
- Each completed artifact receives an atomic sidecar manifest containing repository, revision, relative file path, byte size, SHA-256, install format, quantization, verification time, and pin state.
- The library ignores missing files, malformed manifests, unsafe paths, invalid repository IDs, invalid checksums, and size mismatches. File presence alone is never treated as proof of verification.
- The Model Hub displays registered models, their size and quantization, and supports pin/unpin. Pinning is metadata-only protection; it does not activate a model.
- No automatic deletion, cleanup, activation, or runtime claim is implemented. There is intentionally no delete button in this slice.
- The library list can be refreshed manually after a download. UI and device behavior still require CI/device verification.


## Added: Inference Router and live endpoint benchmark

- Adds a connection probe for OpenAI-compatible `/models` endpoints and a short non-streaming `/chat/completions` smoke benchmark.
- Endpoint policy accepts HTTPS; plain HTTP is limited to loopback hosts. URLs with embedded credentials or query strings are rejected.
- Stores endpoint and model selection locally, records response latency, estimated output tokens/second, available device RAM, and timestamp.
- Activating a route requires both a successful probe and a successful inference smoke test. It also sets the app's global Custom endpoint so existing agent calls can use the route when they do not have a role-specific override.
- The Custom endpoint can now run without a provider API key, which supports a self-hosted llama.cpp server. If a Custom key is configured, the existing encrypted API-key vault can still supply it.
- The benchmark is a connectivity/performance smoke test only. It does not score reasoning quality, start a server, load a local GGUF file, or guarantee that the selected model is resident in memory.
- Remote endpoint availability, authentication behavior, and device performance require testing against a real server. Role-specific agent routes remain unchanged and can override the global Custom route.


## Added: Agent chat route integration and conversion safety gate

- The Inference Router now saves its selected endpoint as the app's global Custom provider. Existing agent calls can use it without a provider key when no role-specific route overrides the global route.
- Existing role-specific routes and failover preferences are preserved. The global route does not silently overwrite them.
- Optional Custom endpoint credentials continue to use the encrypted Android API-key vault and are attached to probe/benchmark/chat requests only when configured.
- Custom endpoints permit HTTPS or loopback HTTP only; public cleartext HTTP remains blocked.
- A conversion policy now refuses conversion unless source integrity, format support, converter availability, licence permission, estimated RAM, and output disk headroom are all confirmed.
- This is a guard only. No GGUF conversion binary or remote conversion execution is included. The current InstaBox free machine profile is not assumed capable of converting large models.

## Delivery status after Inference Router integration

| Area | Status | Boundary |
|---|---|---|
| Hugging Face discovery and app-local download | Implemented in code | Requires device/network validation |
| Verified local Model Library and pinning | Implemented in code | No delete or activation of a file on-device |
| Inference endpoint probe and smoke benchmark | Implemented in code | OpenAI-compatible API; performance only, no quality score |
| Global Custom route for agents | Implemented in code | Existing role-specific routes remain overrides |
| Runtime process / llama.cpp server launch | Not implemented | Requires a compatible Android/native or remote runtime package and device testing |
| GGUF conversion | Safety gate only | No converter shipped; large conversion is not assumed safe on the current InstaBox VM |
| Verified InstaBox staging | Implemented in code | Binary chunks are acknowledged and re-hashed remotely; no Hugging Face publication yet |
| Remote staging integrity verification | Implemented in code | Recomputes per-chunk and whole-file SHA-256 without reassembly |
| Hugging Face repository upload | Not implemented | Existing OAuth is read-only; do not silently expand to repository write permission |
| Background model download worker | Implemented in code | WorkManager can resume downloads; Android scheduling and device behavior still need testing |
| Background InstaBox transfer worker | Not implemented | Chunk transfer currently runs from the Model Hub screen and may stop if the screen/process is removed |
| Automated runtime benchmark suite / quality scoring | Not implemented | Current benchmark is a single smoke request and does not score reasoning quality |

## External integration blockers

- The app cannot truthfully claim a model is running merely because a repository file exists. A runtime must load the exact artifact and pass a smoke request first.
- The current branch stages model chunks through InstaBox's official binary file endpoint and verifies the returned size and SHA-256. It can also re-read every staged chunk on the VM and recompute the whole-file digest without assembling a second full-size copy. This is a verified staging layer only: the branch does not yet publish those bytes to a Hugging Face repository.
- Hugging Face OAuth currently requests read-only repository scopes. Uploading or creating repositories requires a separately reviewed write-permission flow and explicit account authorization. No broader scope is requested in this change.
- The model conversion policy is deliberately fail-closed: source verification, format support, a real converter, licence permission, measured peak RAM and output disk headroom must all be supplied before a conversion adapter may run.


## Added: WorkManager-backed model downloads

- Model Hub enqueues downloads as unique WorkManager jobs with a connected-network constraint and exponential retry for I/O failures.
- The worker reuses the existing resumable downloader, so interrupted partial files remain staged and are appended only after a valid HTTP 206 range response.
- Download progress is published in bounded updates (at most roughly every 2 MiB or one second) and observed from WorkManager, so leaving Model Hub does not cancel the download.
- The user can cancel the unique work; a later enqueue for the same repository/file resumes from the verified partial offset.
- Work input contains repository/file metadata and the expected checksum, never the Hugging Face bearer token. The worker reads the token from the existing encrypted on-device auth store.
- This adds background scheduling, not guaranteed uninterrupted execution: Android battery policy, storage pressure, connectivity, and OS scheduling still apply. Large downloads require device testing.


## Added: Chunked InstaBox staging transfer engine

- Stores a persistent transfer manifest with source size, whole-file SHA-256, chunk size, per-chunk SHA-256, remote path and acknowledgement state.
- Splits a source file into logical ranges (default 256 MiB; configurable up to 1 GiB) without making a second full-size copy on the phone.
- Uses the official InstaBox binary file API, PUT /v1/machines/{id}/files, instead of the text-file helper or terminal Base64 path. Each chunk streams from the source with bounded memory.
- A chunk is checkpointed only after InstaBox returns the exact byte count and SHA-256 expected by the manifest. Failed or interrupted chunks remain pending and can be retried at the same remote path.
- On resume, acknowledged chunks are skipped; the source file whole SHA-256 is rechecked before any new chunk is sent.
- The source model is never deleted automatically. The remote staging copy is not yet uploaded to Hugging Face, and no chunk is deleted from InstaBox.
- Hugging Face write authorization remains a separate explicit integration. Existing OAuth is read-only; it is not reused for repository writes or silently broadened.
- Model Hub now lists verified local Model Library artifacts, creates or resumes a per-file transfer manifest, and exposes pause/resume through the Transfer Engine panel.
- Requires device/real-machine testing for response compatibility and large-file throughput. End-to-end Hugging Face sync is not claimed yet.

## Added: Remote staging integrity verification

- After all chunks are acknowledged by the InstaBox file API, OVERMIND can ask the VM to verify every staged chunk again.
- The VM checks each expected path, file type, byte length and per-chunk SHA-256, then streams the bytes in order into a whole-file SHA-256 digest.
- Verification uses bounded 1 MiB read buffers and does not assemble a second full-size model file, avoiding a second copy of a multi-gigabyte artifact on the small VM disk.
- The manifest is passed through bounded stdin, not shell interpolation or command arguments. The VM command remains python3 -c under the existing executable allowlist and workspace boundary.
- The user can re-run remote verification for an already staged transfer. A failed check is reported and never treated as a successful publication.
- This does not upload to Hugging Face, create or modify a repository, or delete local/remote chunks. HF write authorization and a storage-safe publication path remain separate work.

## Added: Model Intelligence Analyzer (metadata-only first pass)

- Adds a read-only Hugging Face inspection panel. It fetches repository metadata, README/model-card text, config.json and tokenizer_config.json with strict response-size limits; it never downloads model weight files.
- Classifies only as a reasoning candidate, template-only thinking support, general-chat unverified, or unknown. It records evidence such as reasoning tags/card language, chat-template markers, architecture and GGUF presence.
- Explicitly warns that metadata and template markers do not prove trained reasoning ability. The Model Hub now includes a four-question runtime smoke benchmark against a configured inference endpoint; its score is evidence only for those tasks, not a general reasoning certification.
- Does not convert, quantize, upload, or alter model weights. Those operations remain gated on converter support, license review, and available RAM/disk.


## Added: Runtime reasoning smoke benchmark

- Adds four deterministic short tasks (multi-step arithmetic, logical entailment, number sequence and time arithmetic) against the configured OpenAI-compatible Inference Router endpoint.
- Requests a strict `ANSWER:` line and scores exact normalized answers; missing answer markers are counted incorrect rather than guessed.
- Shows per-task result, model ID and overall score in Model Hub. This is a small smoke benchmark, not a general intelligence rating or proof of chain-of-thought quality.
- Does not expose or request private chain-of-thought. It evaluates final answers only.
- Requires the user to configure and probe an inference endpoint first. It sends four short requests sequentially with bounded response sizes and timeouts.


## API-first decision (2026-12-25)

Local model execution is paused. Android llama.cpp/JNI runtime and local agent-provider routing are removed from the active app. Hugging Face remains the model discovery/registry source; inference must use a configured remote OpenAI-compatible API provider. Model downloads, if retained for staging experiments, are not used for on-device inference. Revisit local inference only after a separately validated memory/compute architecture exists.
