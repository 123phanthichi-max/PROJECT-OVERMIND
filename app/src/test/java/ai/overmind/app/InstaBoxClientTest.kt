package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InstaBoxClientTest {
    @Test
    fun acceptsSimpleArgvWithoutShell() {
        assertEquals(listOf("git", "status", "--short"), InstaBoxClient.validateArgv(listOf("git", "status", "--short")))
    }

    @Test
    fun rejectsShellExecutables() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateArgv(listOf("bash", "-lc", "echo unsafe"))
        }
    }

    @Test
    fun rejectsGitPushAndRemoteChanges() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateArgv(listOf("git", "push"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateArgv(listOf("git", "remote", "add", "origin", "https://example.invalid/repo.git"))
        }
    }

    @Test
    fun rejectsUnknownExecutables() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateArgv(listOf("curl", "https://example.invalid"))
        }
    }

    @Test
    fun trimsAndAcceptsFileSearchQuery() {
        assertEquals("TODO", InstaBoxClient.validateSearchQuery("  TODO  "))
    }

    @Test
    fun rejectsEmptyAndOversizedFileSearchQuery() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateSearchQuery("   ")
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateSearchQuery("x".repeat(121))
        }
    }

    @Test
    fun confinesWorkingDirectoryToProjectWorkspace() {
        assertEquals(
            "/data/home/project/app",
            InstaBoxClient.normalizeWorkspaceCwd("app")
        )
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.normalizeWorkspaceCwd("../../etc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.normalizeWorkspaceCwd("/data/home")
        }
    }
}
