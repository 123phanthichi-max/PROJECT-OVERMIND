package ai.overmind.app

/**
 * Single-slot, latest-frame buffer for low-latency visual perception.
 *
 * Producers never build an unbounded image queue: publishing a frame replaces the
 * previous frame. Consumers request the newest frame after a sequence they have
 * already processed. Frame bytes are copied at the boundary so callers cannot
 * mutate the buffer after publishing or while consuming.
 *
 * This class deliberately does not decode, resize, or encode images. The capture
 * pipeline should produce model-ready JPEG/RGB bytes and keep those transformations
 * outside the synchronized section.
 */
class RollingPerceptionBuffer(
    private val maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES
) {
    data class Frame(
        val sequence: Long,
        val capturedAtMs: Long,
        val mimeType: String,
        val bytes: ByteArray
    )

    data class Snapshot(
        val latestSequence: Long,
        val capturedAtMs: Long?,
        val byteCount: Int,
        val replacedFrames: Long,
        val hasFrame: Boolean
    )

    private var latest: Frame? = null
    private var nextSequence = 1L
    private var replacedFrames = 0L

    init {
        require(maxFrameBytes > 0) { "maxFrameBytes must be positive" }
    }

    /**
     * Atomically replaces the previous frame. Returns its sequence number.
     * Oversized or empty frames are rejected rather than silently truncated.
     */
    @Synchronized
    fun publish(bytes: ByteArray, capturedAtMs: Long, mimeType: String = "image/jpeg"): Long {
        require(bytes.isNotEmpty()) { "Frame must not be empty" }
        require(bytes.size <= maxFrameBytes) { "Frame exceeds maxFrameBytes" }
        require(mimeType.startsWith("image/")) { "mimeType must describe an image" }

        if (latest != null) replacedFrames++
        val sequence = nextSequence++
        latest = Frame(
            sequence = sequence,
            capturedAtMs = capturedAtMs,
            mimeType = mimeType,
            bytes = bytes.copyOf()
        )
        return sequence
    }

    /**
     * Returns only the newest frame if it is newer than [afterSequence].
     * Intermediate frames are intentionally discarded, not queued.
     */
    @Synchronized
    fun latestAfter(afterSequence: Long): Frame? {
        val frame = latest ?: return null
        if (frame.sequence <= afterSequence) return null
        return frame.copy(bytes = frame.bytes.copyOf())
    }

    @Synchronized
    fun snapshot(): Snapshot {
        val frame = latest
        return Snapshot(
            latestSequence = frame?.sequence ?: 0L,
            capturedAtMs = frame?.capturedAtMs,
            byteCount = frame?.bytes?.size ?: 0,
            replacedFrames = replacedFrames,
            hasFrame = frame != null
        )
    }

    /** Drops the current image while preserving monotonic sequence numbering. */
    @Synchronized
    fun clear() {
        latest = null
    }

    companion object {
        const val DEFAULT_MAX_FRAME_BYTES = 8 * 1024 * 1024
    }
}

/**
 * Compact perception state that survives frame replacement.
 * Store semantic facts here, never historical image payloads.
 */
data class PerceptionState(
    val updatedAtMs: Long,
    val facts: Map<String, String>
) {
    fun updated(key: String, value: String, timestampMs: Long): PerceptionState {
        require(key.isNotBlank()) { "State key must not be blank" }
        return copy(updatedAtMs = timestampMs, facts = facts + (key to value))
    }

    companion object {
        val EMPTY = PerceptionState(updatedAtMs = 0L, facts = emptyMap())
    }
}
