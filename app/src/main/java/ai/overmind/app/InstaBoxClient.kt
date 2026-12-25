package ai.overmind.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.BufferedSink
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Paths
import java.security.KeyStore
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class InstaBoxToolOutput(
    val success: Boolean,
    val summary: String
)

internal data class InstaBoxBrowserLink(
    val url: String,
    val expiresAt: String
)

internal data class BrowserStepInput(
    val tool: String,
    val rawArguments: String = "",
    val text: String = "",
    val key: String = "",
    val milliseconds: Int = 0
)

internal data class BrowserRunInput(
    val pid: Int,
    val windowId: Int,
    val steps: List<BrowserStepInput>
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
        "uname", "df", "free", "du", "mkdir", "cp", "mv", "touch", "instabox-computer-use",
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

    internal fun normalizeWorkspaceFilePath(raw: String): String {
        require(raw.isNotBlank() && raw.length <= 1024 && !raw.contains('\u0000')) { "Đường dẫn tệp không hợp lệ." }
        val requested = if (raw.startsWith("/")) raw else "$WORKSPACE_ROOT/$raw"
        val normalized = Paths.get(requested).normalize().toString()
        require(normalized.startsWith("$WORKSPACE_ROOT/") && normalized != WORKSPACE_ROOT) {
            "Tệp truyền chỉ được nằm trong $WORKSPACE_ROOT."
        }
        return normalized
    }

    internal data class BinaryWriteReceipt(val path: String, val sizeBytes: Long, val sha256: String)

    /** Stream one segment to the official InstaBox binary file route and verify its receipt. */
    suspend fun uploadBinarySegment(
        context: Context, source: File, offset: Long, length: Long,
        remoteRelativePath: String, expectedSha256: String
    ): BinaryWriteReceipt = withContext(Dispatchers.IO) {
        require(source.isFile && source.canRead()) { "Không đọc được file nguồn." }
        require(offset >= 0L && length > 0L && offset <= source.length() - length) { "Khoảng byte chunk nằm ngoài file nguồn." }
        require(length <= 5L * 1024L * 1024L * 1024L) { "Chunk vượt giới hạn 5 GiB của InstaBox." }
        require(expectedSha256.matches(Regex("^[a-fA-F0-9]{64}$"))) { "SHA-256 chunk không hợp lệ." }
        val remotePath = normalizeWorkspaceFilePath(remoteRelativePath)
        val localSha = sha256Segment(source, offset, length)
        require(localSha.equals(expectedSha256, ignoreCase = true)) { "Chunk nguồn đã thay đổi, không khớp manifest." }
        val apiKey = InstaBoxConfigStore.loadApiKey(context) ?: error("Chưa lưu InstaBox API key trong API Settings.")
        val job = currentCoroutineContext()[Job]
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                FileInputStream(source).use { input ->
                    input.channel.position(offset)
                    val buffer = ByteArray(256 * 1024)
                    var remaining = length
                    while (remaining > 0L) {
                        if (job?.isActive == false) throw IOException("Đã hủy truyền chunk.")
                        val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (count < 0) throw IOException("File nguồn bị cắt giữa lúc truyền.")
                        sink.write(buffer, 0, count)
                        remaining -= count.toLong()
                    }
                }
            }
        }
        val url = (API_BASE + "/v1/machines/${machineId(context)}/files").toHttpUrl()
            .newBuilder().addQueryParameter("path", remotePath).build()
        val request = Request.Builder().url(url).header("X-API-Key", apiKey)
            .header("Accept", "application/json").put(body).build()
        val client = http.newBuilder().callTimeout(600, TimeUnit.SECONDS).build()
        client.newCall(request).execute().use { response ->
            val raw = readLimited(response.body?.byteStream(), MAX_API_RESPONSE_BYTES)
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(raw).optString("message").ifBlank { JSONObject(raw).optString("error") } }.getOrDefault("")
                error("InstaBox HTTP ${response.code}: ${detail.ifBlank { raw.take(400).ifBlank { "upload_failed" } }}")
            }
            val json = JSONObject(raw)
            val size = json.optLong("size", -1L)
            val sha = json.optString("sha256").lowercase()
            require(size == length && sha == expectedSha256.lowercase()) {
                "InstaBox xác nhận chunk không khớp size/SHA-256; chưa thể đánh dấu hoàn tất."
            }
            BinaryWriteReceipt(json.optString("path", remotePath), size, sha)
        }
    }

    /**
     * Verify every staged chunk and the reconstructed whole-file digest in place.
     * The VM streams the chunks through SHA-256; it never creates a second full-size copy.
     */
    suspend fun verifyStagedTransfer(
        context: Context,
        manifest: InstaBoxStagingManifest
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val payload = InstaBoxStagingEngine.verificationPayload(manifest)
            require(payload.toByteArray(Charsets.UTF_8).size <= 64 * 1024) {
                "Manifest xác minh vượt giới hạn stdin an toàn."
            }
            val script = """
                import hashlib, json, pathlib, sys
                root = pathlib.Path('/data/home/project').resolve()
                data = json.load(sys.stdin)
                transfer_id = data['transferId']
                expected_total = int(data['totalBytes'])
                expected_whole = data['wholeSha256'].lower()
                chunks = data['chunks']
                if not chunks:
                    raise SystemExit('empty_manifest')
                whole = hashlib.sha256()
                total = 0
                for index, chunk in enumerate(chunks):
                    expected_path = f'.overmind-transfers/{transfer_id}/chunks/{index:06d}.bin'
                    if chunk.get('path') != expected_path:
                        raise SystemExit('unsafe_chunk_path')
                    candidate = root / expected_path
                    if candidate.is_symlink():
                        raise SystemExit('symlink_chunk_rejected')
                    path = candidate.resolve(strict=True)
                    path.relative_to(root)
                    if not path.is_file():
                        raise SystemExit('chunk_not_a_file')
                    expected_size = int(chunk['length'])
                    if path.stat().st_size != expected_size:
                        raise SystemExit(f'chunk_size_mismatch:{index}')
                    digest = hashlib.sha256()
                    size = 0
                    with path.open('rb') as stream:
                        while True:
                            block = stream.read(1024 * 1024)
                            if not block:
                                break
                            digest.update(block)
                            whole.update(block)
                            size += len(block)
                    if size != expected_size or digest.hexdigest() != chunk['sha256'].lower():
                        raise SystemExit(f'chunk_checksum_mismatch:{index}')
                    total += size
                actual_whole = whole.hexdigest()
                if total != expected_total or actual_whole != expected_whole:
                    raise SystemExit('whole_file_checksum_mismatch')
                print(json.dumps({
                    'verified': True,
                    'transferId': transfer_id,
                    'size': total,
                    'sha256': actual_whole,
                    'chunks': len(chunks)
                }))
            """.trimIndent()
            val result = execute(
                context,
                listOf("python3", "-c", script),
                WORKSPACE_ROOT,
                timeoutSeconds = 600,
                stdin = payload
            )
            if (!result.success) return@withContext result
            val raw = result.summary.substringAfter("STDOUT:\n", "").trim()
            val receipt = JSONObject(raw)
            val verified = receipt.optBoolean("verified") &&
                receipt.optString("transferId") == manifest.transferId &&
                receipt.optLong("size", -1L) == manifest.totalBytes &&
                receipt.optString("sha256").equals(manifest.wholeSha256, true) &&
                receipt.optInt("chunks", -1) == manifest.chunks.size
            if (!verified) {
                InstaBoxToolOutput(false, "InstaBox không xác minh được toàn bộ file theo manifest.")
            } else {
                InstaBoxToolOutput(
                    true,
                    "Đã xác minh " + manifest.chunks.size + " chunk trên InstaBox · " +
                        manifest.totalBytes + " bytes · SHA-256 " + manifest.wholeSha256
                )
            }
        } catch (error: Exception) {
            InstaBoxToolOutput(false, error.message ?: "Không thể xác minh dữ liệu staging.")
        }
    }

    private fun sha256Segment(file: File, offset: Long, length: Long): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            input.channel.position(offset)
            val buffer = ByteArray(1024 * 1024)
            var remaining = length
            while (remaining > 0L) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                require(count > 0) { "File nguồn bị cắt khi tính checksum." }
                digest.update(buffer, 0, count)
                remaining -= count.toLong()
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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
        timeoutSeconds: Int = 60,
        stdin: String? = null,
        maxOutputChars: Int = MAX_OUTPUT_CHARS
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val safeArgv = validateArgv(argv)
            val safeCwd = normalizeWorkspaceCwd(cwd)
            require(timeoutSeconds in 1..600) { "Timeout phải nằm trong khoảng 1-600 giây." }
            require(stdin == null || (stdin.length <= 64 * 1024 && !stdin.contains('\u0000'))) {
                "stdin vượt giới hạn 64 KiB hoặc chứa ký tự NUL."
            }
            require(maxOutputChars in MAX_OUTPUT_CHARS..(2 * 1024 * 1024)) {
                "Giới hạn output không hợp lệ."
            }
            val body = JSONObject()
                .put("argv", JSONArray(safeArgv))
                .put("cwd", safeCwd)
                .put("timeout", timeoutSeconds)
            if (stdin != null) body.put("stdin", stdin)
            val response = request(
                context,
                "POST",
                "/v1/machines/${machineId(context)}/exec",
                body,
                timeoutSeconds + 20
            )
            val stdout = response.optString("stdout").take(maxOutputChars)
            val stderr = response.optString("stderr").take(maxOutputChars)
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

    internal fun validateBrowserUrl(raw: String): String {
        val value = raw.trim()
        require(value.length in 1..2048 && !value.contains('\u0000')) { "URL trình duyệt không hợp lệ." }
        val uri = runCatching { java.net.URI(value) }.getOrElse { error("URL trình duyệt không hợp lệ.") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "http" || scheme == "https") { "Chỉ cho phép URL HTTP hoặc HTTPS." }
        require(!uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            "URL phải có hostname hợp lệ và không được nhúng thông tin đăng nhập."
        }
        val host = uri.host.lowercase().removeSuffix(".")
        require(host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local")) {
            "Không cho phép truy cập localhost hoặc hostname nội bộ."
        }
        val isNumericAddress = Regex("^(?:[0-9.]+|0x[0-9a-f]+)$", RegexOption.IGNORE_CASE).matches(host)
        require(!isNumericAddress) { "Phiên bản này chỉ cho phép hostname công khai, không nhận IP literal." }
        require(!host.startsWith("[") && !host.contains(":")) {
            "Không cho phép địa chỉ IPv6 trực tiếp trong phiên bản này."
        }
        return uri.toASCIIString()
    }

    internal fun validateComputerUseTool(name: String): String {
        val safe = name.trim()
        require(safe in setOf("list_windows", "run_steps")) {
            "Computer-use tool '$safe' chưa được cho phép."
        }
        return safe
    }

    internal fun validateBrowserRunInput(input: BrowserRunInput) {
        require(input.pid > 0 && input.windowId > 0) {
            "run_steps cần pid và window_id hợp lệ từ lần quan sát gần nhất."
        }
        require(input.steps.size in 1..12) { "Mỗi lượt chỉ được thực hiện 1-12 bước trình duyệt." }
        val allowedSteps = setOf(
            "click", "click_element", "type_text", "press_key", "scroll",
            "move_mouse", "drag", "wait", "get_accessibility_tree", "get_window_state"
        )
        val riskyAction = Regex(
            "\\b(login|log\\s*in|sign\\s*up|password|passwd|secret|otp|captcha|pay|payment|buy|purchase|checkout|submit|send|post|delete|remove|transfer|vote|review|follow|subscribe)\\b"
        )
        for (step in input.steps) {
            require(step.tool in allowedSteps) { "Browser step '${step.tool}' chưa được cho phép." }
            if (step.tool in setOf("click", "click_element", "type_text")) {
                require(!riskyAction.containsMatchIn(step.rawArguments.lowercase())) {
                    "Hành động có thể đăng nhập, gửi dữ liệu, giao dịch hoặc tạo tương tác bị chặn; hãy xin xác nhận và xử lý thủ công."
                }
            }
            when (step.tool) {
                "type_text" -> {
                    require(step.text.length <= 2000) { "Mỗi lần nhập văn bản tối đa 2000 ký tự." }
                    val lower = step.text.trim().lowercase()
                    require(!Regex("^(chrome|file|javascript|data|about):").containsMatchIn(lower)) {
                        "Không cho phép scheme đặc quyền qua bàn phím."
                    }
                    val embeddedUrls = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(step.text)
                    embeddedUrls.forEach { match ->
                        val candidate = match.value.trimEnd('.', ',', ';', ')', ']', '}')
                        runCatching { validateBrowserUrl(candidate) }.getOrElse {
                            throw IllegalArgumentException("Không cho phép điều hướng tới URL nội bộ hoặc IP literal qua bàn phím.")
                        }
                    }
                }
                "wait" -> require(step.milliseconds in 0..5000) {
                    "Chờ trình duyệt tối đa 5 giây mỗi bước."
                }
                "press_key" -> {
                    val normalizedKey = step.key.lowercase().replace(" ", "").replace("control", "ctrl")
                    require(normalizedKey !in setOf("alt+f4", "ctrl+w", "ctrl+shift+w", "ctrl+alt+delete", "super+q")) {
                        "Phím tắt đóng cửa sổ hoặc phiên làm việc bị chặn."
                    }
                }
            }
        }
    }

    internal fun validateRunSteps(args: JSONObject): JSONObject {
        val steps = args.optJSONArray("steps") ?: error("run_steps cần mảng steps.")
        val inputSteps = (0 until steps.length()).map { index ->
            val step = steps.optJSONObject(index) ?: error("Bước trình duyệt không hợp lệ.")
            val stepArgs = step.optJSONObject("args") ?: JSONObject()
            val rawKey = stepArgs.opt("key")
            val key = if (rawKey is JSONArray) {
                (0 until rawKey.length()).joinToString("+") { rawKey.optString(it) }
            } else rawKey?.toString().orEmpty()
            BrowserStepInput(
                tool = step.optString("tool"),
                rawArguments = stepArgs.toString(),
                text = stepArgs.optString("text"),
                key = key,
                milliseconds = stepArgs.optInt("milliseconds", 0)
            )
        }
        validateBrowserRunInput(
            BrowserRunInput(
                pid = args.optInt("pid", -1),
                windowId = args.optInt("window_id", -1),
                steps = inputSteps
            )
        )
        val safe = JSONObject(args.toString())
        safe.put("observe", JSONObject().put("include_screenshot", true))
        return safe
    }

    private suspend fun ensureMachineRunning(context: Context) {
        val deadline = System.currentTimeMillis() + 120_000
        var machine = getMachine(context)
        var wakeRequested = false
        while (true) {
            when (val state = machine.optString("state")) {
                "running" -> return
                "suspended" -> {
                    if (!wakeRequested) {
                        request(context, "POST", "/v1/machines/${machineId(context)}/resume", JSONObject(), 90)
                        wakeRequested = true
                    }
                }
                "stopped" -> {
                    if (!wakeRequested) {
                        request(context, "POST", "/v1/machines/${machineId(context)}/start", JSONObject(), 90)
                        wakeRequested = true
                    }
                }
                "starting", "resuming", "suspending", "stopping", "creating" -> Unit
                else -> error("Không thể mở browser khi InstaBox machine ở trạng thái '$state'.")
            }
            if (System.currentTimeMillis() >= deadline) error("VM không trở lại trạng thái running trong 120 giây.")
            delay(2_000)
            machine = getMachine(context)
        }
    }

    suspend fun browserStart(context: Context): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            ensureMachineRunning(context)
            val path = "/v1/machines/${machineId(context)}/desktop"
            var state = request(context, "POST", path, JSONObject()
                .put("action", "start").put("width", 1280).put("height", 800), 90)
            if (!state.optBoolean("installed", false)) {
                if (!state.optBoolean("installing", false)) {
                    state = request(context, "POST", path, JSONObject().put("action", "install"), 90)
                }
                val deadline = System.currentTimeMillis() + 120_000
                while (!state.optBoolean("installed", false)) {
                    if (state.optBoolean("failed", false)) {
                        error("Không thể cài desktop InstaBox: ${state.optString("log").take(400)}")
                    }
                    if (System.currentTimeMillis() >= deadline) error("Cài desktop quá thời hạn 120 giây.")
                    delay(2_000)
                    state = request(context, "POST", path, JSONObject().put("action", "status"), 30)
                }
                state = request(context, "POST", path, JSONObject()
                    .put("action", "start").put("width", 1280).put("height", 800), 90)
            }
            check(state.optBoolean("running", false)) { "Desktop đã cài nhưng chưa khởi động." }
            val browser = launchChromium(context, "about:blank", onlyIfMissing = true)
            check(browser.success) { browser.summary }
            InstaBoxToolOutput(true, "Desktop và Chromium đang chạy · 1280×800 · profile riêng của OVERMIND.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    private suspend fun launchChromium(
        context: Context,
        url: String,
        onlyIfMissing: Boolean
    ): InstaBoxToolOutput {
        val script = """
            import os, pathlib, shutil, subprocess, sys
            os.environ["DISPLAY"] = ":1"
            url = sys.argv[1]
            only_if_missing = sys.argv[2] == "1"
            profile = "/data/home/.overmind-browser-profile"
            if only_if_missing:
                for entry in pathlib.Path("/proc").iterdir():
                    if not entry.name.isdigit():
                        continue
                    try:
                        command = (entry / "cmdline").read_bytes().decode("utf-8", "replace")
                        comm = (entry / "comm").read_text(encoding="utf-8").strip().lower()
                    except (OSError, UnicodeError):
                        continue
                    if profile in command and any(name in comm for name in ("chromium", "chrome")):
                        print("Chromium profile OVERMIND đã chạy.")
                        raise SystemExit(0)
            candidates = ("chromium", "chromium-browser", "google-chrome", "google-chrome-stable")
            binary = next((shutil.which(name) for name in candidates if shutil.which(name)), None)
            if not binary:
                raise SystemExit("Không tìm thấy Chromium/Chrome trong template InstaBox.")
            subprocess.Popen(
                [binary, "--no-first-run", "--no-default-browser-check", "--disable-sync",
                 "--disable-extensions", "--password-store=basic",
                 "--user-data-dir=" + profile, url],
                stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL, start_new_session=True
            )
            print("Đã gửi yêu cầu mở Chromium trong profile cô lập của OVERMIND.")
        """.trimIndent()
        return runInternalPython(context, script, listOf(url, if (onlyIfMissing) "1" else "0"))
    }

    suspend fun browserOpen(context: Context, rawUrl: String): InstaBoxToolOutput {
        val url = validateBrowserUrl(rawUrl)
        val started = browserStart(context)
        if (!started.success) return started
        return launchChromium(context, url, onlyIfMissing = false)
    }

    suspend fun createBrowserViewLink(context: Context): Result<InstaBoxBrowserLink> = withContext(Dispatchers.IO) {
        try {
            val started = browserStart(context)
            check(started.success) { started.summary }
            val response = request(
                context,
                "POST",
                "/v1/machines/${machineId(context)}/desktop/stream",
                JSONObject().put("viewOnly", true).put("ttlSeconds", 600),
                30
            )
            val url = response.optString("url")
            require(url.startsWith("https://")) { "InstaBox không trả về liên kết desktop HTTPS hợp lệ." }
            Result.success(InstaBoxBrowserLink(url, response.optString("expiresAt")))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun computerUseRequest(
        context: Context,
        method: String,
        params: JSONObject? = null,
        timeoutSeconds: Int = 90
    ): JSONObject {
        val messages = listOf(
            JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "initialize")
                .put("params", JSONObject()
                    .put("protocolVersion", "2025-06-18")
                    .put("capabilities", JSONObject())
                    .put("clientInfo", JSONObject().put("name", "overmind-android").put("version", "1"))),
            JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"),
            JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", method).apply {
                if (params != null) put("params", params)
            }
        )
        val stdin = messages.joinToString("\n") { it.toString() } + "\n"
        val execution = execute(
            context,
            listOf("instabox-computer-use", "mcp"),
            WORKSPACE_ROOT,
            timeoutSeconds,
            stdin,
            2 * 1024 * 1024
        )
        if (!execution.success) error(execution.summary.takeLast(800))
        val stdout = execution.summary.substringAfter("STDOUT:\n", "")
        val response = stdout.lineSequence().mapNotNull { line ->
            runCatching { JSONObject(line) }.getOrNull()
        }.firstOrNull { it.optInt("id", -1) == 2 }
            ?: error("Computer-use server không trả lời JSON-RPC hợp lệ.")
        val errorObject = response.optJSONObject("error")
        if (errorObject != null) error("Computer-use: ${errorObject.optString("message").take(500)}")
        return response.optJSONObject("result") ?: error("Computer-use không có result.")
    }

    suspend fun browserTools(context: Context): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val result = computerUseRequest(context, "tools/list")
            val tools = result.optJSONArray("tools") ?: JSONArray()
            val allowed = setOf("list_windows", "run_steps")
            val visible = (0 until tools.length()).mapNotNull { tools.optJSONObject(it) }
                .filter { it.optString("name") in allowed }
            val summary = buildString {
                append("Computer-use tools được OVERMIND cho phép: ")
                append(visible.joinToString("; ") { tool ->
                    "${tool.optString("name")}: ${tool.optString("description").take(180)} schema=${tool.optJSONObject("inputSchema")?.toString()?.take(700).orEmpty()}"
                }.take(8000))
            }
            InstaBoxToolOutput(visible.isNotEmpty(), summary)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    private suspend fun validateBrowserWindow(
        context: Context,
        pid: Int,
        windowId: Int
    ) {
        require(pid > 0 && windowId > 0) { "Browser window cần pid và window_id hợp lệ." }
        val script = """
            import os, pathlib, subprocess, sys
            os.environ["DISPLAY"] = ":1"
            pid, window_id = int(sys.argv[1]), int(sys.argv[2])
            actual = subprocess.run(
                ["xdotool", "getwindowpid", str(window_id)],
                check=True, capture_output=True, text=True
            ).stdout.strip()
            process = pathlib.Path("/proc") / str(pid)
            comm = (process / "comm").read_text(encoding="utf-8").strip().lower()
            command = (process / "cmdline").read_bytes().decode("utf-8", "replace").replace("\x00", " ")
            if actual != str(pid):
                raise SystemExit("window_pid_mismatch")
            if not any(name in comm for name in ("chromium", "chrome")):
                raise SystemExit("Only Chromium windows may be controlled.")
            if "/data/home/.overmind-browser-profile" not in command:
                raise SystemExit("Only the isolated OVERMIND Chromium profile may be controlled.")
            print("BROWSER_WINDOW_OK")
        """.trimIndent()
        val result = runInternalPython(context, script, listOf(pid.toString(), windowId.toString()))
        check(result.success && result.summary.contains("BROWSER_WINDOW_OK")) {
            result.summary.ifBlank { "Chỉ được điều khiển cửa sổ Chromium thuộc profile cô lập của OVERMIND." }
        }
    }

    suspend fun browserCall(
        context: Context,
        rawTool: String,
        rawArguments: JSONObject
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            val tool = validateComputerUseTool(rawTool)
            val args = when (tool) {
                "run_steps" -> validateRunSteps(rawArguments).also {
                    validateBrowserWindow(context, it.optInt("pid"), it.optInt("window_id"))
                }
                "list_windows" -> JSONObject()
                else -> error("Computer-use tool bị chặn.")
            }
            val result = computerUseRequest(
                context, "tools/call",
                JSONObject().put("name", tool).put("arguments", args),
                120
            )
            val content = result.optJSONArray("content") ?: JSONArray()
            val textParts = mutableListOf<String>()
            var imageCount = 0
            var desktopObservation = ""
            for (index in 0 until content.length()) {
                val item = content.optJSONObject(index) ?: continue
                when (item.optString("type")) {
                    "text" -> textParts.add(item.optString("text").take(8000))
                    "image" -> {
                        imageCount++
                        if (desktopObservation.isBlank()) {
                            val encoded = item.optString("data")
                            val mimeType = item.optString("mimeType", "image/png")
                            if (encoded.isNotBlank() && encoded.length <= 10_000_000) {
                                val frameBytes = runCatching { Base64.decode(encoded, Base64.DEFAULT) }.getOrNull()
                                if (frameBytes != null && frameBytes.isNotEmpty() &&
                                    frameBytes.size <= RollingPerceptionBuffer.DEFAULT_MAX_FRAME_BYTES &&
                                    mimeType.startsWith("image/")
                                ) {
                                    desktopObservation = runCatching {
                                        val frameBuffer = RollingPerceptionBuffer()
                                        frameBuffer.publish(frameBytes, System.currentTimeMillis(), mimeType)
                                        val frame = frameBuffer.latestAfter(0)
                                            ?: error("Không thể đọc frame desktop vừa nhận.")
                                        OpenAiCompatibleVisionConsumer(
                                            context,
                                            InferenceRouterStore.config(context)
                                        ).consume(frame, PerceptionState.EMPTY).orEmpty()
                                    }.getOrElse {
                                        "Đã nhận screenshot nhưng chưa phân tích được bằng model vision: ${it.message ?: "endpoint chưa hỗ trợ ảnh"}"
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val summary = buildString {
                append(textParts.joinToString("\n").take(16_000))
                if (desktopObservation.isNotBlank()) {
                    append("\nDESKTOP VISION OBSERVATION:\n").append(desktopObservation.take(2000))
                } else if (imageCount > 0) {
                    append("\n[Desktop trả về ${imageCount} ảnh; chưa giải mã được frame để phân tích.]")
                }
            }.ifBlank { "Browser action đã chạy nhưng không có văn bản đầu ra." }
            InstaBoxToolOutput(!result.optBoolean("isError", false), summary)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    internal fun validateWatchBounds(durationSeconds: Int, intervalSeconds: Int) {
        require(durationSeconds in 5..180) { "Watch Loop chỉ chạy 5-180 giây mỗi lượt." }
        require(intervalSeconds in 1..5 && intervalSeconds <= durationSeconds) {
            "Chu kỳ quan sát phải từ 1-5 giây và không vượt thời lượng."
        }
    }

    suspend fun browserWatch(
        context: Context,
        durationSeconds: Int,
        intervalSeconds: Int,
        pid: Int,
        windowId: Int,
        onObservation: suspend (String) -> Unit = {}
    ): InstaBoxToolOutput = withContext(Dispatchers.IO) {
        try {
            validateWatchBounds(durationSeconds, intervalSeconds)
            val machine = getMachine(context)
            if (machine.optString("state") != "running") {
                return@withContext InstaBoxToolOutput(false, "VM không ở trạng thái running. Watch Loop không tự đánh thức VM.")
            }
            validateBrowserWindow(context, pid, windowId)
            val observations = mutableListOf<String>()
            val deadline = System.currentTimeMillis() + durationSeconds * 1000L
            val startedAt = System.currentTimeMillis()
            while (System.currentTimeMillis() < deadline) {
                val current = getMachine(context)
                if (current.optString("state") != "running") {
                    observations.add("Dừng theo dõi: VM đã rời trạng thái running.")
                    break
                }
                val cycleStarted = System.currentTimeMillis()
                val args = JSONObject()
                    .put("pid", pid)
                    .put("window_id", windowId)
                    .put("steps", JSONArray().put(
                        JSONObject().put("tool", "get_window_state").put("args", JSONObject())
                    ))
                val remainingBeforeCapture = deadline - System.currentTimeMillis()
                if (remainingBeforeCapture <= 0) break
                val captured = withTimeoutOrNull(minOf(60_000L, remainingBeforeCapture)) {
                    browserCall(context, "run_steps", args)
                } ?: break
                val elapsed = (cycleStarted - startedAt) / 1000
                val observation = "T+" + elapsed + " s · " + captured.summary.take(1800)
                observations.add(observation)
                onObservation(observation)
                if (observations.size >= 180) break
                val remaining = deadline - System.currentTimeMillis()
                val cycleElapsed = System.currentTimeMillis() - cycleStarted
                val waitMs = intervalSeconds * 1000L - cycleElapsed
                if (remaining > 0 && waitMs > 0) delay(minOf(waitMs, remaining))
            }
            InstaBoxToolOutput(
                true,
                "Desktop visual watch đã kết thúc. " + observations.size + " frame/quan sát; chu kỳ tối đa 1 FPS, không lưu ảnh thô.\n" +
                    observations.joinToString("\n")
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            InstaBoxToolOutput(false, safeError(error))
        }
    }

    internal fun validateSearchQuery(raw: String): String {
        val query = raw.trim()
        require(query.length in 1..120 && !query.contains('\u0000')) {
            "Từ khóa tìm kiếm phải dài 1-120 ký tự."
        }
        return query
    }

    suspend fun resources(context: Context): InstaBoxToolOutput {
        val script = """
            import json, os, pathlib, shutil, time
            root = pathlib.Path('/data/home/project')
            def cpu_times():
                with open('/proc/stat', 'r', encoding='utf-8') as f:
                    values = list(map(int, f.readline().split()[1:]))
                idle = values[3] + (values[4] if len(values) > 4 else 0)
                return sum(values), idle
            before = cpu_times()
            time.sleep(0.25)
            after = cpu_times()
            total_delta = max(1, after[0] - before[0])
            cpu_pct = round(100.0 * (total_delta - (after[1] - before[1])) / total_delta, 1)
            mem = {}
            with open('/proc/meminfo', 'r', encoding='utf-8') as f:
                for line in f:
                    key, value = line.split(':', 1)
                    mem[key] = int(value.strip().split()[0]) * 1024
            total_mem = mem.get('MemTotal', 0)
            available = mem.get('MemAvailable', mem.get('MemFree', 0))
            disk = shutil.disk_usage(root)
            with open('/proc/uptime', 'r', encoding='utf-8') as f:
                uptime = int(float(f.read().split()[0]))
            print(json.dumps({
                'cpu_percent': cpu_pct, 'cpu_count': os.cpu_count() or 0,
                'ram_total_bytes': total_mem, 'ram_available_bytes': available,
                'ram_used_percent': round(100.0 * (total_mem - available) / max(1, total_mem), 1),
                'disk_total_bytes': disk.total, 'disk_free_bytes': disk.free,
                'disk_used_percent': round(100.0 * (disk.total - disk.free) / max(1, disk.total), 1),
                'uptime_seconds': uptime,
                'load_average': os.getloadavg() if hasattr(os, 'getloadavg') else []
            }))
        """.trimIndent()
        return runInternalPython(context, script, emptyList())
    }

    suspend fun inspectProject(context: Context): InstaBoxToolOutput {
        val script = """
            import json, os, pathlib, subprocess
            root = pathlib.Path('/data/home/project').resolve()
            ignored = {'.git', '.venv', 'venv', 'node_modules', '.gradle', '__pycache__', 'build'}
            files = []
            total_bytes = 0
            scanned = 0
            truncated = False
            for base, dirs, names in os.walk(root):
                depth = len(pathlib.Path(base).relative_to(root).parts)
                if depth >= 5: dirs[:] = []
                dirs[:] = [d for d in dirs if d not in ignored and not d.startswith('.overmind-')]
                for name in names:
                    p = pathlib.Path(base) / name
                    try:
                        if p.is_symlink(): continue
                        size = p.stat().st_size
                    except OSError:
                        continue
                    scanned += 1
                    total_bytes += size
                    files.append((size, p.relative_to(root).as_posix()))
                    if scanned >= 3000:
                        truncated = True
                        break
                if truncated: break
            files.sort(reverse=True)
            try:
                git = subprocess.run(
                    ['git', '-C', str(root), 'status', '--short', '--branch'],
                    capture_output=True, text=True, timeout=5, check=False
                )
                git_status = (git.stdout or git.stderr).strip()[:4000]
                git_available = git.returncode == 0
            except Exception as e:
                git_status, git_available = str(e)[:300], False
            print(json.dumps({
                'root': str(root), 'file_count_scanned': scanned,
                'total_bytes_scanned': total_bytes, 'scan_truncated': truncated,
                'largest_files': [{'path': p, 'bytes': size} for size, p in files[:8]],
                'git_available': git_available, 'git_status': git_status
            }, ensure_ascii=False))
        """.trimIndent()
        return runInternalPython(context, script, emptyList())
    }

    suspend fun searchFiles(context: Context, rawQuery: String): InstaBoxToolOutput {
        val query = validateSearchQuery(rawQuery)
        val script = """
            import json, os, pathlib, sys
            root = pathlib.Path('/data/home/project').resolve()
            query = sys.argv[1].casefold()
            ignored = {'.git', '.venv', 'venv', 'node_modules', '.gradle', '__pycache__', 'build'}
            sensitive_names = {'.env', '.env.local', '.env.production', 'id_rsa', 'id_ed25519', 'credentials.json'}
            sensitive_suffixes = {'.pem', '.key', '.p12', '.pfx'}
            results = []
            scanned = 0
            bytes_scanned = 0
            truncated = False
            for base, dirs, names in os.walk(root):
                depth = len(pathlib.Path(base).relative_to(root).parts)
                if depth >= 5: dirs[:] = []
                dirs[:] = [d for d in dirs if d not in ignored and not d.startswith('.overmind-')]
                for name in names:
                    scanned += 1
                    if scanned > 500:
                        truncated = True
                        break
                    p = pathlib.Path(base) / name
                    try:
                        if p.is_symlink(): continue
                        rel = p.relative_to(root).as_posix()
                        if name.lower() in sensitive_names or p.suffix.lower() in sensitive_suffixes:
                            continue
                        if query in name.casefold():
                            results.append({'path': rel, 'match': 'filename'})
                        size = p.stat().st_size
                        if size > 128 * 1024 or bytes_scanned + size > 8 * 1024 * 1024:
                            continue
                        data = p.read_bytes()
                        bytes_scanned += len(data)
                        if b'\x00' in data: continue
                        text = data.decode('utf-8')
                        for line_no, line in enumerate(text.splitlines(), 1):
                            if query in line.casefold():
                                results.append({'path': rel, 'line': line_no, 'text': line.strip()[:180]})
                                if len(results) >= 30: break
                    except (OSError, UnicodeError):
                        continue
                    if len(results) >= 30 or bytes_scanned >= 8 * 1024 * 1024:
                        truncated = True
                        break
                if truncated: break
            print(json.dumps({
                'query': sys.argv[1], 'results': results[:30],
                'files_scanned': scanned, 'bytes_scanned': bytes_scanned,
                'truncated': truncated
            }, ensure_ascii=False))
        """.trimIndent()
        return runInternalPython(context, script, listOf(query))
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
        if (method == "POST" && !path.endsWith("/exec")) {
            builder.header("Idempotency-Key", UUID.randomUUID().toString())
        }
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
