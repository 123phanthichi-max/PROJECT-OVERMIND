package ai.overmind.app

/**
 * Platform-independent model lifecycle primitives.
 *
 * This layer deliberately does not download, upload, convert, or delete model files.
 * Those operations require explicit provider permissions and a verified transfer backend.
 */
enum class ModelEngine { LLAMA_CPP, SOURCE_FORMAT }
enum class ModelQuantization { Q4_K_M, Q5_K_M, Q8_0, NONE }

/** User's requested install format; this is configuration, not proof of installation. */
data class ModelInstallConfig(
    val engine: ModelEngine = ModelEngine.LLAMA_CPP,
    val quantization: ModelQuantization = ModelQuantization.Q4_K_M
) {
    init {
        require(engine == ModelEngine.LLAMA_CPP || quantization == ModelQuantization.NONE) {
            "Định dạng gốc không dùng cấu hình quantization GGUF."
        }
        require(engine != ModelEngine.LLAMA_CPP || quantization != ModelQuantization.NONE) {
            "llama.cpp cần chọn một mức quantization GGUF."
        }
    }

    val canRunInApp: Boolean get() = engine == ModelEngine.LLAMA_CPP
}

object ModelInstallPolicy {
    fun searchFilter(config: ModelInstallConfig): String? =
        if (config.engine == ModelEngine.LLAMA_CPP) "gguf" else null

    fun supportsRuntime(config: ModelInstallConfig): Boolean = config.canRunInApp

    fun canClaimInstalled(
        artifactVerified: Boolean,
        runtimeAvailable: Boolean,
        smokeTestPassed: Boolean
    ): Boolean = artifactVerified && runtimeAvailable && smokeTestPassed
}

/** Uses measured benchmark RAM, not model-name or download-count guesses. */
object ModelRuntimePolicy {
    fun canActivate(
        state: ModelLifecycleState,
        benchmark: ModelBenchmark?,
        availableRamMb: Long,
        safetyMarginMb: Long = 512L
    ): Boolean {
        if (state != ModelLifecycleState.VERIFIED || benchmark == null) return false
        if (availableRamMb <= 0L || safetyMarginMb < 0L) return false
        if (benchmark.peakRamMb <= 0L) return false
        return benchmark.peakRamMb <= availableRamMb - safetyMarginMb
    }
}

enum class ModelLifecycleState { DISCOVERED, DOWNLOADING, STAGED, VERIFIED, ACTIVE, RETIRED, DELETE_ELIGIBLE, DELETED, FAILED }

data class ModelArtifact(
    val repoId: String,
    val revision: String,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val engine: ModelEngine,
    val quantization: ModelQuantization,
    val state: ModelLifecycleState,
    val isPinned: Boolean = false,
    val activeAgentCount: Int = 0
) {
    init {
        require(repoId.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")))
        require(revision.isNotBlank())
        require(filename.isNotBlank() && !filename.contains(".."))
        require(sizeBytes >= 0)
        require(sha256.matches(Regex("^[a-fA-F0-9]{64}$")))
        require(activeAgentCount >= 0)
        require(engine == ModelEngine.LLAMA_CPP || quantization == ModelQuantization.NONE)
        require(engine != ModelEngine.LLAMA_CPP || filename.endsWith(".gguf", true))
    }
}

data class ModelBenchmark(
    val repoId: String,
    val tokensPerSecond: Double,
    val firstTokenLatencyMs: Long,
    val peakRamMb: Long,
    val qualityScore: Double,
    val completedAtEpochMs: Long
) {
    init {
        require(repoId.isNotBlank())
        require(tokensPerSecond >= 0.0 && tokensPerSecond.isFinite())
        require(firstTokenLatencyMs >= 0 && peakRamMb >= 0)
        require(qualityScore in 0.0..100.0)
        require(completedAtEpochMs >= 0)
    }
}

data class ModelTaskProfile(
    val task: String,
    val minimumQuality: Double = 0.0,
    val maximumFirstTokenLatencyMs: Long = Long.MAX_VALUE,
    val maximumRamMb: Long = Long.MAX_VALUE
)

object ModelLifecyclePolicy {
    /** A candidate may replace the current model only after integrity and smoke checks pass. */
    fun canPromote(state: ModelLifecycleState, checksumVerified: Boolean, smokeTestPassed: Boolean): Boolean =
        state == ModelLifecycleState.VERIFIED && checksumVerified && smokeTestPassed

    /** Never mark an active, pinned, or not-yet-replaced model for deletion. */
    fun canDelete(
        model: ModelArtifact,
        replacementVerified: Boolean,
        replacementActive: Boolean
    ): Boolean =
        replacementVerified &&
            replacementActive &&
            model.state in setOf(ModelLifecycleState.RETIRED, ModelLifecycleState.DELETE_ELIGIBLE) &&
            !model.isPinned &&
            model.activeAgentCount == 0

    fun eligibleForDeletion(
        models: List<ModelArtifact>,
        replacementByRepo: Map<String, String>
    ): List<ModelArtifact> {
        val byRepo = models.groupBy { it.repoId }
        return models.filter { old ->
            val replacementRepo = replacementByRepo[old.repoId] ?: return@filter false
            val replacement = byRepo[replacementRepo]?.firstOrNull()
                ?: models.firstOrNull { it.repoId == replacementRepo }
                ?: return@filter false
            canDelete(
                old,
                replacementVerified = replacement.state == ModelLifecycleState.VERIFIED ||
                    replacement.state == ModelLifecycleState.ACTIVE,
                replacementActive = replacement.state == ModelLifecycleState.ACTIVE
            )
        }
    }
}

object SmartModelSelector {
    /** Deterministic local ranking; it never assumes downloads/likes equal reasoning quality. */
    fun rank(benchmarks: List<ModelBenchmark>, profile: ModelTaskProfile): List<ModelBenchmark> =
        benchmarks
            .filter {
                it.qualityScore >= profile.minimumQuality &&
                    it.firstTokenLatencyMs <= profile.maximumFirstTokenLatencyMs &&
                    it.peakRamMb <= profile.maximumRamMb
            }
            .sortedWith(
                compareByDescending<ModelBenchmark> { it.qualityScore }
                    .thenBy { it.firstTokenLatencyMs }
                    .thenByDescending { it.tokensPerSecond }
                    .thenBy { it.peakRamMb }
            )
}

data class ModelTransferChunk(
    val index: Int,
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val uploaded: Boolean
) {
    init {
        require(index >= 0)
        require(filename.isNotBlank())
        require(sizeBytes >= 0)
        require(sha256.matches(Regex("^[a-fA-F0-9]{64}$")))
    }
}

data class ModelTransferManifest(
    val repoId: String,
    val revision: String,
    val totalBytes: Long,
    val chunks: List<ModelTransferChunk>
) {
    init {
        require(repoId.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")))
        require(revision.isNotBlank())
        require(totalBytes >= 0)
        require(chunks.map { it.index }.distinct().size == chunks.size)
        require(chunks.sortedBy { it.index }.map { it.index } == chunks.indices.toList())
        require(chunks.sumOf { it.sizeBytes } == totalBytes)
    }

    val uploadedBytes: Long get() = chunks.filter { it.uploaded }.sumOf { it.sizeBytes }
    val isComplete: Boolean get() = chunks.isNotEmpty() && chunks.all { it.uploaded }
    val progress: Double get() = if (totalBytes == 0L) 0.0 else uploadedBytes.toDouble() / totalBytes
}

object ModelTransferPolicy {
    /** A local chunk may be removed only after the remote upload is acknowledged and verified. */
    fun mayDeleteLocalChunk(uploadAcknowledged: Boolean, remoteChecksumMatches: Boolean): Boolean =
        uploadAcknowledged && remoteChecksumMatches

    /** Resume from the first chunk not confirmed uploaded. */
    fun nextChunk(manifest: ModelTransferManifest): ModelTransferChunk? =
        manifest.chunks.firstOrNull { !it.uploaded }
}


/** Conservative guard for a future on-device/remote quantization adapter. */
object ModelConversionPolicy {
    fun canConvert(
        sourceArtifactVerified: Boolean,
        sourceFormatSupported: Boolean,
        converterAvailable: Boolean,
        licenseAllowsConversion: Boolean,
        estimatedPeakRamBytes: Long,
        availableRamBytes: Long,
        requiredOutputBytes: Long,
        freeDiskBytes: Long,
        diskSafetyMarginBytes: Long = 512L * 1024L * 1024L
    ): Boolean {
        if (!sourceArtifactVerified || !sourceFormatSupported || !converterAvailable || !licenseAllowsConversion) return false
        if (estimatedPeakRamBytes <= 0L || availableRamBytes <= 0L || requiredOutputBytes <= 0L || freeDiskBytes < 0L) return false
        if (diskSafetyMarginBytes < 0L) return false
        val ramSafe = estimatedPeakRamBytes <= availableRamBytes
        val diskRequired = runCatching { Math.addExact(requiredOutputBytes, diskSafetyMarginBytes) }.getOrNull()
            ?: return false
        return ramSafe && freeDiskBytes >= diskRequired
    }
}
