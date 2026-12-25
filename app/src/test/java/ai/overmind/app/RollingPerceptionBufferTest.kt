package ai.overmind.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RollingPerceptionBufferTest {
    @Test fun keepsOnlyNewestFrameAndReportsReplacements() {
        val buffer = RollingPerceptionBuffer(maxFrameBytes = 16)
        assertEquals(1L, buffer.publish(byteArrayOf(1, 2), 100L))
        assertEquals(2L, buffer.publish(byteArrayOf(3, 4, 5), 200L))

        val frame = buffer.latestAfter(0L)!!
        assertEquals(2L, frame.sequence)
        assertEquals(200L, frame.capturedAtMs)
        assertArrayEquals(byteArrayOf(3, 4, 5), frame.bytes)
        assertNull(buffer.latestAfter(2L))
        assertEquals(1L, buffer.snapshot().replacedFrames)
        assertEquals(3, buffer.snapshot().byteCount)
    }

    @Test fun protectsBufferFromCallerMutation() {
        val buffer = RollingPerceptionBuffer()
        val source = byteArrayOf(7, 8)
        buffer.publish(source, 10L)
        source[0] = 99

        val firstRead = buffer.latestAfter(0L)!!
        assertArrayEquals(byteArrayOf(7, 8), firstRead.bytes)
        firstRead.bytes[1] = 99
        assertArrayEquals(byteArrayOf(7, 8), buffer.latestAfter(0L)!!.bytes)
    }

    @Test fun clearDropsImageButDoesNotResetSequence() {
        val buffer = RollingPerceptionBuffer()
        buffer.publish(byteArrayOf(1), 1L)
        buffer.clear()
        assertFalse(buffer.snapshot().hasFrame)
        assertNull(buffer.latestAfter(0L))
        assertEquals(2L, buffer.publish(byteArrayOf(2), 2L))
    }

    @Test fun rejectsInvalidFrames() {
        val buffer = RollingPerceptionBuffer(maxFrameBytes = 2)
        assertTrue(runCatching { buffer.publish(byteArrayOf(), 0L) }.isFailure)
        assertTrue(runCatching { buffer.publish(byteArrayOf(1, 2, 3), 0L) }.isFailure)
        assertTrue(runCatching { buffer.publish(byteArrayOf(1), 0L, "text/plain") }.isFailure)
    }

    @Test fun semanticStateSurvivesFrameReplacement() {
        val state = PerceptionState.EMPTY
            .updated("page", "settings", 10L)
            .updated("dialog", "open", 20L)

        assertEquals("settings", state.facts["page"])
        assertEquals("open", state.facts["dialog"])
        assertEquals(20L, state.updatedAtMs)
    }
}
