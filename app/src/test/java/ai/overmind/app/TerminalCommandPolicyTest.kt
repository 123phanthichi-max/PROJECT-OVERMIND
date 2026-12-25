package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TerminalCommandPolicyTest {
    @Test fun acceptsOnlyKnownCommands() {
        assertEquals(listOf("git", "status", "--short"), TerminalCommandPolicy.parse("git status --short"))
        assertEquals(listOf("free", "-h"), TerminalCommandPolicy.parse("free -h"))
    }

    @Test fun rejectsShellCompositionAndRedirection() {
        listOf("pwd; ls", "pwd && ls", "cat file > out", "ls | grep app", "python3 -c print(1)").forEach {
            assertThrows(IllegalArgumentException::class.java) { TerminalCommandPolicy.parse(it) }
        }
    }

    @Test fun rejectsUnknownAndEmptyCommands() {
        assertThrows(IllegalArgumentException::class.java) { TerminalCommandPolicy.parse("") }
        assertThrows(IllegalArgumentException::class.java) { TerminalCommandPolicy.parse("curl https://example.com") }
    }

    @Test fun presetsAreUniqueAndParseable() {
        val presets = TerminalCommandPolicy.presets()
        assertEquals(presets.size, presets.map { it.second }.distinct().size)
        presets.forEach { TerminalCommandPolicy.parse(it.second) }
    }
}
