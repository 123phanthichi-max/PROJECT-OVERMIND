package ai.overmind.app

import org.junit.Assert.assertTrue
import org.junit.Test

class AgentIdentityBoundaryTest {
    @Test fun boundaryExplainsMemoryAndReflexWithoutClaimingSentience() {
        val prompt = AgentIdentityBoundary.apply("Base agent prompt")
        assertTrue(prompt.contains("Do not claim subjective experience"))
        assertTrue(prompt.contains("Memory is stored data"))
        assertTrue(prompt.contains("philosophical question is unresolved"))
    }
}
