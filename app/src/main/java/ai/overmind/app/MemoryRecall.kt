package ai.overmind.app

import java.util.Locale

/**
 * Lightweight, on-device lexical recall for explicitly saved user facts.
 * No embeddings, network access, or background indexing.
 */
internal object MemoryRecall {
    private val tokenPattern = Regex("[\\p{L}\\p{N}]{2,}")
    private val stopWords = setOf(
        "va", "và", "la", "là", "cua", "của", "toi", "tôi", "minh", "mình",
        "ban", "bạn", "muon", "muốn", "hay", "hãy", "cho", "voi", "với",
        "the", "a", "an", "and", "or", "the", "is", "are", "my", "me",
        "about", "please", "help", "can", "you", "your", "this", "that"
    )

    fun tokenize(value: String): Set<String> = tokenPattern.findAll(value.lowercase(Locale.ROOT))
        .map { it.value }
        .filterNot { it in stopWords }
        .toSet()

    fun rank(facts: List<String>, query: String, limit: Int = 12): List<String> {
        if (facts.isEmpty() || limit <= 0) return emptyList()
        val queryTokens = tokenize(query).take(64).toSet()
        if (queryTokens.isEmpty()) return emptyList()

        return facts.mapIndexedNotNull { index, fact ->
            val factTokens = tokenize(fact)
            val overlap = queryTokens.count { it in factTokens }
            if (overlap == 0) null
            else {
                val phraseBonus = if (query.trim().length >= 4 &&
                    fact.contains(query.trim(), ignoreCase = true)) 2 else 0
                Triple(fact, overlap * 10 + phraseBonus, index)
            }
        }
            .sortedWith(compareByDescending<Triple<String, Int, Int>> { it.second }
                .thenByDescending { it.third })
            .take(limit)
            .map { it.first }
    }
}
