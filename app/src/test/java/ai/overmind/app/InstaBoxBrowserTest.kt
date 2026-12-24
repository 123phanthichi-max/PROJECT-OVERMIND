package ai.overmind.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class InstaBoxBrowserTest {
    @Test
    fun acceptsPublicHttpAndHttpsUrls() {
        assertEquals("https://example.com/path?q=1", InstaBoxClient.validateBrowserUrl(" https://example.com/path?q=1 "))
        assertEquals("http://docs.example.org", InstaBoxClient.validateBrowserUrl("http://docs.example.org"))
    }

    @Test
    fun rejectsNonWebAndCredentialBearingUrls() {
        listOf(
            "javascript:alert(1)",
            "file:///etc/passwd",
            "data:text/html,hello",
            "https://user:pass@example.com"
        ).forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                InstaBoxClient.validateBrowserUrl(url)
            }
        }
    }

    @Test
    fun rejectsLocalAndIpLiteralDestinations() {
        listOf(
            "http://localhost",
            "http://127.0.0.1",
            "http://192.168.1.1",
            "http://10.0.0.2",
            "http://machine.local"
        ).forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                InstaBoxClient.validateBrowserUrl(url)
            }
        }
    }

    @Test
    fun allowsOnlyKnownComputerUseTools() {
        assertEquals("get_desktop_state", InstaBoxClient.validateComputerUseTool("get_desktop_state"))
        assertEquals("list_windows", InstaBoxClient.validateComputerUseTool("list_windows"))
        assertEquals("run_steps", InstaBoxClient.validateComputerUseTool("run_steps"))
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateComputerUseTool("delete_machine")
        }
    }

    @Test
    fun validatesAndBoundsBrowserSteps() {
        val input = JSONObject()
            .put("pid", 123)
            .put("window_id", 456)
            .put("steps", JSONArray().put(
                JSONObject().put("tool", "type_text").put("args", JSONObject().put("text", "hello"))
            ))
            .put("observe", JSONObject().put("include_screenshot", true))

        val safe = InstaBoxClient.validateRunSteps(input)

        assertFalse(safe.getJSONObject("observe").getBoolean("include_screenshot"))
        assertEquals(1, safe.getJSONArray("steps").length())
    }

    @Test
    fun rejectsTooManyOrUnsafeBrowserSteps() {
        val tooMany = JSONArray()
        repeat(13) { tooMany.put(JSONObject().put("tool", "wait").put("args", JSONObject().put("milliseconds", 1))) }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateRunSteps(JSONObject().put("pid", 1).put("window_id", 2).put("steps", tooMany))
        }

        val unsafe = JSONArray().put(
            JSONObject().put("tool", "press_key").put("args", JSONObject().put("key", "alt+f4"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateRunSteps(JSONObject().put("pid", 1).put("window_id", 2).put("steps", unsafe))
        }
    }

    @Test
    fun blocksHighImpactBrowserInteractions() {
        val steps = JSONArray().put(
            JSONObject().put("tool", "click_element")
                .put("args", JSONObject().put("role", "button").put("name", "Submit payment"))
        )
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateRunSteps(
                JSONObject().put("pid", 1).put("window_id", 2).put("steps", steps)
            )
        }
    }

    @Test
    fun allowsOrdinarySearchText() {
        val steps = JSONArray().put(
            JSONObject().put("tool", "type_text")
                .put("args", JSONObject().put("text", "weather forecast in Hanoi"))
        )
        val safe = InstaBoxClient.validateRunSteps(
            JSONObject().put("pid", 1).put("window_id", 2).put("steps", steps)
        )
        assertEquals(1, safe.getJSONArray("steps").length())
    }

    @Test
    fun acceptsBoundedWatchLoop() {
        InstaBoxClient.validateWatchBounds(60, 15)
    }

    @Test
    fun rejectsUnboundedOrTooFrequentWatchLoops() {
        listOf(
            14 to 15,
            181 to 15,
            60 to 14,
            60 to 61,
            30 to 60
        ).forEach { (duration, interval) ->
            assertThrows(IllegalArgumentException::class.java) {
                InstaBoxClient.validateWatchBounds(duration, interval)
            }
        }
    }
}
