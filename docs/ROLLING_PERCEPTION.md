# Rolling Perception Pipeline

OVERMIND's rolling perception path uses a **latest-frame slot**, not a FIFO image queue.

## Data flow

1. Capture produces a frame (target cadence: 1 FPS).
2. The capture/adapter stage decodes, resizes and normalizes outside the buffer lock.
3. `RollingPerceptionBuffer.publish` replaces the previous frame atomically.
4. The model adapter calls `latestAfter(lastProcessedSequence)` and receives only the newest unseen frame.
5. The adapter releases its copy after inference. A newer frame can replace the slot while inference is running.
6. `PerceptionState` stores compact semantic facts (for example current page, selected item, pending action) independently of image bytes.

## Backpressure policy

- No unbounded queue and no waiting for every frame.
- Latest frame wins. Intermediate frames are intentionally dropped when the consumer is slower than capture.
- Sequence numbers let consumers detect skipped frames.
- Frame size and MIME type are validated. The default per-frame limit is 8 MiB.
- The buffer copies bytes at publish/read boundaries to prevent mutation races. A future optimized native/bitmap adapter may use pooled buffers with explicit ownership, but must preserve the same single-slot semantics.

## Important implementation boundary

This commit provides the thread-safe buffer and semantic-state primitive. It does **not** yet connect Android screen capture, image decoding/resize, a vision encoder, or a live model endpoint. The 1 FPS cadence is a capture policy to be applied by the future capture worker, not a timer started by this class.

Do not erase semantic state when replacing an image. The image is ephemeral; the compact state is the short-term continuity that lets the agent compare the current observation with its previous understanding.
