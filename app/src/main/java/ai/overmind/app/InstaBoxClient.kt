package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Paths
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class InstaBoxToolOutput(
    val success: Boolean,
    val summary: String
)

object InstaBoxConfigStore {
    private const val PREFS = "overmind_instabox"
    private const val KEY_MACHINE = "machine_id"
    private const val KEY_API = "api_key"
    private const val KEY_ALIAS = "overmind_instabox_aes_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private val machinePattern = Regex("^m_[a-zA-Z0-9]+$")

    fun machineId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MACHINE, "") ?: ""

    fun hasApiKey(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(KEY_API)

    fun save(context: Context, machineId: String, apiKey: String = "") {
        val normalizedId = machineId.trim()
        require(machinePattern.matches(normalizedId)) { "Machine ID InstaBox không hợp lệ." }
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MACHINE, normalizedId)
        if (apiKey.isNotBlank()) {
            require(apiKey.trim().startsWith("ibk_")) { "API key InstaBox phải có định dạng ibk_..." }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val encrypted = cipher.doFinal(apiKey.trim().toByteArray(Charsets.UTF_8))
            editor.putString(KEY_API, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP))
        }
        check(editor.commit()) { "Không thể lưu cấu hình InstaBox." }
    }

    fun loadApiKey(context: Context): String? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_API, null) ?: return null
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > 12) { "Dữ liệu API key InstaBox không hợp lệ." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateSecretKey(),
            GCMParameterSpec(128, packed.copyOfRange(0, 12))
        )
        return String(cipher.doFinal(packed.copyOfRange(12, packed.size)), Charsets.UTF_8)
    }

    fun clearApiKey(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_API).apply()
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

internal object InstaBoxClient {
    private const val API_BASE = "https://api.instabox.sh"
    const val WORKSPACE_ROOT = "/data/home/project"
    private const val MAX_OUTPUT_CHARS = 48 * 1024
    private const val MAX_API_RESPONSE_BYTES = 3 * 1024 * 1024
    private const val MAX_FILE_BYTES = 32 * 1024
    private const val MAX_LIST_ENTRIES = 100
    private val allowedExecutables = setOf(
        "pwd", "ls", "find", "cat", "head", "tail", "grep", "git",
        "python3", "python", "node", "npm", "gradle", "java",
        "cmake", "ninja", "make", "pytest", "pip", "pip3",
        "uname", "df", "free", "du", "mkdir", "cp", "mv", "touch",
        "sed", "awk", "tar"
    )
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .readTimeout(610, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    internal fun validateArgv(argv: List<String>): List<String> {
        require(argv.isNotEmpty() && argv.size <= 32) { "argv phải có từ 1 đến 32 phần tử." }
        require(argv.all { it.isNotEmpty() && it.length <= 4096 && !it.contains('\u0000') }) {
            "Đối số lệnh trống, quá dài hoặc chứa ký tự NUL."
        }
        val executable = argv.first().substringAfterLast('/')
        require(executable in allowedExecutables) { "Lệnh '$executable' chưa nằm trong danh sách cho phép." }
        if (executable in setOf("sh", "bash", "zsh", "fish", "busybox")) {
            error("Không cho phép shell trung gian; hãy gửi argv trực tiếp.")
        }
        if (executable == "git") {
            val gitArgs = argv.drop(1)
            require(gitArgs.none {
                it == "-c" || it.startsWith("-c") || it == "-C" ||
                    it == "--config-env" || it.startsWith("--git-dir") ||
                    it.startsWith("--work-tree") || it.startsWith("--exec-path") ||
                    it == "--ext-diff" || it == "--textconv"
            }) { "Git config, custom executable và đường dẫn repo bên ngoài bị chặn." }
            val subcommand = gitArgs.firstOrNull { !it.startsWith("-") }?.lowercase()
            require(subcommand in setOf(
                "status", "diff", "log", "show", "branch", "rev-parse", "ls-files",
                "add", "commit", "checkout", "switch", "restore", "grep", "blame", "tag"
            )) { "Git subcommand này chưa được cho phép." }
        }
        return argv
    }

    private fun validateWorkspaceFilePath(raw: String): String {
        require(raw.isNotBlank() && raw.length <= 1024 && !raw.contains('\u0000')) {
            "Đường dẫn tệp không hợp lệ."
        }
        return raw
    }

    internal fun normalizeWorkspaceCwd(raw: String): String {
        require(raw.isNotBlank() && raw.length <= 1024) { "Thư mục làm việc không hợp lệ." }
        val requested = if (raw.startsWith("/")) raw else "$WORKSPACE_ROOT/$raw"
        val normalized = Paths.get(requested).normalize().toString()
        require(normalized == WORKSPACE_ROOT || normalized.startsWith("$WORKSPACE_ROOT/")) {
            "Terminal chỉ được làm việc trong $WORKSPACE_ROOT."
        }
        return normalized
    }

    suspend fun testConnection(context: Context): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val machine = getMachine(context)
            val state = machine.optString("state", "unknown")
            val name = machine.optString("name", "InstaBox machine")
            "Kết nối InstaBox thành công · $name · trạng thái: $state · ID: ${machine.optString("id", InstaBoxConfigStore.machineId(context))}"
        }
    }

    suspend fun machineStatus(context: Context): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val machine = getMachine(context)
            val id = machine.optString("id", InstaBoxConfigStore.machineId(context))
            val name = machine.optString("name", "unnamed")
            val state = machine.optString("state", "unknown")
            val spec = machine.optJSONObject("spec")
            val cpu = spec?.optInt("vcpus", 0) ?: 0
            val memory = spec?.optInt("mem_mib", 0) ?: 0
            InstaBoxToolOutput(
                success = true,
                summary = "Machine $name ($id) · state=$state · ready=${machine.optBoolean("ready", false)}" +
                    (if (cpu > 0) " · CPU=$cpu vCPU" else "") +
                    (if (memory > 0) " · RAM=${memory / 1024.0} GiB" else "")
            )
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    suspend fun execute(
        context: Context,
        argv: List<String>,
        cwd: String = WORKSPACE_ROOT,
        timeoutSeconds: Int = 60
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val safeArgv = validateArgv(argv)
            val safeCwd = normalizeWorkspaceCwd(cwd)
            require(timeoutSeconds in 1..600) { "Timeout phải nằm trong khoảng 1-600 giây." }
            val body = JSONObject()
                .put("argv", JSONArray(safeArgv))
                .put("cwd", safeCwd)
                .put("timeout", timeoutSeconds)
            val response = request(
                context,
                "POST",
                "/v1/machines/${machineId(context)}/exec",
                body,
                timeoutSeconds + 20
            )
            val stdout = response.optString("stdout").take(MAX_OUTPUT_CHARS)
            val stderr = response.optString("stderr").take(MAX_OUTPUT_CHARS)
            val exitCode = response.optInt("exit_code", -1)
            val timedOut = response.optBoolean("timed_out", false)
            val truncated = response.optBoolean("truncated", false)
            val output = buildString {
                append("exit_code=$exitCode")
                if (timedOut) append(" · timed_out=true")
                if (truncated) append(" · output_truncated=true")
                if (stdout.isNotBlank()) append("\nSTDOUT:\n").append(stdout)
                if (stderr.isNotBlank()) append("\nSTDERR:\n").append(stderr)
                if (stdout.isBlank() && stderr.isBlank()) append("\nKhông có output.")
            }
            InstaBoxToolOutput(exitCode == 0 && !timedOut && !truncated, output)
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    suspend fun listFiles(context: Context, relativePath: String = "."): InstaBoxToolOutput {
        val safePath = validateWorkspaceFilePath(relativePath)
        val script = """
            import json, os, pathlib
            root = pathlib.Path('/data/home/project').resolve()
            target = (root / __import__('sys').argv[1]).resolve()
            target.relative_to(root)
            if not target.is_dir(): raise SystemExit('not_a_directory')
            rows = []
            for base, dirs, files in os.walk(target):
                depth = len(pathlib.Path(base).relative_to(target).parts)
                if depth >= 4: dirs[:] = []
                dirs[:] = [d for d in dirs if d not in {'.git','.venv','node_modules','.gradle','__pycache__'}]
                for name in files:
                    p = pathlib.Path(base) / name
                    try:
                        rel = p.relative_to(root).as_posix()
                        rows.append({'path': rel, 'bytes': p.stat().st_size})
                    except OSError: pass
                    if len(rows) >= $MAX_LIST_ENTRIES: break
                if len(rows) >= $MAX_LIST_ENTRIES: break
            print(json.dumps({'files': rows, 'truncated': len(rows) >= $MAX_LIST_ENTRIES}, ensure_ascii=False))
        """.trimIndent()
        return runInternalPython(context, script, listOf(safePath))
    }

    suspend fun readFile(context: Context, relativePath: String): InstaBoxToolOutput {
        val safePath = validateWorkspaceFilePath(relativePath)
        val script = """
            import hashlib, json, pathlib, sys
            root = pathlib.Path('/data/home/project').resolve()
            p = (root / sys.argv[1]).resolve()
            p.relative_to(root)
            if not p.is_file(): raise SystemExit('not_a_file')
            data = p.read_bytes()
            if len(data) > $MAX_FILE_BYTES: raise SystemExit('file_too_large')
            text = data.decode('utf-8')
            print(json.dumps({'path': p.relative_to(root).as_posix(), 'sha256': hashlib.sha256(data).hexdigest(), 'content': text}, ensure_ascii=False))
        """.trimIndent()
        return runInternalPython(context, script, listOf(safePath))
    }

    suspend fun writeFile(
        context: Context,
        relativePath: String,
        content: String,
        expectedSha256: String
    ): InstaBoxToolOutput {
        val safePath = validateWorkspaceFilePath(relativePath)
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "Tệp vượt giới hạn 32 KiB." }
        require(expectedSha256 == "NEW" || expectedSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) {
            "expected_sha256 phải là NEW hoặc SHA-256 của bản đã đọc."
        }
        val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val script = """
            import base64, hashlib, json, os, pathlib, sys, tempfile
            root = pathlib.Path('/data/home/project').resolve()
            p = (root / sys.argv[1]).resolve()
            p.relative_to(root)
            expected = sys.argv[3]
            if p.exists():
                if not p.is_file(): raise SystemExit('not_a_file')
                old = p.read_bytes()
                actual = hashlib.sha256(old).hexdigest()
                if expected == 'NEW' or actual.lower() != expected.lower(): raise SystemExit('file_changed: read again before writing')
            elif expected != 'NEW':
                raise SystemExit('file_missing: expected existing file')
            data = base64.b64decode(sys.argv[2], validate=True)
            if len(data) > $MAX_FILE_BYTES: raise SystemExit('file_too_large')
            p.parent.mkdir(parents=True, exist_ok=True)
            fd, tmp = tempfile.mkstemp(prefix='.overmind-', dir=str(p.parent))
            try:
                with os.fdopen(fd, 'wb') as f: f.write(data)
                os.replace(tmp, p)
            finally:
                if os.path.exists(tmp): os.unlink(tmp)
            print(json.dumps({'path': p.relative_to(root).as_posix(), 'sha256': hashlib.sha256(data).hexdigest(), 'bytes': len(data)}))
        """.trimIndent()
        return runInternalPython(context, script, listOf(safePath, encoded, expectedSha256))
    }

    private suspend fun runInternalPython(
        context: Context,
        script: String,
        arguments: List<String>
    ): InstaBoxToolOutput {
        val result = execute(
            context,
            listOf("python3", "-c", script) + arguments,
            WORKSPACE_ROOT,
            60
        )
        if (!result.success) return result
        return result.copy(summary = result.summary.substringAfter("STDOUT:\n", result.summary))
    }

    private fun getMachine(context: Context): JSONObject =
        request(context, "GET", "/v1/machines/${machineId(context)}", null, 30)

    private fun machineId(context: Context): String {
        val id = InstaBoxConfigStore.machineId(context).trim()
        require(Regex("^m_[a-zA-Z0-9]+$").matches(id)) { "Machine ID InstaBox không hợp lệ." }
        return id
    }

    private fun readLimited(stream: InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        val output = ByteArrayOutputStream()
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

    private fun request(
        context: Context,
        method: String,
        path: String,
        jsonBody: JSONObject?,
        timeoutSeconds: Int
    ): JSONObject {
        val apiKey = InstaBoxConfigStore.loadApiKey(context)
            ?: error("Chưa lưu InstaBox API key trong API Settings.")
        val requestBody = jsonBody?.toString()?.toRequestBody(jsonMediaType)
        val builder = Request.Builder()
            .url(API_BASE + path)
            .header("X-API-Key", apiKey)
            .header("Accept", "application/json")
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(requestBody ?: "{}".toRequestBody(jsonMediaType))
            else -> error("HTTP method không được hỗ trợ.")
        }
        val client = http.newBuilder()
            .callTimeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            .build()
        client.newCall(builder.build()).execute().use { response ->
            val body = readLimited(response.body?.byteStream(), MAX_API_RESPONSE_BYTES)
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(body).optString("message") }.getOrDefault("")
                error("InstaBox HTTP ${response.code}: ${detail.ifBlank { body.take(500).ifBlank { "request_failed" } }}")
            }
            return JSONObject(body)
        }
    }

    private fun safeError(error: Exception): String =
        (error.message ?: error.javaClass.simpleName).take(800)
}
