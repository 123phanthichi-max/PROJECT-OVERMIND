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

    @Test fun fileCatalogMatchesExactRequestedQuantization() {
        val files = listOf(
            HubModelFile("model-Q4_K_M.gguf", 4_000),
            HubModelFile("model-Q5_K_M.gguf", 5_000),
            HubModelFile("model-Q8_0.gguf", 8_000),
            HubModelFile("README.md", 100)
        )
        assertEquals(
            listOf("model-Q5_K_M.gguf"),
            ModelFileCatalog.compatible(files, ModelInstallConfig(ModelEngine.LLAMA_CPP, ModelQuantization.Q5_K_M)).map { it.path }
        )
        assertEquals(
            "model-Q4_K_M.gguf",
            ModelFileCatalog.recommended(files, ModelInstallConfig(ModelEngine.LLAMA_CPP, ModelQuantization.Q4_K_M))?.path
        )
    }

    @Test fun sourceCatalogOnlyReturnsModelWeightFiles() {
        val files = listOf(
            HubModelFile("model.safetensors", 1000),
            HubModelFile("pytorch_model.bin", 2000),
            HubModelFile("tokenizer.json", 300),
            HubModelFile("README.md", 200)
        )
        assertEquals(
            listOf("model.safetensors", "pytorch_model.bin"),
            ModelFileCatalog.compatible(files, ModelInstallConfig(ModelEngine.SOURCE_FORMAT, ModelQuantization.NONE)).map { it.path }
        )
    }

    @Test fun repoIdValidationRejectsTraversalAndMalformedNames() {
        assertTrue(ModelFileCatalog.isValidRepoId("owner/model-name"))
        assertFalse(ModelFileCatalog.isValidRepoId("../model"))
        assertFalse(ModelFileCatalog.isValidRepoId("owner/.."))
        assertFalse(ModelFileCatalog.isValidRepoId("./model"))
        assertFalse(ModelFileCatalog.isValidRepoId("owner/model/extra"))
        assertFalse(ModelFileCatalog.isValidRepoId("owner/ model"))
        assertFalse(ModelFileCatalog.isValidRepoId(" owner/model"))
    }

    @Test fun installConfigKeepsSourceFormatSeparateFromLlamaCpp() {
        val llama = ModelInstallConfig(ModelEngine.LLAMA_CPP, ModelQuantization.Q5_K_M)
        val source = ModelInstallConfig(ModelEngine.SOURCE_FORMAT, ModelQuantization.NONE)
        assertTrue(llama.canRunInApp)
        assertFalse(source.canRunInApp)
        assertEquals("gguf", ModelInstallPolicy.searchFilter(llama))
        assertNull(ModelInstallPolicy.searchFilter(source))
        assertFalse(ModelInstallPolicy.canClaimInstalled(true, false, true))
        assertFalse(ModelInstallPolicy.canClaimInstalled(true, true, false))
        assertTrue(ModelInstallPolicy.canClaimInstalled(true, true, true))
        assertThrows(IllegalArgumentException::class.java) {
            ModelInstallConfig(ModelEngine.SOURCE_FORMAT, ModelQuantization.Q4_K_M)
        }
    }

    @Test fun runtimeActivationRequiresVerifiedMeasuredMemoryHeadroom() {
        val measured = ModelBenchmark("org/model", 20.0, 500, 2800, 90.0, 1)
        assertTrue(ModelRuntimePolicy.canActivate(ModelLifecycleState.VERIFIED, measured, 4096))
        assertFalse(ModelRuntimePolicy.canActivate(ModelLifecycleState.STAGED, measured, 4096))
        assertFalse(ModelRuntimePolicy.canActivate(ModelLifecycleState.VERIFIED, measured, 3000))
        assertFalse(ModelRuntimePolicy.canActivate(ModelLifecycleState.VERIFIED, null, 4096))
        assertFalse(ModelRuntimePolicy.canActivate(ModelLifecycleState.VERIFIED, measured, 0))
    }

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

    @Test fun downloadResumesOnlyWhenServerConfirmsPartialContent() {
        assertTrue(ModelDownloadPolicy.shouldAppend(512L, 206))
        assertFalse(ModelDownloadPolicy.shouldAppend(512L, 200))
        assertFalse(ModelDownloadPolicy.shouldAppend(0L, 206))
    }

    @Test fun downloadRequiresValidSha256AndVerifiedPromotion() {
        assertTrue(ModelDownloadPolicy.isSha256(hash))
        assertFalse(ModelDownloadPolicy.isSha256("not-a-checksum"))
        assertTrue(ModelDownloadPolicy.mayMarkComplete(true, true))
        assertFalse(ModelDownloadPolicy.mayMarkComplete(true, false))
        assertFalse(ModelDownloadPolicy.mayMarkComplete(false, true))
    }


    @Test fun modelLibraryOnlyListsFilesWithValidManifestAndMatchingSize() {
        assertTrue(ModelLibraryPolicy.canExposeAsVerified(true, true, true))
        assertFalse(ModelLibraryPolicy.canExposeAsVerified(false, true, true))
        assertFalse(ModelLibraryPolicy.canExposeAsVerified(true, false, true))
        assertFalse(ModelLibraryPolicy.canExposeAsVerified(true, true, false))
    }

    @Test fun pinningAndDeletionPolicyProtectsSavedModels() {
        val entry = ModelLibraryEntry(
            repoId = "org/model",
            revision = "main",
            filename = "model.gguf",
            relativePath = "org_model/model.gguf",
            sizeBytes = 100,
            sha256 = hash,
            engine = ModelEngine.LLAMA_CPP,
            quantization = ModelQuantization.Q4_K_M,
            verifiedAtEpochMs = 1,
            isPinned = false
        )
        assertTrue(ModelLibraryPolicy.canPin(entry))
        assertFalse(ModelLibraryPolicy.canDelete(true, 0, true))
        assertFalse(ModelLibraryPolicy.canDelete(false, 1, true))
        assertFalse(ModelLibraryPolicy.canDelete(false, 0, false))
        assertTrue(ModelLibraryPolicy.canDelete(false, 0, true))
    }


    @Test fun inferenceRouterOnlyAllowsHttpsOrLoopbackHttp() {
        assertTrue(InferenceRouterPolicy.isAllowedBaseUrl("https://example.com/v1"))
        assertTrue(InferenceRouterPolicy.isAllowedBaseUrl("http://localhost:8080/v1"))
        assertFalse(InferenceRouterPolicy.isAllowedBaseUrl("http://127.0.0.1:8080/v1"))
        assertTrue(InferenceRouterPolicy.isAllowedBaseUrl("http://localhost:8080/v1"))
        assertFalse(InferenceRouterPolicy.isAllowedBaseUrl("http://example.com/v1"))
        assertFalse(InferenceRouterPolicy.isAllowedBaseUrl("https://user:pass@example.com/v1"))
        assertFalse(InferenceRouterPolicy.isAllowedBaseUrl("https://example.com/v1?token=secret"))
    }

    @Test fun inferenceRouteNeedsSuccessfulProbeAndBenchmark() {
        assertTrue(InferenceRouterPolicy.canActivate(true, true, "local-model"))
        assertFalse(InferenceRouterPolicy.canActivate(false, true, "local-model"))
        assertFalse(InferenceRouterPolicy.canActivate(true, false, "local-model"))
        assertFalse(InferenceRouterPolicy.canActivate(true, true, ""))
        assertEquals(10.0, InferenceRouterPolicy.estimateTokensPerSecond(20, 2000), 0.001)
    }


    @Test fun customInferenceEndpointCanUseNoKeyOrLoopbackHttp() {
        assertTrue(ApiCompatibleClient.isValidHttpsBaseUrl("https://example.com/v1"))
        assertTrue(ApiCompatibleClient.isValidHttpsBaseUrl("http://localhost:8080/v1"))
        assertFalse(ApiCompatibleClient.isValidHttpsBaseUrl("http://127.0.0.1:8080/v1"))
        assertFalse(ApiCompatibleClient.isValidHttpsBaseUrl("http://example.com/v1"))
        assertFalse(ApiCompatibleClient.isValidHttpsBaseUrl("https://user:pass@example.com/v1"))
        assertFalse(ApiCompatibleClient.isValidHttpsBaseUrl("https://example.com/v1?token=x"))
    }

    @Test fun conversionRequiresVerifiedSourceLicenseComputeAndDisk() {
        assertTrue(ModelConversionPolicy.canConvert(true, true, true, true, 8_000, 10_000, 2_000, 3_000, 500))
        assertFalse(ModelConversionPolicy.canConvert(false, true, true, true, 8_000, 10_000, 2_000, 3_000, 500))
        assertFalse(ModelConversionPolicy.canConvert(true, true, true, false, 8_000, 10_000, 2_000, 3_000, 500))
        assertFalse(ModelConversionPolicy.canConvert(true, true, true, true, 11_000, 10_000, 2_000, 3_000, 500))
        assertFalse(ModelConversionPolicy.canConvert(true, true, true, true, 8_000, 10_000, 2_000, 2_499, 500))
    }

    private fun ModelTransferManifest.nextChunkIndex(): Int? =
        ModelTransferPolicy.nextChunk(this)?.index
}


class ModelDownloadWorkTest {
    @Test fun uniqueNameIsStableForTheSameArtifact() {
        assertEquals(
            ModelDownloadWork.uniqueName("owner/model", "weights/model.gguf"),
            ModelDownloadWork.uniqueName("owner/model", "weights/model.gguf")
        )
    }

    @Test fun uniqueNameSeparatesRepositoriesAndFiles() {
        val first = ModelDownloadWork.uniqueName("owner/model-a", "model.gguf")
        val second = ModelDownloadWork.uniqueName("owner/model-b", "model.gguf")
        val third = ModelDownloadWork.uniqueName("owner/model-a", "other.gguf")
        assertNotEquals(first, second)
        assertNotEquals(first, third)
    }

    @Test fun emptyArtifactUsesStablePlaceholder() {
        assertEquals("overmind-model-download-none", ModelDownloadWork.uniqueName("", ""))
    }
}


class ModelIntelligenceAnalyzerTest {
    @Test fun recognizesReasoningEvidenceWithoutClaimingVerifiedAbility() {
        val result = ModelIntelligenceAnalyzer.analyze(
            repoId = "Qwen/Qwen3-4B",
            tags = listOf("text-generation", "reasoning"),
            modelCard = "This model is designed for reasoning tasks.",
            configJson = """{"architectures":["Qwen3ForCausalLM"]}""",
            tokenizerConfigJson = """{"chat_template":"{% if enable_thinking %}<think>{% endif %}"}""",
            files = emptyList()
        )
        assertEquals(ModelIntelligenceClass.REASONING_CANDIDATE, result.classification)
        assertTrue(result.thinkingTemplateDetected)
        assertEquals(listOf("Qwen3ForCausalLM"), result.architectures)
        assertTrue(result.warning.contains("không chứng minh"))
    }

    @Test fun unknownMetadataStaysUnknown() {
        val result = ModelIntelligenceAnalyzer.analyze(
            "owner/model", emptyList(), "", "{}", "{}", emptyList()
        )
        assertEquals(ModelIntelligenceClass.UNKNOWN, result.classification)
        assertFalse(result.thinkingTemplateDetected)
    }

    @Test fun standardChatTagsAreNotMislabelledAsReasoning() {
        val result = ModelIntelligenceAnalyzer.analyze(
            "owner/model", listOf("text-generation", "conversational"),
            "Instruction tuned chat model.", """{"architectures":["LlamaForCausalLM"]}""",
            """{"chat_template":"{{ messages }}"}""", listOf("model-Q4_K_M.gguf")
        )
        assertEquals(ModelIntelligenceClass.GENERAL_CHAT_UNVERIFIED, result.classification)
        assertTrue(result.hasGgufTag)
    }
}

 
class ReasoningBenchmarkPolicyTest {
    @Test fun extractsAnswerMarkerFromModelOutput() {
        assertEquals("42", ReasoningBenchmarkPolicy.extractAnswer("Let me calculate.\nANSWER: 42"))
        assertEquals("NO", ReasoningBenchmarkPolicy.extractAnswer("ANSWER: no."))
    }

    @Test fun missingAnswerMarkerIsNotCountedAsCorrect() {
        assertEquals("", ReasoningBenchmarkPolicy.extractAnswer("The answer is 42."))
        assertEquals(false, ReasoningBenchmarkPolicy.isCorrect("", "42"))
    }

    @Test fun answerComparisonIgnoresCaseAndWhitespaceOnly() {
        assertEquals(true, ReasoningBenchmarkPolicy.isCorrect(" yes ", "YES"))
        assertEquals(false, ReasoningBenchmarkPolicy.isCorrect("forty two", "42"))
    }

    @Test fun benchmarkContainsFourDeterministicCases() {
        assertEquals(4, ReasoningBenchmarkPolicy.cases.size)
        assertEquals(listOf("19", "NO", "42", "16:25"), ReasoningBenchmarkPolicy.cases.map { it.expectedAnswer })
    }

    @Test fun existingCompletedArtifactIsReusedOnlyWhenChecksumMatches() {
        val digest = "a".repeat(64)
        val other = "b".repeat(64)
        assertTrue(ModelDownloadPolicy.mayReuseExisting(digest, digest.uppercase()))
        assertFalse(ModelDownloadPolicy.mayReuseExisting(digest, other))
        assertFalse(ModelDownloadPolicy.mayReuseExisting("invalid", digest))
    }
}
