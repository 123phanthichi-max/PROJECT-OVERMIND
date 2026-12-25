package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentVaultTest {
    private fun agent(id: String, name: String) = AgentDefinition(
        id = id,
        name = name,
        description = "Specialist $name",
        systemPrompt = "You are $name. ".repeat(8),
        providerId = "openai",
        model = "test-model",
        createdAt = 1L
    )

    @Test fun resolvesMentionAndPreservesRemainingPrompt() {
        val specialist = agent("1", "Kotlin Expert")
        val result = AgentVaultStore.resolveMention(
            listOf(specialist),
            "@Kotlin Expert, review this Android architecture"
        )
        assertEquals(specialist, result?.first)
        assertEquals(", review this Android architecture", result?.second)
    }

    @Test fun prefersLongestMatchingAgentName() {
        val short = agent("1", "Android")
        val long = agent("2", "Android Kotlin")
        val result = AgentVaultStore.resolveMention(
            listOf(short, long),
            "Please ask @Android Kotlin to inspect the code"
        )
        assertEquals("Android Kotlin", result?.first?.name)
    }

    @Test fun rejectsPartialNameMatchesAndEmptyRequests() {
        val specialist = agent("1", "Researcher")
        assertNull(AgentVaultStore.resolveMention(listOf(specialist), "@ResearcherPlus check this"))
        assertNull(AgentVaultStore.resolveMention(listOf(specialist), "@Researcher"))
        assertNull(AgentVaultStore.resolveMention(listOf(specialist), "ordinary request"))
    }
}
