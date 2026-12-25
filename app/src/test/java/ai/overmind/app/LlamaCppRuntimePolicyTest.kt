package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LlamaCppRuntimePolicyTest {
    @Test fun refusesModelsThatWouldConsumeMostAvailableRam() {
        assertTrue(LlamaCppRuntimePolicy.canLoad(1_000, 2_000))
        assertFalse(LlamaCppRuntimePolicy.canLoad(1_800, 2_000))
        assertFalse(LlamaCppRuntimePolicy.canLoad(0, 2_000))
        assertFalse(LlamaCppRuntimePolicy.canLoad(1_000, 0))
    }
    @Test fun boundsNativeRuntimeParameters() {
        assertEquals(512, LlamaCppRuntimePolicy.contextSize(1))
        assertEquals(4096, LlamaCppRuntimePolicy.contextSize(100_000))
        assertEquals(1, LlamaCppRuntimePolicy.threadCount(0))
        assertEquals(4, LlamaCppRuntimePolicy.threadCount(32))
        assertEquals(1, LlamaCppRuntimePolicy.generationLimit(0))
        assertEquals(512, LlamaCppRuntimePolicy.generationLimit(900))
    }
}
