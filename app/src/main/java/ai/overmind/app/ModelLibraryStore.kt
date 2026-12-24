package ai.overmind.app

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Local registry for completed model artifacts. A model is listed only when its
 * sidecar manifest was written after the downloader verified size and SHA-256.
 * This registry never deletes model files.
 */
data class ModelLibraryEntry(
    val repoId: String,
    val revision: String,
    val filename: String,
    val relativePath: String,
    val sizeBytes: Long,
    val sha256: String,
    val engine: ModelEngine,
    val quantization: ModelQuantization,
    val verifiedAtEpochMs: Long,
    val isPinned: Boolean
)

object ModelLibraryPolicy {
    fun canPin(entry: ModelLibraryEntry): Boolean =
        ModelFileCatalog.isValidRepoId(entry.repoId) &&
            ModelDownloadPolicy.isSha256(entry.sha256) &&
            entry.sizeBytes >= 0L

    fun canExposeAsVerified(fileExists: Boolean, manifestValid: Boolean, sizeMatches: Boolean): Boolean =
        fileExists && manifestValid && sizeMatches

    fun canDelete(isPinned: Boolean, activeAgentCount: Int, explicitlyConfirmed: Boolean): Boolean =
        explicitlyConfirmed && !isPinned && activeAgentCount == 0
}

object ModelLibraryStore {
    private const val MANIFEST_SUFFIX = ".overmind.json"

    fun registerVerified(
        context: Context,
        repoId: String,
        revision: String,
        filename: String,
        file: File,
        sizeBytes: Long,
        sha256: String
    ): ModelLibraryEntry {
        require(ModelFileCatalog.isValidRepoId(repoId))
        require(revision.isNotBlank() && revision.length <= 200)
        require(ModelDownloadPolicy.isSha256(sha256))
        require(file.isFile && file.length() == sizeBytes && sizeBytes >= 0L)
        val root = completedRoot(context)
        val canonicalFile = file.canonicalFile
        require(canonicalFile.toPath().startsWith(root.canonicalFile.toPath())) {
            "Model phải nằm trong thư mục completed của ứng dụng."
        }
        val relative = root.canonicalFile.toPath().relativize(canonicalFile.toPath()).toString()
        val config = ModelHubStore.installConfig(context)
        val entry = ModelLibraryEntry(
            repoId = repoId,
            revision = revision,
            filename = filename,
            relativePath = relative,
            sizeBytes = sizeBytes,
            sha256 = sha256.lowercase(),
            engine = config.engine,
            quantization = if (config.engine == ModelEngine.LLAMA_CPP) config.quantization else ModelQuantization.NONE,
            verifiedAtEpochMs = System.currentTimeMillis(),
            isPinned = false
        )
        writeManifest(manifestFor(canonicalFile), entry)
        return entry
    }

    fun invalidate(file: File) {
        manifestFor(file).delete()
    }

    fun list(context: Context): List<ModelLibraryEntry> {
        val root = completedRoot(context)
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile && it.name.endsWith(MANIFEST_SUFFIX) }
            .mapNotNull { manifest ->
                runCatching {
                    val json = JSONObject(manifest.readText())
                    val relative = json.getString("relativePath")
                    val modelFile = File(root, relative).canonicalFile
                    require(modelFile.toPath().startsWith(root.canonicalFile.toPath()))
                    val size = json.getLong("sizeBytes")
                    val sha = json.getString("sha256")
                    val valid = ModelLibraryPolicy.canExposeAsVerified(
                        fileExists = modelFile.isFile,
                        manifestValid = ModelDownloadPolicy.isSha256(sha) &&
                            ModelFileCatalog.isValidRepoId(json.getString("repoId")),
                        sizeMatches = modelFile.isFile && modelFile.length() == size
                    )
                    if (!valid) return@runCatching null
                    ModelLibraryEntry(
                        repoId = json.getString("repoId"),
                        revision = json.getString("revision"),
                        filename = json.getString("filename"),
                        relativePath = relative,
                        sizeBytes = size,
                        sha256 = sha,
                        engine = ModelEngine.valueOf(json.getString("engine")),
                        quantization = ModelQuantization.valueOf(json.getString("quantization")),
                        verifiedAtEpochMs = json.getLong("verifiedAtEpochMs"),
                        isPinned = json.optBoolean("isPinned", false)
                    )
                }.getOrNull()
            }
            .sortedByDescending { it.verifiedAtEpochMs }
            .toList()
    }

    fun setPinned(context: Context, relativePath: String, pinned: Boolean): Boolean {
        val root = completedRoot(context).canonicalFile
        val modelFile = File(root, relativePath).canonicalFile
        if (!modelFile.toPath().startsWith(root.toPath()) || !modelFile.isFile) return false
        val manifest = manifestFor(modelFile)
        if (!manifest.isFile) return false
        return runCatching {
            val json = JSONObject(manifest.readText())
            val entry = jsonToEntry(json).copy(isPinned = pinned)
            writeManifest(manifest, entry)
            true
        }.getOrDefault(false)
    }

    private fun jsonToEntry(json: JSONObject) = ModelLibraryEntry(
        repoId = json.getString("repoId"),
        revision = json.getString("revision"),
        filename = json.getString("filename"),
        relativePath = json.getString("relativePath"),
        sizeBytes = json.getLong("sizeBytes"),
        sha256 = json.getString("sha256"),
        engine = ModelEngine.valueOf(json.getString("engine")),
        quantization = ModelQuantization.valueOf(json.getString("quantization")),
        verifiedAtEpochMs = json.getLong("verifiedAtEpochMs"),
        isPinned = json.optBoolean("isPinned", false)
    )

    private fun writeManifest(file: File, entry: ModelLibraryEntry) {
        file.parentFile?.mkdirs()
        val json = JSONObject()
            .put("schemaVersion", 1)
            .put("repoId", entry.repoId)
            .put("revision", entry.revision)
            .put("filename", entry.filename)
            .put("relativePath", entry.relativePath)
            .put("sizeBytes", entry.sizeBytes)
            .put("sha256", entry.sha256)
            .put("engine", entry.engine.name)
            .put("quantization", entry.quantization.name)
            .put("verifiedAtEpochMs", entry.verifiedAtEpochMs)
            .put("isPinned", entry.isPinned)
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.toString())
        temp.renameTo(file).also { renamed ->
            if (!renamed) {
                temp.delete()
                error("Không thể lưu metadata Model Library.")
            }
        }
    }

    private fun manifestFor(modelFile: File): File = File(modelFile.parentFile, modelFile.name + MANIFEST_SUFFIX)

    private fun completedRoot(context: Context): File =
        File(context.filesDir, "models/completed")
}
