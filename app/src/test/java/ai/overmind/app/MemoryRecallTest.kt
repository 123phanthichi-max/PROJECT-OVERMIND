package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecallTest {
    @Test
    fun ranksFactsByRelevantTokenOverlap() {
        val facts = listOf(
            "Dự án game kinh dị dân gian dùng Godot và GDScript.",
            "Ứng dụng OVERMIND viết bằng Kotlin và Jetpack Compose.",
            "Người dùng thích hướng dẫn ngắn gọn bằng tiếng Việt."
        )

        val result = MemoryRecall.rank(facts, "OVERMIND Kotlin Android")

        assertEquals("Ứng dụng OVERMIND viết bằng Kotlin và Jetpack Compose.", result.first())
    }

    @Test
    fun excludesFactsWithNoMatchingTerms() {
        val facts = listOf("Thích dùng Godot.", "Dùng Kotlin cho Android.")

        assertEquals(listOf("Dùng Kotlin cho Android."), MemoryRecall.rank(facts, "Kotlin Android"))
    }

    @Test
    fun appliesResultLimitAndKeepsRecentFactOnTies() {
        val facts = listOf("Thích Kotlin.", "Dùng Kotlin.", "Học Kotlin.")

        assertEquals(
            listOf("Học Kotlin.", "Dùng Kotlin."),
            MemoryRecall.rank(facts, "Kotlin", limit = 2)
        )
    }

    @Test
    fun tokenizesVietnameseAndIgnoresCommonStopWords() {
        val tokens = MemoryRecall.tokenize("Tôi muốn dùng Godot cho dự án kinh dị")

        assertTrue("godot" in tokens)
        assertTrue("dự" in tokens)
        assertTrue("án" in tokens)
        assertTrue("tôi" !in tokens)
    }

    @Test
    fun returnsEmptyForBlankQueryOrZeroLimit() {
        val facts = listOf("Dùng Kotlin cho Android.")

        assertTrue(MemoryRecall.rank(facts, "   ").isEmpty())
        assertTrue(MemoryRecall.rank(facts, "Kotlin", limit = 0).isEmpty())
    }
}
