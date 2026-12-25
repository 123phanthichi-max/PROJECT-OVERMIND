package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class HuggingFaceAccount(val username: String, val avatarUrl: String = "")
data class HuggingFaceDeviceLogin(
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int
)

object HuggingFaceAuth {
    // Register a public OAuth app (no client secret) and put its Client ID here.
    // Required app scopes: openid, profile, read-repos, gated-repos.
    private const val OAUTH_CLIENT_ID = ""
    private const val DEVICE_ENDPOINT = "https://huggingface.co/oauth/device"
    private const val TOKEN_ENDPOINT = "https://huggingface.co/oauth/token"
    private const val USERINFO_ENDPOINT = "https://huggingface.co/oauth/userinfo"
    private const val PREFS = "overmind_hf_auth"
    private const val TOKEN_KEY = "encrypted_access_token"
    private const val KEY_ALIAS = "overmind_hf_oauth_aes"
    private const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"

    fun configuredClientId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("oauth_client_id", OAUTH_CLIENT_ID)?.trim().orEmpty()

    fun saveClientId(context: Context, clientId: String) {
        require(clientId.length <= 256 && (clientId.isBlank() || clientId.matches(Regex("^[A-Za-z0-9._:/-]+$")))) {
            "OAuth Client ID không hợp lệ."
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("oauth_client_id", clientId.trim()).apply()
    }

    fun isConfigured(context: Context): Boolean = configuredClientId(context).isNotBlank()

    fun savedUsername(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("username", "") ?: ""

    fun hasToken(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(TOKEN_KEY)

    fun authorizationHeader(context: Context): String? =
        accessToken(context)?.let { "Bearer $it" }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun saveToken(context: Context, token: String, username: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(TOKEN_KEY, Base64.encodeToString(packed, Base64.NO_WRAP))
            .putString("username", username)
            .apply()
    }

    private fun accessToken(context: Context): String? = runCatching {
        val packed = Base64.decode(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TOKEN_KEY, null),
            Base64.NO_WRAP
        )
        require(packed.size > 12)
        val iv = packed.copyOfRange(0, 12)
        val encrypted = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.getOrNull()

    private fun formPost(endpoint: String, fields: Map<String, String>): JSONObject {
        val body = fields.entries.joinToString("&") {
            URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
        }
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            instanceFollowRedirects = false
        }
        return try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            require(response.length <= 256_000) { "Phản hồi OAuth quá lớn." }
            val json = if (response.isBlank()) JSONObject() else JSONObject(response)
            if (connection.responseCode !in 200..299) {
                val error = json.optString("error_description").ifBlank { json.optString("error") }
                throw IllegalStateException(error.ifBlank { "Hugging Face OAuth HTTP ${connection.responseCode}" })
            }
            json
        } finally {
            connection.disconnect()
        }
    }

    suspend fun beginDeviceLogin(context: Context): HuggingFaceDeviceLogin = withContext(Dispatchers.IO) {
        val clientId = configuredClientId(context)
        check(clientId.isNotBlank()) { "OVERMIND chưa được cấu hình Hugging Face OAuth Client ID." }
        val response = formPost(DEVICE_ENDPOINT, mapOf("client_id" to clientId))
        val deviceCode = response.optString("device_code")
        val userCode = response.optString("user_code")
        val uri = response.optString("verification_uri").ifBlank {
            response.optString("verification_uri_complete")
        }
        require(deviceCode.isNotBlank() && userCode.isNotBlank() && uri.startsWith("https://huggingface.co/")) {
            "Hugging Face trả về dữ liệu đăng nhập không hợp lệ."
        }
        PendingDeviceCode.value = deviceCode
        HuggingFaceDeviceLogin(
            userCode = userCode,
            verificationUri = uri,
            expiresInSeconds = response.optInt("expires_in", 600).coerceIn(60, 1800),
            intervalSeconds = response.optInt("interval", 5).coerceIn(2, 30)
        )
    }

    private object PendingDeviceCode {
        @Volatile var value: String = ""
    }

    suspend fun awaitDeviceLogin(context: Context, login: HuggingFaceDeviceLogin): HuggingFaceAccount =
        withContext(Dispatchers.IO) {
            val deviceCode = PendingDeviceCode.value
            require(deviceCode.isNotBlank()) { "Phiên đăng nhập đã hết hiệu lực. Hãy bắt đầu lại." }
            val deadline = System.currentTimeMillis() + login.expiresInSeconds * 1000L
            var interval = login.intervalSeconds
            try {
                while (System.currentTimeMillis() < deadline) {
                    delay(interval * 1000L)
                    val response = try {
                        formPost(
                            TOKEN_ENDPOINT,
                            mapOf(
                                "grant_type" to DEVICE_GRANT,
                                "device_code" to deviceCode,
                                "client_id" to configuredClientId(context)
                            )
                        )
                    } catch (error: Exception) {
                        val message = error.message.orEmpty()
                        when {
                            message.contains("authorization_pending", true) -> continue
                            message.contains("slow_down", true) -> {
                                interval = (interval + 5).coerceAtMost(30)
                                continue
                            }
                            else -> throw error
                        }
                    }
                    val token = response.optString("access_token")
                    require(token.isNotBlank()) { "OAuth không trả về access token." }
                    val userInfo = authenticatedGet(USERINFO_ENDPOINT, token)
                    val username = userInfo.optString("preferred_username")
                        .ifBlank { userInfo.optString("name") }
                    require(username.isNotBlank()) { "Không đọc được tên tài khoản Hugging Face." }
                    saveToken(context, token, username)
                    PendingDeviceCode.value = ""
                    return@withContext HuggingFaceAccount(username, userInfo.optString("picture"))
                }
                throw IllegalStateException("Mã đăng nhập đã hết hạn. Hãy thử lại.")
            } finally {
                PendingDeviceCode.value = ""
            }
        }

    private suspend fun authenticatedGet(endpoint: String, token: String): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 20000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                instanceFollowRedirects = false
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                require(body.length <= 256_000) { "Hugging Face trả về dữ liệu quá lớn." }
                require(code in 200..299) { "Không xác minh được tài khoản Hugging Face (HTTP $code)." }
                JSONObject(body)
            } finally {
                connection.disconnect()
            }
        }

    suspend fun verifySavedAccount(context: Context): HuggingFaceAccount? {
        val token = accessToken(context) ?: return null
        return runCatching {
            val info = authenticatedGet(USERINFO_ENDPOINT, token)
            HuggingFaceAccount(
                info.optString("preferred_username").ifBlank { info.optString("name") },
                info.optString("picture")
            )
        }.getOrNull()
    }

    suspend fun authorizedGet(context: Context, endpoint: String): JSONObject? {
        val token = accessToken(context) ?: return null
        return authenticatedGet(endpoint, token)
    }

    suspend fun disconnect(context: Context) = withContext(Dispatchers.IO) {
        val token = accessToken(context)
        if (!token.isNullOrBlank() && configuredClientId(context).isNotBlank()) {
            runCatching {
                formPost(
                    "https://huggingface.co/oauth/revoke",
                    mapOf(
                        "client_id" to configuredClientId(context),
                        "token" to token,
                        "token_type_hint" to "access_token"
                    )
                )
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(TOKEN_KEY)
            .remove("username")
            .apply()
    }
}
