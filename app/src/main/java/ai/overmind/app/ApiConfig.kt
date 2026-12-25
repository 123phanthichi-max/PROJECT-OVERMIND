package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ApiProvider(
    val id: String,
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String
)

object ApiProviders {
    val all = listOf(
        ApiProvider("openai", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        ApiProvider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
        ApiProvider("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        ApiProvider("groq", "Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        ApiProvider("custom", "Custom endpoint", "", ""),
        ApiProvider("llama_cpp", "llama.cpp · On-device", "", "")
    )

    fun byId(id: String): ApiProvider = all.firstOrNull { it.id == id } ?: all.first()
}

object ApiConfigStore {
    private const val PREFS = "overmind_api_config"

    fun providerId(context: Context): String {
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("provider", "openai") ?: "openai"
        return if (ApiProviders.all.any { it.id == stored }) stored else "openai"
    }

    fun model(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = providerId(context)
        return prefs.getString("model", ApiProviders.byId(id).defaultModel) ?: ApiProviders.byId(id).defaultModel
    }

    fun modelFor(context: Context, providerId: String): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val defaultModel = ApiProviders.byId(providerId).defaultModel
        val stored = prefs.getString("model_$providerId", null)
        return stored ?: if (providerId == this.providerId(context)) model(context) else defaultModel
    }

    fun baseUrlFor(context: Context, providerId: String): String {
        if (ApiProviders.all.none { it.id == providerId }) return ""
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString("base_url_$providerId", null)
        if (saved != null) return saved
        if (providerId == this.providerId(context)) {
            return prefs.getString("base_url", ApiProviders.byId(providerId).defaultBaseUrl)
                ?: ApiProviders.byId(providerId).defaultBaseUrl
        }
        if (providerId == "custom") {
            return prefs.getString("custom_base_url", "") ?: ""
        }
        return ApiProviders.byId(providerId).defaultBaseUrl
    }

    fun baseUrl(context: Context): String = baseUrlFor(context, providerId(context))

    fun customBaseUrl(context: Context): String = baseUrlFor(context, "custom")

    fun save(context: Context, providerId: String, model: String, baseUrl: String) {
        require(ApiProviders.all.any { it.id == providerId }) { "Unknown API provider." }
        val normalizedBaseUrl = baseUrl.trim().trimEnd('/')
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("provider", providerId)
            .putString("model", model.trim())
            .putString("model_$providerId", model.trim())
            .putString("base_url", normalizedBaseUrl)
            .putString("base_url_$providerId", normalizedBaseUrl)
        if (providerId == "custom") {
            editor.putString("custom_base_url", normalizedBaseUrl)
        }
        editor.apply()
    }
}

data class AgentModelRoute(
    val providerId: String,
    val model: String
)

object ModelFailoverStore {
    private const val PREFS = "overmind_model_failover"
    private const val KEY_ROUTES = "ordered_routes"
    private const val MAX_ROUTES = 10

    fun get(context: Context): List<AgentModelRoute> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ROUTES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until minOf(array.length(), MAX_ROUTES)) {
                    val item = array.optJSONObject(i) ?: continue
                    val provider = item.optString("providerId")
                    val model = item.optString("model").trim()
                    if (ApiProviders.all.any { it.id == provider } && model.isNotBlank()) {
                        add(AgentModelRoute(provider, model))
                    }
                }
            }.distinct()
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, routes: List<AgentModelRoute>) {
        val safe = routes.asSequence()
            .filter { route -> ApiProviders.all.any { it.id == route.providerId } && route.model.isNotBlank() }
            .map { AgentModelRoute(it.providerId, it.model.trim()) }
            .distinct()
            .take(MAX_ROUTES)
            .toList()
        val array = JSONArray()
        safe.forEach { array.put(JSONObject().put("providerId", it.providerId).put("model", it.model)) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ROUTES, array.toString())
            .apply()
    }

    fun add(context: Context, route: AgentModelRoute): List<AgentModelRoute> {
        require(ApiProviders.all.any { it.id == route.providerId }) { "Nhà cung cấp dự phòng không hợp lệ." }
        require(route.model.isNotBlank()) { "Model ID dự phòng đang trống." }
        val current = get(context)
        require(route !in current) { "Model này đã có trong danh sách dự phòng." }
        require(current.size < MAX_ROUTES) { "Chỉ hỗ trợ tối đa $MAX_ROUTES model dự phòng." }
        return (current + AgentModelRoute(route.providerId, route.model.trim())).also { save(context, it) }
    }

    fun move(context: Context, index: Int, offset: Int): List<AgentModelRoute> {
        val current = get(context).toMutableList()
        val target = index + offset
        if (index !in current.indices || target !in current.indices) return current
        val item = current.removeAt(index)
        current.add(target, item)
        return current.also { save(context, it) }
    }

    fun remove(context: Context, index: Int): List<AgentModelRoute> {
        val current = get(context).toMutableList()
        if (index !in current.indices) return current
        current.removeAt(index)
        return current.also { save(context, it) }
    }
}


object AgentRouteStore {
    private const val PREFS = "overmind_agent_routes"
    private val roles = listOf("commander", "researcher", "builder", "critic")

    fun roles(): List<String> = roles

    fun get(context: Context, role: String): AgentModelRoute {
        require(role in roles) { "Unknown agent role." }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val provider = prefs.getString("${role}_provider", null)
            ?: ApiConfigStore.providerId(context)
        val fallback = if (provider == ApiConfigStore.providerId(context)) {
            ApiConfigStore.model(context)
        } else {
            ApiConfigStore.modelFor(context, provider).ifBlank { ApiConfigStore.model(context) }
        }
        val model = prefs.getString("${role}_model", null) ?: fallback
        return AgentModelRoute(provider, model)
    }

    fun save(context: Context, role: String, providerId: String, model: String) {
        require(role in roles) { "Unknown agent role." }
        require(ApiProviders.all.any { it.id == providerId }) { "Unknown API provider." }
        require(model.isNotBlank()) { "Model ID cannot be empty." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("${role}_provider", providerId)
            .putString("${role}_model", model.trim())
            .apply()
    }

    fun reset(context: Context, role: String) {
        require(role in roles) { "Unknown agent role." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("${role}_provider")
            .remove("${role}_model")
            .apply()
    }

    fun validate(context: Context): List<String> {
        val labels = mapOf(
            "commander" to "Commander",
            "researcher" to "Researcher",
            "builder" to "Builder",
            "critic" to "Critic"
        )
        return roles.flatMap { role ->
            val route = get(context, role)
            val issues = mutableListOf<String>()
            if (ApiProviders.all.none { it.id == route.providerId }) {
                issues += "${labels[role]}: nhà cung cấp API không hợp lệ."
            }
            if (route.model.isBlank()) issues += "${labels[role]}: chưa nhập Model ID."
            if (route.providerId == "llama_cpp") {
                if (LlamaCppRuntime.loadedModel() != route.model) {
                    issues += "${labels[role]}: hãy nạp model ${route.model} trong Model Hub trước."
                }
            } else {
                if (!ApiKeyVault.hasKey(context, route.providerId) && route.providerId != "custom") {
                    issues += "${labels[role]}: chưa có API key cho ${ApiProviders.byId(route.providerId).label}."
                }
                if (!ApiCompatibleClient.isValidHttpsBaseUrl(ApiConfigStore.baseUrlFor(context, route.providerId))) {
                    issues += "${labels[role]}: API Base URL cần là HTTPS hợp lệ trong API Settings."
                }
            }
            issues
        }.distinct()
    }
}

object ApiKeyVault {
    private const val PREFS = "overmind_secure_keys"
    private const val KEY_ALIAS = "overmind_api_key_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun hasKey(context: Context, providerId: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains("key_$providerId")

    fun save(context: Context, providerId: String, apiKey: String) {
        require(ApiProviders.all.any { it.id == providerId }) { "Unknown API provider." }
        require(apiKey.isNotBlank()) { "API key is empty." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        val encoded = Base64.encodeToString(packed, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("key_$providerId", encoded)
            .apply()
    }

    fun load(context: Context, providerId: String): String? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("key_$providerId", null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > 12) { "Stored key data is invalid." }
        val iv = packed.copyOfRange(0, 12)
        val encrypted = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }

    fun delete(context: Context, providerId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("key_$providerId")
            .apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}

object ApiCompatibleClient {
    internal fun isValidHttpsBaseUrl(raw: String): Boolean = runCatching {
        val uri = java.net.URI(raw.trim().trimEnd('/'))
        val host = uri.host?.lowercase().orEmpty()
        val loopback = host == "localhost"
        (uri.scheme.equals("https", true) || (uri.scheme.equals("http", true) && loopback)) &&
            host.isNotBlank() && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null &&
            (uri.port == -1 || uri.port in 1..65535)
    }.getOrDefault(false)

    private fun validatedBaseUrl(raw: String): String {
        val normalized = raw.trim().trimEnd('/')
        require(isValidHttpsBaseUrl(normalized)) {
            "API Base URL phải là HTTPS hợp lệ, không chứa thông tin đăng nhập, query hoặc fragment."
        }
        return normalized
    }

    private fun readLimited(stream: java.io.InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        val output = java.io.ByteArrayOutputStream()
        stream.use { input ->
            val buffer = ByteArray(8192)
            var total = 0
            while (total < maxBytes) {
                val count = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                if (count < 0) break
                output.write(buffer, 0, count)
                total += count
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

    suspend fun testConnection(context: Context): Result<String> = withContext(Dispatchers.IO) {
        try {
            val providerId = ApiConfigStore.providerId(context)
            require(ApiProviders.all.any { it.id == providerId }) { "Nhà cung cấp API không hợp lệ." }
                val key = ApiKeyVault.load(context, providerId)
                ?: if (providerId == "custom") "" else error("Chưa lưu API key cho nhà cung cấp này.")
            val baseUrl = validatedBaseUrl(ApiConfigStore.baseUrl(context))
            val connection = (URL("$baseUrl/models").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 12000
                if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("Accept", "application/json")
                instanceFollowRedirects = false
            }
            try {
                val code = connection.responseCode
                if (code in 200..299) Result.success("Endpoint /models phản hồi thành công. Điều này xác nhận nhà cung cấp có thể truy cập, chưa xác nhận model chat; hãy gửi một tin nhắn thử.")
                else {
                    val body = readLimited(connection.errorStream, 16 * 1024)
                    val detail = runCatching { JSONObject(body).optJSONObject("error")?.optString("message") }.getOrNull()
                    error(detail?.takeIf { it.isNotBlank() && it != "null" } ?: "Nhà cung cấp trả về HTTP $code.")
                }
            } finally {
                connection.disconnect()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private class ApiRequestException(
        message: String,
        val statusCode: Int,
        val providerError: String
    ) : IllegalStateException(message)

    private fun shouldFailover(error: Throwable): Boolean {
        if (error is CancellationException) return false
        if (error is ApiRequestException) {
            return error.statusCode == 402 || error.statusCode == 429 ||
                error.statusCode in 500..599 ||
                error.providerError.contains("quota", true) ||
                error.providerError.contains("rate_limit", true) ||
                error.providerError.contains("context_length", true) ||
                error.providerError.contains("insufficient_quota", true)
        }
        return error is java.io.IOException
    }

    suspend fun chat(
        context: Context,
        history: List<Pair<String, String>>,
        systemPrompt: String? = null,
        route: AgentModelRoute? = null
    ): String = withContext(Dispatchers.IO) {
        val primary = route ?: AgentModelRoute(ApiConfigStore.providerId(context), ApiConfigStore.model(context))
        val candidates = (listOf(primary) + ModelFailoverStore.get(context))
            .distinct()
            .filter { ApiProviders.all.any { provider -> provider.id == it.providerId } }
            .filter { it.model.isNotBlank() }
            .filter { candidate ->
                candidate.providerId == "llama_cpp" ||
                    ApiKeyVault.hasKey(context, candidate.providerId) ||
                    (candidate.providerId == "custom" && isValidHttpsBaseUrl(ApiConfigStore.baseUrlFor(context, "custom")))
            }
            .take(1 + 10)
        require(candidates.isNotEmpty()) {
            "Không có model khả dụng: hãy lưu API key cho model chính hoặc ít nhất một model dự phòng."
        }

        var lastError: Throwable? = null
        for ((index, candidate) in candidates.withIndex()) {
            try {
                return@withContext chatSingle(context, history, systemPrompt, candidate)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                if (!shouldFailover(error) || index == candidates.lastIndex) throw error
            }
        }
        throw lastError ?: IllegalStateException("Tất cả model dự phòng đều không khả dụng.")
    }

    private suspend fun chatSingle(
        context: Context,
        history: List<Pair<String, String>>,
        systemPrompt: String?,
        route: AgentModelRoute
    ): String {
        if (route.providerId == "llama_cpp") {
            require(LlamaCppRuntime.loadedModel() == route.model) {
                "Model local ${route.model} chưa được nạp trong llama.cpp."
            }
            return LlamaCppRuntime.chat(systemPrompt, history)
        }
        val providerId = route.providerId
        require(ApiProviders.all.any { it.id == providerId }) { "Nhà cung cấp API không hợp lệ." }
        val key = ApiKeyVault.load(context, providerId)
            ?: if (providerId == "custom") "" else error("Chưa có API key cho nhà cung cấp $providerId.")
        val baseUrl = validatedBaseUrl(ApiConfigStore.baseUrlFor(context, providerId))
        val model = route.model
        require(model.isNotBlank()) { "Bạn chưa nhập tên model." }

        val memoryQuery = history.lastOrNull { (role, content) ->
            role.equals("user", ignoreCase = true) &&
                !content.startsWith("KẾT QUẢ CÔNG CỤ THỰC TẾ:")
        }?.second?.takeLast(1800)
        val effectiveSystemPrompt = AgentIdentityPrompt.compose(context, systemPrompt, memoryQuery)
        val messages = JSONArray()
        if (effectiveSystemPrompt.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", effectiveSystemPrompt))
        }
        history.forEach { (role, content) ->
            messages.put(JSONObject().put("role", role).put("content", content))
        }
        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)

        val connection = (URL("$baseUrl/chat/completions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 90000
            doOutput = true
            if (key.isNotBlank()) setRequestProperty("Authorization", "Bearer $key")
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            instanceFollowRedirects = false
        }
        return try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val body = readLimited(
                if (code in 200..299) connection.inputStream else connection.errorStream,
                1024 * 1024
            )
            if (code !in 200..299) {
                val root = runCatching { JSONObject(body) }.getOrNull()
                val errorObject = root?.optJSONObject("error")
                val detail = errorObject?.optString("message")
                    ?.takeIf { it.isNotBlank() && it != "null" }
                    ?: "API trả về HTTP $code."
                val providerError = listOf(
                    errorObject?.optString("code").orEmpty(),
                    errorObject?.optString("type").orEmpty(),
                    detail
                ).joinToString(" ")
                throw ApiRequestException(detail, code, providerError)
            }
            val root = JSONObject(body)
            root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.takeIf { it.isNotBlank() }
                ?: error("Phản hồi API không có nội dung.")
        } finally {
            connection.disconnect()
        }
    }

}
