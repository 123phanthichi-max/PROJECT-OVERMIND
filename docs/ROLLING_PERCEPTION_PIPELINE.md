# Rolling Perception Pipeline

The rolling vision path is latest-wins rather than FIFO.

## Runtime flow

- `VisionFrameSource` is the platform capture adapter. It returns an already encoded image; adapters should resize/encode before returning.
- `RollingPerceptionWorker` runs capture and model consumption in independent coroutines.
- Capture cadence defaults to 1,000 ms (1 FPS) and cannot be configured faster than 1 FPS through this worker.
- Every publish replaces the one-slot `RollingPerceptionBuffer`.
- A conflated wakeup channel prevents a backlog of inference requests. If inference is slower than capture, the consumer receives the newest frame after it finishes, not every intermediate frame.
- Sequence numbers expose skipped frames. A failed frame is marked consumed so the same broken frame is not retried forever.
- `PerceptionState` stores compact semantic continuity separately from image bytes.

## Model adapter

`OpenAiCompatibleVisionConsumer` sends a multimodal `chat/completions` request containing a base64 data URL and compact prior state. The selected endpoint/model must support image input. Text-only endpoints will fail with their HTTP/API error; the adapter does not claim that a text model can see images.

## Important platform boundary

This commit supplies the capture interface and end-to-end scheduling/model adapter, but it does not start Android screen capture by itself. A real Android `MediaProjection` source requires the user-facing screen-capture consent flow and a foreground service; it must be implemented and tested on-device before the app can observe other apps. No capture permission is requested silently. The pipeline can already be exercised by a test or future in-app camera/screen adapter.

The model endpoint must be configured by the user and support multimodal input. Vision calls use the existing custom provider credential if configured. Frames are held in memory only and are not written to disk by this pipeline.

## Performance and safety

- No unbounded frame queue.
- No disk round-trip for frame bytes in this pipeline.
- Capture and inference do not block each other.
- Response bodies are size-limited and HTTP redirects are disabled.
- The image buffer has a default 8 MiB frame limit.
- Only a short semantic observation is retained; historical image payloads are replaced.

## Android screen capture integration

The app now includes a user-facing Vision tab and `MediaProjectionVisionService`:
- The user explicitly taps Start and accepts Android's screen-sharing prompt for each session.
- A foreground service owns the projection, virtual display and ImageReader.
- It acquires the latest available image, crops row-stride padding, scales the longest edge to at most 1,280 px and encodes JPEG in memory.
- The worker samples at 1 FPS and sends the latest frame to the configured multimodal endpoint.
- Stop is available both in the app and in the foreground notification.
- The latest short observation and last error are stored in app preferences; raw frames are not persisted.

This requires Android 14+ media-projection foreground-service permission declarations. The endpoint/model must support multimodal image input. The existing text-only Qwen3-30B configuration is not automatically an image model; configure a vision-capable endpoint/model before starting capture. On-device testing is still required for device-specific display dimensions, permission lifecycle, image color/stride behavior and endpoint compatibility.


## Capture memory bound
The Android VirtualDisplay is created at a maximum 1280-pixel long edge before ImageReader allocates RGBA buffers. This reduces peak capture memory on phones; the JPEG encoder retains its own defensive resize limit. VisionCaptureSize has unit tests for portrait, landscape, small-display and invalid dimensions.
