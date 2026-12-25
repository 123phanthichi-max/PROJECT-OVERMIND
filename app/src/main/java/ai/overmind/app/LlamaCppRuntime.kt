package ai.overmind.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class LocalLlamaLoadResult(
    val model: ModelLibraryEntry,
    val message: String,
    val availableRamMb: Long
)

/** In-process, single-model llama.cpp JNI runtime for verified GGUF files. */
object LlamaCppRuntime {
    @Volatile private var loadedRelativePath: String? = null
    @Volatile private var loadedModelId: String? = null
    @Volatile private var nativeLoadError: String? = null

    init {
        runCatching { System.loadLibrary("overmind_llama") }
            .onFailure { nativeLoadError = it.message ?: "Không nạp được thư viện JNI." }
    }

    fun isAvailable(): Boolean = nativeLoadError == null

    private external fun nativeVersion(): String
    private external fun nativeLoadModel(path: String, contextSize: Int, threads: Int): String
    private external fun nativeGenerate(prompt: String, maxTokens: Int): String
    private external fun nativeRelease()

    fun version(): String {
        check(isAvailable()) { nativeLoadError ?: "llama.cpp chưa sẵn sàng." }
        return nativeVersion()
    }

    suspend fun load(
        context: Context,
        entry: ModelLibraryEntry,
        contextSize: Int = 2048,
        threads: Int = 2
    ): LocalLlamaLoadResult = withContext(Dispatchers.IO) {
        check(isAvailable()) { nativeLoadError ?: "llama.cpp chưa sẵn sàng." }
        require(entry.engine == ModelEngine.LLAMA_CPP && entry.filename.endsWith(".gguf", true)) {
            "Runtime llama.cpp chỉ nhận file GGUF."
        }
        require(ModelDownloadPolicy.isSha256(entry.sha256) && entry.sizeBytes > 0L) {
            "Metadata xác minh model không hợp lệ."
        }
        val root = File(context.filesDir, "models/completed").canonicalFile
        val file = File(root, entry.relativePath).canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file.isFile && file.length() == entry.sizeBytes) {
            "File model không còn khớp thư viện đã xác minh."
        }
        require(sha256(file).equals(entry.sha256, ignoreCase = true)) {
            "SHA-256 model không khớp. Từ chối nạp model."
        }
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val memoryInfo = android.app.ActivityManager.MemoryInfo()
        manager.getMemoryInfo(memoryInfo)
        val availableMb = memoryInfo.availMem / (1024L * 1024L)
        require(LlamaCppRuntimePolicy.canLoad(file.length(), memoryInfo.availMem)) {
            "Model khoảng ${file.length() / (1024L * 1024L)} MB nhưng RAM trống chỉ ${availableMb} MB. Hãy chọn GGUF nhỏ hơn."
        }
        val message = nativeLoadModel(
            file.absolutePath,
            LlamaCppRuntimePolicy.contextSize(contextSize),
            LlamaCppRuntimePolicy.threadCount(threads)
        )
        loadedRelativePath = entry.relativePath
        loadedModelId = entry.repoId
        LocalLlamaLoadResult(entry, message, availableMb)
    }

    suspend fun generate(prompt: String, maxTokens: Int = 128): String = withContext(Dispatchers.IO) {
        check(isAvailable()) { nativeLoadError ?: "llama.cpp chưa sẵn sàng." }
        require(loadedRelativePath != null) { "Chưa nạp model llama.cpp." }
        require(prompt.isNotBlank() && prompt.length <= 24_000) { "Prompt trống hoặc quá dài." }
        nativeGenerate(prompt, LlamaCppRuntimePolicy.generationLimit(maxTokens))
    }

    fun loadedModel(): String? = loadedModelId

    suspend fun chat(systemPrompt: String?, history: List<Pair<String, String>>): String {
        val prompt = buildString {
            if (!systemPrompt.isNullOrBlank()) {
                append("SYSTEM INSTRUCTIONS:\n")
                append(systemPrompt.take(2400))
                append("\n\n")
            }
            history.takeLast(6).forEach { (role, content) ->
                append(if (role.equals("assistant", true)) "ASSISTANT" else "USER")
                append(":\n")
                append(content.takeLast(1200))
                append("\n\n")
            }
            append("ASSISTANT:")
        }.take(9000)
        return generate(prompt, 384)
    }

    fun unload() {
        if (!isAvailable()) return
        nativeRelease()
        loadedRelativePath = null
        loadedModelId = null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1024 * 1024).use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
