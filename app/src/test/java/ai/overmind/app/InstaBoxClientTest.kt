package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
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
    fun validatedComputerActionsRequestPostActionScreenshot() {
        val request = JSONObject()
            .put("pid", 123)
            .put("window_id", 456)
            .put("steps", JSONArray().put(
                JSONObject().put("tool", "get_window_state").put("args", JSONObject())
            ))
        val safe = InstaBoxClient.validateRunSteps(request)
        assertTrue(safe.getJSONObject("observe").getBoolean("include_screenshot"))
    }

    @Test
    fun desktopVisualWatchAllowsOneFpsButKeepsStrictBounds() {
        InstaBoxClient.validateWatchBounds(30, 1)
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateWatchBounds(30, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateWatchBounds(30, 6)
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateWatchBounds(181, 1)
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


class InstaBoxStagingTransferTest {
    @Test fun confinesBinaryTransferPathsToWorkspace() {
        assertEquals(
            "/data/home/project/.overmind-transfers/id/chunks/000000.bin",
            InstaBoxClient.normalizeWorkspaceFilePath(".overmind-transfers/id/chunks/000000.bin")
        )
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.normalizeWorkspaceFilePath("../../etc/passwd")
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.normalizeWorkspaceFilePath("/data/home/.ssh/id_rsa")
        }
    }

    @Test fun manifestRequiresContiguousChunksAndValidChecksums() {
        val id = "12345678-1234-1234-1234-123456789abc"
        val sha = "a".repeat(64)
        val good = InstaBoxStagingManifest(
            id, "model.gguf", 2048, sha, 1024,
            listOf(
                InstaBoxStagingChunk(0, 0, 1024, sha, ".overmind-transfers/$id/chunks/000000.bin"),
                InstaBoxStagingChunk(1, 1024, 1024, sha, ".overmind-transfers/$id/chunks/000001.bin")
            ), 1L
        )
        assertEquals(true, InstaBoxStagingEngine.validateManifest(good))
        assertEquals(false, InstaBoxStagingEngine.validateManifest(good.copy(chunks = good.chunks.drop(1))))
        assertEquals(false, InstaBoxStagingEngine.validateManifest(good.copy(wholeSha256 = "bad")))
    }

    @Test fun verificationPayloadCarriesOnlyManifestChunkMetadata() {
        val id = "12345678-1234-1234-1234-123456789abc"
        val sha = "c".repeat(64)
        val manifest = InstaBoxStagingManifest(
            id, "model.gguf", 1024, sha, 1024,
            listOf(InstaBoxStagingChunk(
                0, 0, 1024, sha, ".overmind-transfers/$id/chunks/000000.bin"
            )), 1L
        )
        val payload = InstaBoxStagingEngine.verificationPayload(manifest)
        assertEquals(true, payload.contains("\"transferId\":\"$id\""))
        assertEquals(true, payload.contains("\"totalBytes\":1024"))
        assertEquals(true, payload.contains("\"wholeSha256\":\"$sha\""))
        assertEquals(true, payload.contains(".overmind-transfers/$id/chunks/000000.bin"))
    }
    @Test fun manifestRejectsTraversalLikeRemotePath() {
        val id = "12345678-1234-1234-1234-123456789abc"
        val sha = "b".repeat(64)
        val manifest = InstaBoxStagingManifest(
            id, "model.gguf", 1024, sha, 1024,
            listOf(InstaBoxStagingChunk(0, 0, 1024, sha, "../../outside.bin")), 1L
        )
        assertEquals(false, InstaBoxStagingEngine.validateManifest(manifest))
    }
}
