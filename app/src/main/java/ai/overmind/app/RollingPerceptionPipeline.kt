package ai.overmind.app

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A captured, already encoded image. Capture adapters should resize before publishing. */
data class CapturedVisionFrame(
    val bytes: ByteArray,
    val capturedAtMs: Long,
    val mimeType: String = "image/jpeg"
)

/** Platform adapter. Android MediaProjection can implement this after user consent. */
fun interface VisionFrameSource {
    suspend fun capture(): CapturedVisionFrame?
}

/** Model adapter receives one latest frame plus compact semantic continuity, never a frame queue. */
fun interface VisionFrameConsumer {
    suspend fun consume(frame: RollingPerceptionBuffer.Frame, state: PerceptionState): String?
}

/**
 * 1-FPS latest-wins pipeline. Capture and inference are independent coroutines:
 * while inference runs, new frames overwrite the single slot and wakeups are conflated.
 */
class RollingPerceptionWorker(
    private val scope: CoroutineScope,
    private val source: VisionFrameSource,
    private val consumer: VisionFrameConsumer,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    private val buffer: RollingPerceptionBuffer = RollingPerceptionBuffer(),
    initialState: PerceptionState = PerceptionState.EMPTY,
    private val onStateChanged: (PerceptionState) -> Unit = {},
    private val onError: (String) -> Unit = {}
) {
    private val wakeups = Channel<Unit>(Channel.CONFLATED)
    private var captureJob: Job? = null
    private var consumeJob: Job? = null
    @Volatile private var state = initialState
    @Volatile private var lastProcessedSequence = 0L

    init {
        require(intervalMs >= 1000L) { "Vision capture cadence must be at most 1 FPS" }
    }

    @Synchronized
    fun start() {
        if (captureJob?.isActive == true || consumeJob?.isActive == true) return
        captureJob = scope.launch {
            while (isActive) {
                val startedAt = System.nanoTime()
                try {
                    val captured = source.capture()
                    if (captured != null) {
                        val sequence = buffer.publish(
                            captured.bytes,
                            captured.capturedAtMs,
                            captured.mimeType
                        )
                        wakeups.trySend(Unit)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onError(error.message ?: "Không thể thu nhận khung hình.")
                }
                val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L
                delay((intervalMs - elapsedMs).coerceAtLeast(0L))
            }
        }
        consumeJob = scope.launch {
            for (ignored in wakeups) {
                val frame = buffer.latestAfter(lastProcessedSequence) ?: continue
                try {
                    val update = consumer.consume(frame, state)
                    lastProcessedSequence = frame.sequence
                    if (!update.isNullOrBlank()) {
                        state = state.updated("latest_observation", update, frame.capturedAtMs)
                        onStateChanged(state)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    onError(error.message ?: "Vision model xử lý khung hình thất bại.")
                } finally {
                    lastProcessedSequence = maxOf(lastProcessedSequence, frame.sequence)
                }
                // If newer frames arrived during inference, process only the newest one.
                if (buffer.snapshot().latestSequence > lastProcessedSequence) wakeups.trySend(Unit)
            }
        }
    }

    @Synchronized
    fun stop() {
        captureJob?.cancel()
        consumeJob?.cancel()
        captureJob = null
        consumeJob = null
        wakeups.trySend(Unit)
    }

    fun snapshot(): RollingPerceptionBuffer.Snapshot = buffer.snapshot()
    fun currentState(): PerceptionState = state

    companion object {
        const val DEFAULT_INTERVAL_MS = 1000L
    }
}

/**
 * OpenAI-compatible multimodal adapter. The configured endpoint must accept
 * image_url data URLs; text-only endpoints will return a clear HTTP/API error.
 */
class OpenAiCompatibleVisionConsumer(
    private val context: Context,
    private val config: InferenceEndpointConfig,
    private val maxResponseBytes: Int = 256 * 1024
) : VisionFrameConsumer {
    override suspend fun consume(
        frame: RollingPerceptionBuffer.Frame,
        state: PerceptionState
    ): String = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        require(InferenceRouterPolicy.isAllowedBaseUrl(config.baseUrl)) {
            "Endpoint phải dùng HTTPS (HTTP chỉ cho localhost)."
        }
        require(config.modelId.isNotBlank()) { "Chưa chọn model." }
        require(frame.bytes.isNotEmpty() && frame.bytes.size <= RollingPerceptionBuffer.DEFAULT_MAX_FRAME_BYTES)
        val encoded = Base64.encodeToString(frame.bytes, Base64.NO_WRAP)
        val facts = state.facts.entries.take(20).joinToString("\n") { "${it.key}: ${it.value}" }
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put(
                "text",
                "Mô tả trạng thái hiện tại trong 1-3 câu ngắn. Chỉ nêu điều quan sát được. " +
                    "Thông tin trước đó (có thể đã lỗi thời):\n$facts"
            ))
            .put(JSONObject().put("type", "image_url").put(
                "image_url",
                JSONObject().put("url", "data:${frame.mimeType};base64,$encoded")
            ))
        val payload = JSONObject()
            .put("model", config.modelId)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            .put("temperature", 0)
            .put("max_tokens", 160)
            .put("stream", false)
        val connection = (URL(config.baseUrl.trimEnd('/') + "/chat/completions")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10000
            readTimeout = 45000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/RollingVision")
            instanceFollowRedirects = false
            ApiKeyVault.load(context, "custom")?.takeIf { it.isNotBlank() }?.let {
                setRequestProperty("Authorization", "Bearer $it")
            }
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = runCatching {
                    connection.errorStream?.use { stream ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(1024)
                        var total = 0
                        val limit = minOf(maxResponseBytes, 4096)
                        while (total < limit) {
                            val count = stream.read(buffer, 0, minOf(buffer.size, limit - total))
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            total += count
                        }
                        String(output.toByteArray(), Charsets.UTF_8)
                    }.orEmpty()
                }.getOrDefault("")
                error("Vision endpoint trả HTTP $code. $detail")
            }
            val body = connection.inputStream.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(buffer, 0, minOf(buffer.size, maxResponseBytes - total + 1))
                    if (count < 0) break
                    total += count
                    require(total <= maxResponseBytes) { "Vision response vượt giới hạn." }
                    output.write(buffer, 0, count)
                }
                String(output.toByteArray(), Charsets.UTF_8)
            }
            JSONObject(body).optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content")
                ?.takeIf { it.isNotBlank() && it != "null" }
                ?: error("Vision model không trả về mô tả.")
        } finally {
            connection.disconnect()
        }
    }
}
