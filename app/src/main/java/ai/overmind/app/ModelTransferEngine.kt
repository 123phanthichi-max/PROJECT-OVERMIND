package ai.overmind.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.UUID

enum class InstaBoxStagingChunkState { PENDING, INSTA_BOX_ACKNOWLEDGED }

data class InstaBoxStagingChunk(
    val index: Int, val offset: Long, val length: Long, val sha256: String,
    val remotePath: String, val state: InstaBoxStagingChunkState = InstaBoxStagingChunkState.PENDING
)

data class InstaBoxStagingManifest(
    val transferId: String, val sourceName: String, val totalBytes: Long,
    val wholeSha256: String, val chunkSizeBytes: Long, val chunks: List<InstaBoxStagingChunk>,
    val createdAtEpochMs: Long, val completedAtEpochMs: Long? = null
) {
    val acknowledgedBytes: Long get() = chunks.filter {
        it.state == InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED
    }.sumOf { it.length }
    val isStagedOnInstaBox: Boolean get() =
        chunks.isNotEmpty() && chunks.all { it.state == InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED }
}

/** Resumable chunk staging. The original source file is never deleted by this engine. */
object InstaBoxStagingEngine {
    const val DEFAULT_CHUNK_SIZE_BYTES = 256L * 1024L * 1024L
    private const val MAX_CHUNK_SIZE_BYTES = 1024L * 1024L * 1024L
    private const val MANIFEST_DIR = "model-transfers"

    fun createManifest(
        context: Context, source: File, chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
    ): InstaBoxStagingManifest {
        require(source.isFile && source.canRead()) { "File nguồn không tồn tại hoặc không đọc được." }
        require(source.length() > 0L) { "File nguồn đang rỗng." }
        require(chunkSizeBytes in (1L * 1024L)..MAX_CHUNK_SIZE_BYTES) {
            "Kích thước chunk phải từ 1 KiB đến 1 GiB."
        }
        val id = UUID.randomUUID().toString()
        val total = source.length()
        val whole = MessageDigest.getInstance("SHA-256")
        val chunks = mutableListOf<InstaBoxStagingChunk>()
        FileInputStream(source).use { input ->
            val buffer = ByteArray(1024 * 1024)
            var offset = 0L
            var index = 0
            while (offset < total) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("Manifest creation interrupted.")
                val length = minOf(chunkSizeBytes, total - offset)
                val digest = MessageDigest.getInstance("SHA-256")
                var remaining = length
                while (remaining > 0L) {
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    require(count > 0) { "File nguồn bị cắt khi tạo manifest." }
                    digest.update(buffer, 0, count)
                    whole.update(buffer, 0, count)
                    remaining -= count.toLong()
                }
                val sha = digest.digest().toHex()
                val remote = ".overmind-transfers/$id/chunks/${index.toString().padStart(6, '0')}.bin"
                chunks += InstaBoxStagingChunk(index, offset, length, sha, remote)
                offset += length
                index++
            }
        }
        val manifest = InstaBoxStagingManifest(
            id, source.name, total, whole.digest().toHex(), chunkSizeBytes,
            chunks, System.currentTimeMillis()
        )
        save(context, manifest)
        return manifest
    }

    suspend fun uploadPendingChunks(
        context: Context, source: File, transferId: String,
        onProgress: suspend (InstaBoxStagingManifest) -> Unit = {}
    ): InstaBoxStagingManifest = withContext(Dispatchers.IO) {
        var manifest = load(context, transferId)
        require(source.isFile && source.length() == manifest.totalBytes) {
            "File nguồn không còn khớp kích thước trong manifest."
        }
        require(sha256File(source).equals(manifest.wholeSha256, ignoreCase = true)) {
            "File nguồn đã thay đổi sau khi tạo manifest."
        }
        for (chunk in manifest.chunks) {
            currentCoroutineContext().ensureActive()
            if (chunk.state == InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED) continue
            val receipt = InstaBoxClient.uploadBinarySegment(
                context, source, chunk.offset, chunk.length, chunk.remotePath, chunk.sha256
            )
            require(receipt.sizeBytes == chunk.length && receipt.sha256.equals(chunk.sha256, true)) {
                "Chunk ${chunk.index} chưa được máy chủ xác nhận đầy đủ."
            }
            manifest = manifest.copy(
                chunks = manifest.chunks.map {
                    if (it.index == chunk.index) it.copy(state = InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED) else it
                },
                completedAtEpochMs = null
            )
            save(context, manifest)
            onProgress(manifest)
        }
        if (manifest.isStagedOnInstaBox) {
            manifest = manifest.copy(completedAtEpochMs = System.currentTimeMillis())
            save(context, manifest)
            onProgress(manifest)
        }
        manifest
    }

    fun load(context: Context, transferId: String): InstaBoxStagingManifest {
        require(transferId.matches(Regex("^[0-9a-fA-F-]{36}$"))) { "Transfer ID không hợp lệ." }
        val file = manifestFile(context, transferId)
        require(file.isFile) { "Không tìm thấy manifest transfer." }
        val json = JSONObject(file.readText())
        require(json.optInt("schemaVersion") == 1) { "Phiên bản manifest không được hỗ trợ." }
        val array = json.getJSONArray("chunks")
        val chunks = (0 until array.length()).map { i ->
            val item = array.getJSONObject(i)
            InstaBoxStagingChunk(
                item.getInt("index"), item.getLong("offset"), item.getLong("length"),
                item.getString("sha256"), item.getString("remotePath"),
                InstaBoxStagingChunkState.valueOf(item.getString("state"))
            )
        }
        val manifest = InstaBoxStagingManifest(
            json.getString("transferId"), json.getString("sourceName"), json.getLong("totalBytes"),
            json.getString("wholeSha256"), json.getLong("chunkSizeBytes"), chunks,
            json.getLong("createdAtEpochMs"),
            json.optLong("completedAtEpochMs", -1L).takeIf { it >= 0L }
        )
        require(manifest.transferId == transferId && validateManifest(manifest)) {
            "Manifest bị lỗi hoặc không nhất quán."
        }
        return manifest
    }

    private fun save(context: Context, manifest: InstaBoxStagingManifest) {
        require(validateManifest(manifest)) { "Không thể lưu manifest không hợp lệ." }
        val array = JSONArray()
        manifest.chunks.forEach { c ->
            array.put(JSONObject().put("index", c.index).put("offset", c.offset)
                .put("length", c.length).put("sha256", c.sha256)
                .put("remotePath", c.remotePath).put("state", c.state.name))
        }
        val json = JSONObject().put("schemaVersion", 1).put("transferId", manifest.transferId)
            .put("sourceName", manifest.sourceName).put("totalBytes", manifest.totalBytes)
            .put("wholeSha256", manifest.wholeSha256).put("chunkSizeBytes", manifest.chunkSizeBytes)
            .put("createdAtEpochMs", manifest.createdAtEpochMs)
            .put("completedAtEpochMs", manifest.completedAtEpochMs ?: JSONObject.NULL)
            .put("chunks", array)
        val file = manifestFile(context, manifest.transferId)
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.toString())
        check(temp.renameTo(file)) { "Không thể lưu manifest transfer." }
    }

    internal fun validateManifest(m: InstaBoxStagingManifest): Boolean {
        if (!m.transferId.matches(Regex("^[0-9a-fA-F-]{36}$"))) return false
        if (m.sourceName.isBlank() || m.sourceName.contains('/') || m.sourceName.contains('\\')) return false
        if (m.totalBytes <= 0L || m.chunkSizeBytes !in (1L * 1024L)..MAX_CHUNK_SIZE_BYTES) return false
        if (!m.wholeSha256.matches(Regex("^[a-fA-F0-9]{64}$")) || m.chunks.isEmpty()) return false
        var expectedOffset = 0L
        m.chunks.forEachIndexed { index, c ->
            val expectedPath = ".overmind-transfers/${m.transferId}/chunks/${index.toString().padStart(6, '0')}.bin"
            if (c.index != index || c.offset != expectedOffset || c.length <= 0L ||
                c.length > m.chunkSizeBytes || !c.sha256.matches(Regex("^[a-fA-F0-9]{64}$")) ||
                c.remotePath != expectedPath
            ) return false
            expectedOffset += c.length
        }
        return expectedOffset == m.totalBytes &&
            m.chunks.dropLast(1).all { it.length == m.chunkSizeBytes }
    }

    internal fun verificationPayload(manifest: InstaBoxStagingManifest): String {
        require(validateManifest(manifest)) { "Manifest không hợp lệ để xác minh từ xa." }
        fun quote(value: String): String = "\"" + value
            .replace("\\\\", "\\\\\\\\")
            .replace("\"", "\\\\\"")
            .replace("\n", "\\\\n")
            .replace("\r", "\\\\r")
            .replace("\t", "\\\\t") + "\""
        val chunks = manifest.chunks.joinToString(",") { chunk ->
            """{"path":${quote(chunk.remotePath)},"length":${chunk.length},"sha256":${quote(chunk.sha256)}}"""
        }
        return """{"transferId":${quote(manifest.transferId)},"totalBytes":${manifest.totalBytes},"wholeSha256":${quote(manifest.wholeSha256)},"chunks":[${chunks}]}"""
    }

    private fun manifestFile(context: Context, id: String) =
        File(File(context.filesDir, MANIFEST_DIR), "$id.json")

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
