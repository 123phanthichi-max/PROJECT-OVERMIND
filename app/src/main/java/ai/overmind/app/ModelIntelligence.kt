package ai.overmind.app

enum class ModelIntelligenceClass(val displayName: String) {
    REASONING_CANDIDATE("Có tín hiệu model reasoning"),
    THINKING_TEMPLATE_ONLY("Có template hỗ trợ thinking"),
    GENERAL_CHAT_UNVERIFIED("Model hội thoại, chưa xác minh reasoning"),
    UNKNOWN("Chưa đủ dữ liệu phân loại")
}

data class ModelIntelligenceReport(
    val repoId: String,
    val classification: ModelIntelligenceClass,
    val architectures: List<String>,
    val thinkingTemplateDetected: Boolean,
    val hasGgufTag: Boolean,
    val evidence: List<String>,
    val warning: String = "Metadata và template không chứng minh năng lực suy luận. Cần benchmark đầu ra thực tế."
)

/** Conservative, metadata-only classifier. It never equates a template marker with trained reasoning ability. */
object ModelIntelligenceAnalyzer {
    fun analyze(
        repoId: String,
        tags: List<String>,
        modelCard: String,
        configJson: String,
        tokenizerConfigJson: String,
        files: List<String>
    ): ModelIntelligenceReport {
        require(repoId.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$"))) { "Model ID không hợp lệ." }
        val allTags = tags.map { it.lowercase() }
        val card = modelCard.lowercase()
        val tokenizer = tokenizerConfigJson.lowercase()
        val config = configJson
        val reasoningTag = allTags.any { it == "reasoning" || it.contains("reasoning") }
        val reasoningCard = listOf("reasoning model", "reasoning-focused", "chain-of-thought", "thinking model")
            .any { it in card }
        val thinkingTemplate = listOf("enable_thinking", "<think>", "reasoning", "analysis")
            .any { it in tokenizer }
        val architectures = Regex("""\"architectures\"\\s*:\\s*\\[([^]]*)]""")
            .find(config)?.groupValues?.getOrNull(1)
            ?.let { raw -> Regex("[\\\"]([A-Za-z0-9_]+)[\\\"]").findAll(raw).map { it.groupValues[1] }.toList() }
            .orEmpty()
        val hasGguf = allTags.any { it == "gguf" } || files.any { it.endsWith(".gguf", true) }
        val evidence = buildList {
            if (reasoningTag) add("Hugging Face gắn tag reasoning.")
            if (reasoningCard) add("Model card mô tả định hướng reasoning/thinking.")
            if (thinkingTemplate) add("Tokenizer chat template có marker thinking/analysis.")
            if (architectures.isNotEmpty()) add("Đã đọc được architecture từ config.json.")
            if (hasGguf) add("Có dấu hiệu artifact GGUF.")
            if (isEmpty()) add("Không tìm thấy tín hiệu reasoning rõ ràng trong metadata đã đọc.")
        }
        val classification = when {
            reasoningTag || reasoningCard -> ModelIntelligenceClass.REASONING_CANDIDATE
            thinkingTemplate -> ModelIntelligenceClass.THINKING_TEMPLATE_ONLY
            allTags.any { it == "conversational" || it == "text-generation" } ->
                ModelIntelligenceClass.GENERAL_CHAT_UNVERIFIED
            else -> ModelIntelligenceClass.UNKNOWN
        }
        return ModelIntelligenceReport(
            repoId, classification, architectures, thinkingTemplate, hasGguf, evidence
        )
    }
}
