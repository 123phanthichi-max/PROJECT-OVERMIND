package ai.overmind.app

import org.junit.Assert.*
import org.junit.Test

class ModelLifecycleTest {
    private val hash = "a".repeat(64)

    private fun artifact(
        repo: String,
        state: ModelLifecycleState,
        pinned: Boolean = false,
        active: Int = 0
    ) = ModelArtifact(
        repoId = repo,
        revision = "main",
        filename = "model.gguf",
        sizeBytes = 100,
        sha256 = hash,
        engine = ModelEngine.LLAMA_CPP,
        quantization = ModelQuantization.Q4_K_M,
        state = state,
        isPinned = pinned,
        activeAgentCount = active
    )

    @Test fun promotionRequiresVerifiedChecksumAndSmokeTest() {
        assertTrue(ModelLifecyclePolicy.canPromote(ModelLifecycleState.VERIFIED, true, true))
        assertFalse(ModelLifecyclePolicy.canPromote(ModelLifecycleState.VERIFIED, false, true))
        assertFalse(ModelLifecyclePolicy.canPromote(ModelLifecycleState.STAGED, true, true))
    }

    @Test fun deletionProtectsPinnedAndInUseModels() {
        assertTrue(ModelLifecyclePolicy.canDelete(artifact("old/model", ModelLifecycleState.RETIRED), true, true))
        assertFalse(ModelLifecyclePolicy.canDelete(artifact("old/model", ModelLifecycleState.RETIRED, pinned = true), true, true))
        assertFalse(ModelLifecyclePolicy.canDelete(artifact("old/model", ModelLifecycleState.RETIRED, active = 1), true, true))
        assertFalse(ModelLifecyclePolicy.canDelete(artifact("old/model", ModelLifecycleState.RETIRED), false, true))
        assertFalse(ModelLifecyclePolicy.canDelete(artifact("old/model", ModelLifecycleState.RETIRED), true, false))
    }

    @Test fun selectorUsesMeasuredQualityAndConstraints() {
        val slow = ModelBenchmark("org/slow", 30.0, 900, 3000, 92.0, 1)
        val fast = ModelBenchmark("org/fast", 55.0, 300, 2500, 88.0, 1)
        val tooLarge = ModelBenchmark("org/large", 70.0, 200, 9000, 99.0, 1)
        val ranked = SmartModelSelector.rank(
            listOf(slow, fast, tooLarge),
            ModelTaskProfile("reasoning", minimumQuality = 85.0, maximumRamMb = 4000)
        )
        assertEquals(listOf("org/slow", "org/fast"), ranked.map { it.repoId })
    }

    @Test fun transferResumesAtFirstUnuploadedChunk() {
        val manifest = ModelTransferManifest(
            "org/model", "main", 300,
            listOf(
                ModelTransferChunk(0, "part-0", 100, hash, true),
                ModelTransferChunk(1, "part-1", 100, hash, false),
                ModelTransferChunk(2, "part-2", 100, hash, false)
            )
        )
        assertEquals(100L, manifest.uploadedBytes)
        assertEquals(1, manifest.nextChunkIndex())
        assertFalse(manifest.isComplete)
    }

    @Test fun localChunkDeletionRequiresRemoteVerification() {
        assertTrue(ModelTransferPolicy.mayDeleteLocalChunk(true, true))
        assertFalse(ModelTransferPolicy.mayDeleteLocalChunk(true, false))
        assertFalse(ModelTransferPolicy.mayDeleteLocalChunk(false, true))
    }

    private fun ModelTransferManifest.nextChunkIndex(): Int? =
        ModelTransferPolicy.nextChunk(this)?.index
}
