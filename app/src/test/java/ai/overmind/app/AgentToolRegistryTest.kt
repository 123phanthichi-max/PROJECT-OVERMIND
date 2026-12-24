package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolRegistryTest {

    @Test
    fun detectsStandaloneToolRequest() {
        val output = """
            Tôi cần đọc một tệp.
            OVERMIND_TOOL:{"name":"workspace.read","arguments":{"filename":"notes.md"}}
        """.trimIndent()

        assertTrue(AgentToolRegistry.hasToolRequest(output))
    }

    @Test
    fun ignoresToolMarkerInsideMarkdownCodeFence() {
        val output = """
            Ví dụ cú pháp:
            ```json
            OVERMIND_TOOL:{"name":"workspace.list","arguments":{}}
            ```
        """.trimIndent()

        assertFalse(AgentToolRegistry.hasToolRequest(output))
    }

    @Test
    fun doesNotTreatEmbeddedMarkerAsRequest() {
        val output = "Đây là văn bản minh họa: OVERMIND_TOOL:{\\"name\\":\\"workspace.list\\",\\"arguments\\":{}}"

        assertFalse(AgentToolRegistry.hasToolRequest(output))
    }

    @Test
    fun acceptsLeadingWhitespaceOnStandaloneMarker() {
        val output = "  OVERMIND_TOOL:{\\"name\\":\\"workspace.list\\",\\"arguments\\":{}}"

        assertTrue(AgentToolRegistry.hasToolRequest(output))
    }

    @Test
    fun removesExecutableMarkerButKeepsCodeExample() {
        val output = """
            Đang phân tích.
            OVERMIND_TOOL:{"name":"workspace.list","arguments":{}}
            ```
            OVERMIND_TOOL:{"name":"workspace.read","arguments":{"filename":"sample.md"}}
            ```
            Hoàn tất.
        """.trimIndent()

        val cleaned = AgentToolRegistry.removeToolRequestLines(output)

        assertFalse(cleaned.contains("workspace.list"))
        assertTrue(cleaned.contains("workspace.read"))
        assertTrue(cleaned.contains("Đang phân tích."))
        assertTrue(cleaned.contains("Hoàn tất."))
    }

    @Test
    fun leavesOrdinaryOutputUnchanged() {
        val output = "Kết quả đã được tổng hợp.\\nKhông có yêu cầu công cụ."

        assertFalse(AgentToolRegistry.hasToolRequest(output))
        assertEquals(output, AgentToolRegistry.removeToolRequestLines(output))
    }

    @Test
    fun formatsToolAuditLineWithAccurateStatus() {
        assertEquals(
            "[TOOL SUCCESS] workspace.read: Đã đọc tệp",
            AgentToolResult("workspace.read", true, "Đã đọc tệp").auditLine()
        )
        assertEquals(
            "[TOOL BLOCKED] workspace.write: Không có quyền",
            AgentToolResult("workspace.write", false, "Không có quyền").auditLine()
        )
    }
}
