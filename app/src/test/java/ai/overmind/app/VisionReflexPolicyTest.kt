package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VisionReflexPolicyTest {
    @Test fun connectionWarningRequestsOnlyVmStatus() {
        val action = VisionReflexPolicy.detect("Browser báo mất kết nối với máy chủ.")
        assertEquals("instabox.status", action?.toolName)
        assertEquals("connection", action?.eventKey)
    }

    @Test fun resourceWarningRequestsReadOnlyMetrics() {
        val action = VisionReflexPolicy.detect("Disk full: no space left on device")
        assertEquals("instabox.resources", action?.toolName)
    }

    @Test fun ordinaryObservationDoesNotTriggerAReflex() {
        assertNull(VisionReflexPolicy.detect("Một trang web đang hiển thị tiêu đề và nút tìm kiếm."))
        assertNull(VisionReflexPolicy.detect(""))
    }

    @Test fun gateEnforcesCooldownPerEvent() {
        val action = VisionReflexPolicy.detect("HTTP 503 service unavailable")!!
        val gate = VisionReflexGate(30_000L)
        assertTrue(gate.tryAcquire(action, 100_000L))
        assertFalse(gate.tryAcquire(action, 110_000L))
        assertTrue(gate.tryAcquire(action, 130_000L))
    }

    @Test fun differentEventHasIndependentCooldown() {
        val gate = VisionReflexGate(30_000L)
        val connection = VisionReflexPolicy.detect("HTTP 503")!!
        val resources = VisionReflexPolicy.detect("RAM đầy")!!
        assertTrue(gate.tryAcquire(connection, 100_000L))
        assertTrue(gate.tryAcquire(resources, 100_001L))
    }
}
