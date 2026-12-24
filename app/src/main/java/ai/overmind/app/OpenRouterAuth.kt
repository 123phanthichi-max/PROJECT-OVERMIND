package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Native-app OpenRouter sign-in using the documented headless OAuth PKCE flow.
 * The app never asks for or handles the user's OpenRouter password.
 */
object OpenRouterAuth {
    private const val AUTH_URL = "https://openrouter.ai/auth"
    private const val EXCHANGE_URL = "https://openrouter.ai/api/v1/auth/keys"
    private const val MODELS_URL = "https://openrouter.ai/api/v1/models"
    private const val PREFS = "overmind_openrouter_oauth"
    private const val VERIFIER_KEY = "encrypted_pkce_verifier"
    private const val KEY_ALIAS = "overmind_openrouter_pkce_aes_v1"
    private const val BASE_URL = "https://openrouter.ai/api/v1"
    private const val DEFAULT_MODEL = "openrouter/free"

    /**
     * Headless mode is used because OpenRouter documents copy/paste authorization
     * codes for native/CLI apps that cannot receive a hosted HTTPS callback.
     */
    fun beginAuthorization(context: Context): String {
        val random = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(
            random,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        saveVerifier(context, verifier)

        return "$AUTH_URL?code_challenge=$challenge" +
            "&code_challenge_method=S256" +
            "&key_label=OVERMIND" +
            "&limit=0.01" +
            "&expiration=180-days"
    }

    suspend fun completeAuthorization(context: Context, rawCode: String): String =
        withContext(Dispatchers.IO) {
            val code = rawCode.trim()
            require(code.length in 8..2048 && !code.any { it.isWhitespace() }) {
                "Mã xác nhận không hợp lệ. Hãy sao chép nguyên mã OpenRouter hiển thị."
            }
            val verifier = loadVerifier(context)
                ?: error("Phiên đăng nhập đã hết. Hãy bắt đầu đăng nhập lại.")

            val payload = JSONObject()
                .put("code", code)
                .put("code_verifier", verifier)
                .put("code_challenge_method", "S256")

            val connection = (URL(EXCHANGE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                instanceFollowRedirects = false
            }

            val response = try {
                connection.outputStream.use {
                    it.write(payload.toString().toByteArray(Charsets.UTF_8))
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (total <= 128 * 1024) {
                        val count = input.read(buffer, 0, minOf(buffer.size, 128 * 1024 + 1 - total))
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        total += count
                    }
                    require(total <= 128 * 1024) { "OpenRouter trả về phản hồi quá lớn." }
                    String(output.toByteArray(), Charsets.UTF_8)
                }.orEmpty()
                val json = if (body.isBlank()) JSONObject() else JSONObject(body)
                if (status !in 200..299) {
                    val detail = json.optJSONObject("error")?.optString("message")
                        ?.takeIf { !it.isNullOrBlank() }
                        ?: json.optString("error_description").takeIf { it.isNotBlank() }
                        ?: json.optString("message").takeIf { it.isNotBlank() }
                    error(detail ?: "OpenRouter từ chối mã xác nhận (HTTP $status).")
                }
                json
            } finally {
                connection.disconnect()
            }

            val apiKey = response.optString("key").ifBlank {
                response.optJSONObject("data")?.optString("key").orEmpty()
            }
            require(apiKey.startsWith("sk-or-v1-") && apiKey.length >= 40) {
                "OpenRouter không trả về API key hợp lệ."
            }

            verifyApiKey(apiKey)
            ApiKeyVault.save(context, "openrouter", apiKey)
            ApiConfigStore.save(context, "openrouter", DEFAULT_MODEL, BASE_URL)
            clearVerifier(context)
            "Đã kết nối OpenRouter. API key được mã hóa trên thiết bị."
        }

    private fun verifyApiKey(apiKey: String) {
        val connection = (URL(MODELS_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 18000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Accept", "application/json")
            instanceFollowRedirects = false
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                val stream = connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText().take(16 * 1024) }.orEmpty()
                val detail = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()
                error(detail?.takeIf { it.isNotBlank() && it != "null" }
                    ?: "Không xác minh được API key OpenRouter (HTTP $status).")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun saveVerifier(context: Context, verifier: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(verifier.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(VERIFIER_KEY, Base64.encodeToString(packed, Base64.NO_WRAP))
            .apply()
    }

    private fun loadVerifier(context: Context): String? {
        return runCatching {
            val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(VERIFIER_KEY, null) ?: return@runCatching null
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            require(packed.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                getOrCreateKey(),
                GCMParameterSpec(128, packed.copyOfRange(0, 12))
            )
            String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun clearVerifier(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(VERIFIER_KEY)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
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
