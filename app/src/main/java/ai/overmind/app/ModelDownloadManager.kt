package ai.overmind.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

data class ModelDownloadProgress(val downloadedBytes: Long, val totalBytes: Long?) {
    val fraction: Double? get() = totalBytes?.takeIf { it > 0L }?.let {
        (downloadedBytes.toDouble() / it).coerceIn(0.0, 1.0)
    }
}

data class ModelDownloadResult(
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val resumedFromBytes: Long
)

/** Resumable HF downloader. Partial files remain staged until size and SHA-256 verify. */
object ModelDownloadManager {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000
    private const val BUFFER_SIZE = 256 * 1024
    private const val MAX_REDIRECTS = 5

    suspend fun download(
        context: Context,
        repoId: String,
        revision: String,
        filename: String,
        expectedSizeBytes: Long?,
        expectedSha256: String,
        onProgress: suspend (ModelDownloadProgress) -> Unit = {}
    ): ModelDownloadResult = withContext(Dispatchers.IO) {
        require(ModelFileCatalog.isValidRepoId(repoId)) { "Model ID không hợp lệ." }
        require(revision.isNotBlank() && revision.length <= 200 && !revision.contains("..")) {
            "Revision không hợp lệ."
        }
        require(expectedSizeBytes == null || expectedSizeBytes >= 0L)
        require(ModelDownloadPolicy.isSha256(expectedSha256)) {
            "Thiếu SHA-256 hợp lệ từ Hugging Face."
        }
        val segments = filename.split('/')
        require(filename.isNotBlank() && segments.all {
            it.isNotBlank() && it != "." && it != ".." && !it.contains('\\') &&
                it.none { ch -> ch.code < 32 }
        }) { "Tên file chứa đường dẫn không an toàn." }

        val repoFolder = repoId.replace('/', '_').replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val stagingRoot = File(context.filesDir, "models/staging/$repoFolder").canonicalFile
        val completedRoot = File(context.filesDir, "models/completed/$repoFolder").canonicalFile
        val relative = segments.joinToString(File.separator)
        val partial = File(stagingRoot, "$relative.part").canonicalFile
        val completed = File(completedRoot, relative).canonicalFile
        require(partial.toPath().startsWith(stagingRoot.toPath()))
        require(completed.toPath().startsWith(completedRoot.toPath()))
        partial.parentFile?.mkdirs()
        completed.parentFile?.mkdirs()

        val existing = if (partial.isFile) partial.length() else 0L
        val url = URL("https://huggingface.co/$repoId/resolve/${encodePath(revision)}/${encodePath(filename)}?download=true")
        val connection = openFollowingRedirects(url, existing, context)
        try {
            val code = connection.responseCode
            require(code == 200 || code == 206) {
                "Hugging Face/CDN trả về HTTP $code khi tải model."
            }
            val append = ModelDownloadPolicy.shouldAppend(existing, code)
            if (code == 206) {
                val range = connection.getHeaderField("Content-Range").orEmpty()
                require(range.startsWith("bytes $existing-")) {
                    "Máy chủ trả về dải byte không khớp vị trí tiếp tục tải."
                }
            }
            val resumedFrom = if (append) existing else 0L
            val responseLength = connection.getHeaderFieldLong("Content-Length", -1L)
                .takeIf { it >= 0L }
            val total = expectedSizeBytes ?: responseLength?.let { it + resumedFrom }
            if (!append && partial.exists()) partial.delete()

            connection.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var received = resumedFrom
                    onProgress(ModelDownloadProgress(received, total))
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        currentCoroutineContext().ensureActive()
                        output.write(buffer, 0, count)
                        received += count
                        onProgress(ModelDownloadProgress(received, total))
                        if (expectedSizeBytes != null) require(received <= expectedSizeBytes) {
                            "File tải về lớn hơn kích thước metadata."
                        }
                    }
                    output.fd.sync()
                }
            }

            val actualSize = partial.length()
            val sizeMatches = expectedSizeBytes == null || actualSize == expectedSizeBytes
            require(sizeMatches) {
                "Kích thước không khớp: nhận $actualSize byte, cần $expectedSizeBytes byte."
            }
            val actualSha = sha256(partial)
            val checksumMatches = actualSha.equals(expectedSha256, ignoreCase = true)
            require(ModelDownloadPolicy.mayMarkComplete(sizeMatches, checksumMatches)) {
                "SHA-256 không khớp. File vẫn được giữ trong staging."
            }
            if (completed.exists()) {
                val existingSha = sha256(completed)
                require(ModelDownloadPolicy.mayReuseExisting(existingSha, actualSha)) {
                    "Đã có model cùng đường dẫn nhưng nội dung khác. File cũ được giữ nguyên; hãy chọn revision hoặc tên file khác."
                }
                partial.delete()
                ModelLibraryStore.registerVerified(
                    context = context,
                    repoId = repoId,
                    revision = revision,
                    filename = filename,
                    file = completed,
                    sizeBytes = actualSize,
                    sha256 = actualSha
                )
                return@withContext ModelDownloadResult(completed, actualSize, actualSha, resumedFrom)
            }
            check(partial.renameTo(completed)) {
                "Không thể chuyển file đã xác minh sang thư mục hoàn tất."
            }
            ModelLibraryStore.registerVerified(
                context = context,
                repoId = repoId,
                revision = revision,
                filename = filename,
                file = completed,
                sizeBytes = actualSize,
                sha256 = actualSha
            )
            ModelDownloadResult(completed, actualSize, actualSha, resumedFrom)
        } finally {
            connection.disconnect()
        }
    }

    private fun openFollowingRedirects(start: URL, offset: Long, context: Context): HttpURLConnection {
        var current = start
        repeat(MAX_REDIRECTS + 1) { hop ->
            require(current.protocol == "https" && isTrustedHost(current.host)) {
                "Từ chối URL tải không thuộc HTTPS/Hugging Face."
            }
            val connection = (current.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/octet-stream")
                setRequestProperty("User-Agent", "PROJECT-OVERMIND/ModelDownloadManager")
                if (offset > 0L) setRequestProperty("Range", "bytes=$offset-")
                if (current.host.equals("huggingface.co", true)) {
                    HuggingFaceAuth.authorizationHeader(context)?.let {
                        setRequestProperty("Authorization", it)
                    }
                }
            }
            val code = connection.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                require(!location.isNullOrBlank() && hop < MAX_REDIRECTS)
                current = URL(current, location)
            } else return connection
        }
        error("Quá nhiều lần chuyển hướng tải file.")
    }

    private fun isTrustedHost(host: String): Boolean {
        val value = host.lowercase()
        return value == "huggingface.co" || value.endsWith(".huggingface.co") ||
            value == "hf.co" || value.endsWith(".hf.co") ||
            value == "xethub.hf.co" || value.endsWith(".xethub.hf.co")
    }

    private fun encodePath(value: String): String =
        value.split('/').joinToString("/") {
            URLEncoder.encode(it, "UTF-8").replace("+", "%20")
        }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(BUFFER_SIZE).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

object ModelDownloadPolicy {
    fun isSha256(value: String): Boolean = value.matches(Regex("^[a-fA-F0-9]{64}$"))
    fun shouldAppend(existingBytes: Long, httpStatus: Int): Boolean =
        existingBytes > 0L && httpStatus == 206
    fun mayMarkComplete(sizeMatches: Boolean, checksumMatches: Boolean): Boolean =
        sizeMatches && checksumMatches
    fun mayReuseExisting(existingSha256: String, verifiedSha256: String): Boolean =
        isSha256(existingSha256) && isSha256(verifiedSha256) &&
            existingSha256.equals(verifiedSha256, ignoreCase = true)
}
