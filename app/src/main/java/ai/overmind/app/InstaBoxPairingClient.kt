package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class InstaBoxPairingSetup(val code: String, val command: String, val expiresAt: Long)
data class InstaBoxPairingStatus(val claimed: Boolean, val online: Boolean, val lastSeenAt: Long?, val expiresAt: Long?)

object InstaBoxPairingStore {
    private const val PREFS = "overmind_instabox_pairing"
    private const val KEY_CODE = "pair_code"
    private const val KEY_TOKEN = "app_token"
    private const val KEY_ALIAS = "overmind_pairing_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun code(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CODE, "") ?: ""

    fun isPaired(context: Context): Boolean = runCatching { loadToken(context) != null }.getOrDefault(false)

    fun save(context: Context, code: String, token: String) {
        require(code.matches(Regex("^[A-HJ-NP-Z2-9]{12}$")))
        require(token.matches(Regex("^[a-f0-9]{64}$")))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CODE, code)
            .putString(KEY_TOKEN, Base64.encodeToString(packed, Base64.NO_WRAP))
            .commit()) { "Không thể lưu token ghép đôi." }
    }

    fun loadToken(context: Context): String? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > 12) { "Token ghép đôi bị hỏng." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, packed.copyOfRange(0, 12)))
        return String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_CODE).remove(KEY_TOKEN).commit()
        runCatching {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEY_ALIAS)
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
}

internal object InstaBoxPairingClient {
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val BRIDGE_SOURCE = "https://raw.githubusercontent.com/123phanthichi-max/PROJECT-OVERMIND/61d1184a4e2b4a65c495a1a5822ab1d9ccf4d84a/infra/instabox-worker/bridge.py"

    suspend fun createPairing(context: Context, rawRelayUrl: String): InstaBoxPairingSetup =
        withContext(Dispatchers.IO) {
            val relay = RoomRelayStore.validateBaseUrl(rawRelayUrl)
            val oldCode = InstaBoxPairingStore.code(context)
            val oldToken = runCatching { InstaBoxPairingStore.loadToken(context) }.getOrNull()
            val oldRelay = runCatching { RoomRelayStore.validateBaseUrl(RoomRelayStore.baseUrl(context)) }.getOrNull()
            if (oldCode.isNotBlank() && oldToken != null && oldRelay != null) {
                runCatching {
                    request(oldRelay, "POST", "/machines/$oldCode/disconnect", oldToken, JSONObject())
                }
            }
            val response = request(relay, "POST", "/pairings", null, null)
            val code = response.optString("pairingCode")
            val token = response.optString("appToken")
            require(code.matches(Regex("^[A-HJ-NP-Z2-9]{12}$"))) { "Relay trả mã ghép đôi không hợp lệ." }
            require(token.matches(Regex("^[a-f0-9]{64}$"))) { "Relay không trả app token hợp lệ." }
            InstaBoxPairingStore.save(context, code, token)
            RoomRelayStore.saveBaseUrl(context, relay)
            val command = "python3 -c \"import urllib.request; exec(urllib.request.urlopen('$BRIDGE_SOURCE').read())\" -- --relay $relay --pair $code"
            InstaBoxPairingSetup(code, command, response.optLong("expiresAt"))
        }

    suspend fun status(context: Context): InstaBoxPairingStatus = withContext(Dispatchers.IO) {
        val code = InstaBoxPairingStore.code(context)
        require(code.isNotBlank()) { "Chưa tạo mã ghép đôi." }
        val response = request(
            RoomRelayStore.validateBaseUrl(RoomRelayStore.baseUrl(context)),
            "GET", "/machines/$code/status", InstaBoxPairingStore.loadToken(context)
        )
        InstaBoxPairingStatus(
            claimed = response.optBoolean("claimed", false),
            online = response.optBoolean("online", false),
            lastSeenAt = if (response.isNull("lastSeenAt")) null else response.optLong("lastSeenAt"),
            expiresAt = if (response.isNull("expiresAt")) null else response.optLong("expiresAt")
        )
    }

    suspend fun disconnect(context: Context) = withContext(Dispatchers.IO) {
        val code = InstaBoxPairingStore.code(context)
        val token = InstaBoxPairingStore.loadToken(context)
        if (code.isNotBlank() && token != null) {
            runCatching {
                request(RoomRelayStore.validateBaseUrl(RoomRelayStore.baseUrl(context)),
                    "POST", "/machines/$code/disconnect", token, JSONObject())
            }
        }
        InstaBoxPairingStore.clear(context)
    }

    suspend fun execute(
        context: Context,
        argv: List<String>,
        cwd: String,
        timeoutSeconds: Int,
        stdin: String?,
        maxOutputChars: Int
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val safeArgv = InstaBoxClient.validateArgv(argv)
            val safeCwd = InstaBoxClient.normalizeWorkspaceCwd(cwd)
            require(timeoutSeconds in 1..600)
            require(stdin == null || (stdin.length <= 65536 && !stdin.contains('\u0000')))
            val code = InstaBoxPairingStore.code(context)
            val token = InstaBoxPairingStore.loadToken(context) ?: error("Chưa ghép đôi InstaBox. Hãy tạo mã trong thẻ kết nối và chạy lệnh bridge ở Terminal.")
            val relay = RoomRelayStore.validateBaseUrl(RoomRelayStore.baseUrl(context))
            val queued = request(relay, "POST", "/machines/$code/commands", token,
                JSONObject().put("argv", JSONArray(safeArgv)).put("cwd", safeCwd)
                    .put("timeout", timeoutSeconds).apply { if (stdin != null) put("stdin", stdin) })
            val commandId = queued.optString("commandId")
            require(commandId.matches(Regex("^[a-f0-9]{24}$"))) { "Relay không trả command ID hợp lệ." }
            val deadline = System.currentTimeMillis() + (timeoutSeconds + 35L) * 1000L
            while (System.currentTimeMillis() < deadline) {
                val result = request(relay, "GET", "/machines/$code/commands/$commandId", token)
                if (!result.optBoolean("pending", false)) {
                    val payload = result.optJSONObject("result")
                        ?: error(result.optString("error", "Không nhận được kết quả từ bridge."))
                    val stdout = payload.optString("stdout").take(maxOutputChars)
                    val stderr = payload.optString("stderr").take(maxOutputChars)
                    val exitCode = payload.optInt("exitCode", -1)
                    val timedOut = payload.optBoolean("timedOut", false)
                    val output = buildString {
                        append("exit_code=$exitCode")
                        if (timedOut) append(" · timed_out=true")
                        if (stdout.isNotBlank()) append("\nSTDOUT:\n").append(stdout)
                        if (stderr.isNotBlank()) append("\nSTDERR:\n").append(stderr)
                        if (stdout.isBlank() && stderr.isBlank()) append("\nKhông có output.")
                    }
                    return@withContext InstaBoxToolOutput(exitCode == 0 && !timedOut, output)
                }
                delay(900)
            }
            InstaBoxToolOutput(false, "Hết thời gian chờ bridge. Kiểm tra tab InstaBox Terminal còn chạy không.")
        } catch (error: Exception) {
            InstaBoxToolOutput(false, error.message ?: "Lỗi kết nối bridge.")
        }
    }

    private fun request(
        relay: String,
        method: String,
        path: String,
        token: String?,
        body: JSONObject? = null
    ): JSONObject {
        val connection = (URL(relay + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10000
            readTimeout = 20000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/InstaBoxPairing")
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer, 0, minOf(buffer.size, MAX_RESPONSE_BYTES - total + 1))
                    if (count < 0) break
                    total += count
                    require(total <= MAX_RESPONSE_BYTES) { "Relay response vượt giới hạn." }
                    out.write(buffer, 0, count)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            }.orEmpty()
            require(code in 200..299) {
                val detail = runCatching { JSONObject(text).optString("error") }.getOrDefault("")
                "Relay HTTP $code: ${detail.ifBlank { text.take(300) }}"
            }
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}
