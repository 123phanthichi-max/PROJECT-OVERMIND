package ai.overmind.app

/** Metadata for one file listed by the Hugging Face model repository API. */
data class HubModelFile(
    val path: String,
    val sizeBytes: Long?,
    val sha256: String? = null
) {
    init {
        require(path.isNotBlank() && !path.startsWith("/") && !path.split("/").contains(".."))
        require(sizeBytes == null || sizeBytes >= 0L)
        require(sha256 == null || sha256.matches(Regex("^[a-fA-F0-9]{64}$")))
    }
}

object ModelFileCatalog {
    private val sourceWeightExtensions = setOf("gguf", "safetensors", "bin", "pt", "pth", "onnx")

    fun compatible(files: List<HubModelFile>, config: ModelInstallConfig): List<HubModelFile> {
        val candidates = files.filter { file ->
            val lower = file.path.lowercase()
            val extension = lower.substringAfterLast('.', "")
            if (config.engine == ModelEngine.LLAMA_CPP) {
                extension == "gguf" && lower.contains(config.quantization.name.lowercase())
            } else {
                extension in sourceWeightExtensions
            }
        }
        return candidates.sortedWith(
            compareBy<HubModelFile> { it.sizeBytes ?: Long.MAX_VALUE }
                .thenBy { it.path.lowercase() }
        )
    }

    fun recommended(files: List<HubModelFile>, config: ModelInstallConfig): HubModelFile? =
        compatible(files, config).firstOrNull()

    fun isValidRepoId(repoId: String): Boolean {
        // Hugging Face IDs have exactly two non-empty path segments. Requiring
        // an alphanumeric first character prevents "." / ".." traversal segments.
        if (repoId.length > 193 || repoId != repoId.trim()) return false
        return repoId.matches(Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,95}/[A-Za-z0-9][A-Za-z0-9_.-]{0,95}$"))
    }
}
