package ai.overmind.app

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ReasoningBenchmarkCase(
    val id: String,
    val prompt: String,
    val expectedAnswer: String
)

data class ReasoningBenchmarkItem(
    val id: String,
    val expectedAnswer: String,
    val actualAnswer: String,
    val correct: Boolean,
    val latencyMs: Long
)

data class ReasoningBenchmarkReport(
    val endpoint: String,
    val modelId: String,
    val items: List<ReasoningBenchmarkItem>,
    val completedAtEpochMs: Long
) {
    val correctCount: Int get() = items.count { it.correct }
    val totalCount: Int get() = items.size
    val scorePercent: Int get() = if (totalCount == 0) 0 else correctCount * 100 / totalCount
}

object ReasoningBenchmarkPolicy {
    val cases = listOf(
        ReasoningBenchmarkCase(
            "multi_step_arithmetic",
            "A shop has 3 boxes with 8 pencils in each box. It sells 5 pencils. How many pencils remain? Return exactly one line: ANSWER: <number>",
            "19"
        ),
        ReasoningBenchmarkCase(
            "logical_entailment",
            "Premise 1: Every tulip is a flower. Premise 2: Some flowers fade quickly. Does it logically follow that some tulips fade quickly? Answer YES or NO. Return exactly one line: ANSWER: <YES or NO>",
            "NO"
        ),
        ReasoningBenchmarkCase(
            "number_sequence",
            "Find the next number in the sequence 2, 6, 12, 20, 30. Return exactly one line: ANSWER: <number>",
            "42"
        ),
        ReasoningBenchmarkCase(
            "time_calculation",
            "A meeting starts at 14:35 and lasts 1 hour 50 minutes. What time does it end in 24-hour format? Return exactly one line: ANSWER: HH:MM",
            "16:25"
        )
    )

    fun extractAnswer(response: String): String =
        Regex("(?im)^\\s*ANSWER\\s*:\\s*(.*?)\\s*$")
            .findAll(response)
            .lastOrNull()
            ?.groupValues?.getOrNull(1)
            ?.trim()
            ?.trimEnd('.', '!', '?')
            ?.uppercase()
            .orEmpty()

    fun isCorrect(actual: String, expected: String): Boolean =
        actual.trim().uppercase().replace(Regex("\\s+"), "") ==
            expected.trim().uppercase().replace(Regex("\\s+"), "")
}

data class InferenceEndpointConfig(
    val baseUrl: String,
    val modelId: String
)

data class InferenceProbeResult(
    val reachable: Boolean,
    val models: List<String>,
    val message: String
)

data class InferenceBenchmarkRecord(
    val endpoint: String,
    val modelId: String,
    val responseLatencyMs: Long,
    val estimatedTokensPerSecond: Double,
    val availableRamMb: Long,
    val completedAtEpochMs: Long
)

data class InferenceResponse(
    val text: String,
    val responseLatencyMs: Long,
    val estimatedTokensPerSecond: Double
)

object InferenceRouterPolicy {
    fun isAllowedBaseUrl(value: String): Boolean {
        val parsed = runCatching { URL(value.trim().trimEnd('/')) }.getOrNull() ?: return false
        if (parsed.userInfo != null || parsed.query != null || parsed.ref != null) return false
        val host = parsed.host.lowercase()
        val local = host == "localhost"
        return (parsed.protocol == "https" || (parsed.protocol == "http" && local)) &&
            parsed.port in -1..65535 &&
            parsed.path.length <= 180
    }

    fun canActivate(probePassed: Boolean, benchmarkPassed: Boolean, modelId: String): Boolean =
        probePassed && benchmarkPassed && modelId.isNotBlank() && modelId.length <= 300

    fun estimateTokensPerSecond(estimatedTokens: Int, elapsedMs: Long): Double =
        if (estimatedTokens <= 0 || elapsedMs <= 0L) 0.0
        else estimatedTokens * 1000.0 / elapsedMs
}

object InferenceRouterStore {
    private const val PREFS = "overmind_inference_router"
    private const val KEY_URL = "base_url"
    private const val KEY_MODEL = "model_id"
    private const val KEY_ACTIVE = "active_route"
    private const val KEY_LAST_BENCHMARK = "last_benchmark"

    fun config(context: Context): InferenceEndpointConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return InferenceEndpointConfig(
            prefs.getString(KEY_URL, "") ?: "",
            prefs.getString(KEY_MODEL, "") ?: ""
        )
    }

    fun saveConfig(context: Context, config: InferenceEndpointConfig) {
        require(InferenceRouterPolicy.isAllowedBaseUrl(config.baseUrl))
        require(config.modelId.isNotBlank() && config.modelId.length <= 300)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, config.baseUrl.trim().trimEnd('/'))
            .putString(KEY_MODEL, config.modelId.trim())
            .apply()
    }

    fun activate(context: Context, config: InferenceEndpointConfig, probePassed: Boolean, benchmarkPassed: Boolean) {
        require(InferenceRouterPolicy.canActivate(probePassed, benchmarkPassed, config.modelId))
        saveConfig(context, config)
        ApiConfigStore.save(context, "custom", config.modelId, config.baseUrl)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACTIVE, "${config.baseUrl.trim().trimEnd('/') }|${config.modelId.trim()}")
            .apply()
    }

    fun activeRoute(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACTIVE, "") ?: ""

    fun saveBenchmark(context: Context, record: InferenceBenchmarkRecord) {
        val json = JSONObject()
            .put("endpoint", record.endpoint)
            .put("modelId", record.modelId)
            .put("responseLatencyMs", record.responseLatencyMs)
            .put("estimatedTokensPerSecond", record.estimatedTokensPerSecond)
            .put("availableRamMb", record.availableRamMb)
            .put("completedAtEpochMs", record.completedAtEpochMs)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_BENCHMARK, json.toString())
            .apply()
    }

    fun lastBenchmark(context: Context): InferenceBenchmarkRecord? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST_BENCHMARK, null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            InferenceBenchmarkRecord(
                endpoint = json.getString("endpoint"),
                modelId = json.getString("modelId"),
                responseLatencyMs = json.getLong("responseLatencyMs"),
                estimatedTokensPerSecond = json.getDouble("estimatedTokensPerSecond"),
                availableRamMb = json.getLong("availableRamMb"),
                completedAtEpochMs = json.getLong("completedAtEpochMs")
            )
        }.getOrNull()
    }
}

object InferenceRouter {
    private fun readLimited(stream: java.io.InputStream?, maxBytes: Int): String {
        require(stream != null) { "Máy chủ không trả nội dung." }
        val output = java.io.ByteArrayOutputStream()
        stream.use { input ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - total + 1))
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Phản hồi inference vượt giới hạn an toàn." }
                output.write(buffer, 0, count)
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    suspend fun probe(context: Context, config: InferenceEndpointConfig): InferenceProbeResult = withContext(Dispatchers.IO) {
        require(InferenceRouterPolicy.isAllowedBaseUrl(config.baseUrl)) { "Endpoint phải dùng HTTPS (HTTP chỉ cho localhost)." }
        val url = URL(config.baseUrl.trimEnd('/') + "/models")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 12000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/InferenceRouter")
            instanceFollowRedirects = false
            ApiKeyVault.load(context, "custom")?.takeIf { it.isNotBlank() }?.let {
                setRequestProperty("Authorization", "Bearer $it")
            }
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) return@withContext InferenceProbeResult(false, emptyList(), "Endpoint trả HTTP $code.")
            val body = readLimited(connection.inputStream, 1_000_000)
            val array = JSONObject(body).optJSONArray("data") ?: JSONArray()
            val models = (0 until minOf(array.length(), 100)).mapNotNull { i ->
                array.optJSONObject(i)?.optString("id")?.takeIf { !it.isNullOrBlank() && it != "null" }
            }
            InferenceProbeResult(true, models, "Kết nối thành công, tìm thấy ${models.size} model.")
        } finally {
            connection.disconnect()
        }
    }

    suspend fun benchmark(context: Context, config: InferenceEndpointConfig, availableRamMb: Long): Pair<InferenceResponse, InferenceBenchmarkRecord> =
        withContext(Dispatchers.IO) {
            require(InferenceRouterPolicy.isAllowedBaseUrl(config.baseUrl))
            require(config.modelId.isNotBlank())
            val payload = JSONObject()
                .put("model", config.modelId)
                .put("messages", JSONArray().put(
                    JSONObject().put("role", "user").put("content", "Reply with exactly: OVERMIND_OK")
                ))
                .put("temperature", 0)
                .put("max_tokens", 24)
                .put("stream", false)
            val connection = (URL(config.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 60000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "PROJECT-OVERMIND/InferenceRouter")
                instanceFollowRedirects = false
                ApiKeyVault.load(context, "custom")?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            try {
                val started = SystemClock.elapsedRealtime()
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val detail = runCatching { readLimited(connection.errorStream, 500) }.getOrDefault("")
                    error("Inference endpoint trả HTTP $code. $detail")
                }
                val body = readLimited(connection.inputStream, 1_000_000)
                val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                val json = JSONObject(body)
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                    ?: error("Endpoint không trả về choices.")
                val message = choice.optJSONObject("message")
                val answer = message?.optString("content").orEmpty()
                require(answer.isNotBlank()) { "Model trả về nội dung rỗng." }
                val estimatedTokens = json.optJSONObject("usage")?.optInt("completion_tokens", 0)
                    ?.takeIf { it > 0 } ?: (answer.length / 4).coerceAtLeast(1)
                val speed = InferenceRouterPolicy.estimateTokensPerSecond(estimatedTokens, elapsed)
                val response = InferenceResponse(answer, elapsed, speed)
                val record = InferenceBenchmarkRecord(
                    endpoint = config.baseUrl.trimEnd('/'),
                    modelId = config.modelId,
                    responseLatencyMs = elapsed,
                    estimatedTokensPerSecond = speed,
                    availableRamMb = availableRamMb,
                    completedAtEpochMs = System.currentTimeMillis()
                )
                response to record
            } finally {
                connection.disconnect()
            }
        }
    suspend fun reasoningBenchmark(
        context: Context,
        config: InferenceEndpointConfig
    ): ReasoningBenchmarkReport = withContext(Dispatchers.IO) {
        require(InferenceRouterPolicy.isAllowedBaseUrl(config.baseUrl)) {
            "Endpoint phải dùng HTTPS (HTTP chỉ cho localhost)."
        }
        require(config.modelId.isNotBlank() && config.modelId.length <= 300) {
            "Model ID không hợp lệ."
        }
        val items = ReasoningBenchmarkPolicy.cases.map { testCase ->
            val payload = JSONObject()
                .put("model", config.modelId)
                .put("messages", JSONArray().put(
                    JSONObject().put(
                        "role", "user"
                    ).put(
                        "content",
                        testCase.prompt + "\nDo not include explanations. Follow the exact ANSWER format."
                    )
                ))
                .put("temperature", 0)
                .put("max_tokens", 80)
                .put("stream", false)
            val connection = (URL(config.baseUrl.trimEnd('/') + "/chat/completions")
                .openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10000
                readTimeout = 45000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "PROJECT-OVERMIND/ReasoningBenchmark")
                instanceFollowRedirects = false
                ApiKeyVault.load(context, "custom")?.takeIf { it.isNotBlank() }?.let {
                    setRequestProperty("Authorization", "Bearer $it")
                }
            }
            try {
                val started = SystemClock.elapsedRealtime()
                connection.outputStream.use {
                    it.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                if (code !in 200..299) {
                    val detail = runCatching { readLimited(connection.errorStream, 500) }.getOrDefault("")
                    error("Bài thử ${testCase.id}: endpoint trả HTTP $code. $detail")
                }
                val body = readLimited(connection.inputStream, 256_000)
                val latency = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
                val json = JSONObject(body)
                val message = json.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")
                val responseText = message?.optString("content").orEmpty()
                require(responseText.isNotBlank()) { "Bài thử ${testCase.id}: model trả nội dung rỗng." }
                val answer = ReasoningBenchmarkPolicy.extractAnswer(responseText)
                ReasoningBenchmarkItem(
                    id = testCase.id,
                    expectedAnswer = testCase.expectedAnswer,
                    actualAnswer = answer,
                    correct = ReasoningBenchmarkPolicy.isCorrect(answer, testCase.expectedAnswer),
                    latencyMs = latency
                )
            } finally {
                connection.disconnect()
            }
        }
        ReasoningBenchmarkReport(
            endpoint = config.baseUrl.trimEnd('/'),
            modelId = config.modelId,
            items = items,
            completedAtEpochMs = System.currentTimeMillis()
        )
    }

}
