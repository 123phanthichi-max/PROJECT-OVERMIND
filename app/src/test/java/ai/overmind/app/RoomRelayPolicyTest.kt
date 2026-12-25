package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RoomRelayPolicyTest {
    @Test fun acceptsPublicHttpsWorkerOrigin() {
        assertEquals("https://overmind-room.example.workers.dev",
            RoomRelayStore.validateBaseUrl("https://overmind-room.example.workers.dev/"))
    }

    @Test fun rejectsInsecureOrPrivateRelayUrls() {
        listOf(
            "http://example.com",
            "https://user:pass@example.com",
            "https://localhost",
            "https://192.168.1.10",
            "https://example.com/api"
        ).forEach { value ->
            assertThrows(Exception::class.java) { RoomRelayStore.validateBaseUrl(value) }
        }
    }

    @Test fun validatesRoomCode() {
        RoomRelayClient.validateRoomId("ABCDEFGHJKLM")
        assertThrows(IllegalArgumentException::class.java) { RoomRelayClient.validateRoomId("short") }
    }
}
