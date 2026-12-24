package ai.overmind.app

import org.junit.Assert.assertEquals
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
            "http://machine.local",
            "http://2130706433",
            "http://0x7f000001"
        ).forEach { url ->
            assertThrows(IllegalArgumentException::class.java) {
                InstaBoxClient.validateBrowserUrl(url)
            }
        }
    }

    @Test
    fun allowsOnlyKnownComputerUseTools() {
        assertEquals("list_windows", InstaBoxClient.validateComputerUseTool("list_windows"))
        assertEquals("run_steps", InstaBoxClient.validateComputerUseTool("run_steps"))
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateComputerUseTool("delete_machine")
        }
    }

    @Test
    fun validatesAndBoundsBrowserSteps() {
        InstaBoxClient.validateBrowserRunInput(
            BrowserRunInput(
                pid = 123,
                windowId = 456,
                steps = listOf(BrowserStepInput("type_text", """{"text":"hello"}""", text = "hello"))
            )
        )
    }

    @Test
    fun rejectsTooManyOrUnsafeBrowserSteps() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateBrowserRunInput(
                BrowserRunInput(1, 2, List(13) { BrowserStepInput("wait", milliseconds = 1) })
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateBrowserRunInput(
                BrowserRunInput(1, 2, listOf(BrowserStepInput("press_key", key = "alt+f4")))
            )
        }
    }

    @Test
    fun blocksHighImpactBrowserInteractions() {
        assertThrows(IllegalArgumentException::class.java) {
            InstaBoxClient.validateBrowserRunInput(
                BrowserRunInput(
                    1, 2,
                    listOf(BrowserStepInput("click_element", """{"role":"button","name":"Submit payment"}"""))
                )
            )
        }
    }

    @Test
    fun allowsOrdinarySearchText() {
        InstaBoxClient.validateBrowserRunInput(
            BrowserRunInput(
                1, 2,
                listOf(BrowserStepInput("type_text", """{"text":"weather forecast in Hanoi"}""", "weather forecast in Hanoi"))
            )
        )
    }

    @Test
    fun rejectsPrivilegedAndInternalNavigationTypedIntoBrowser() {
        listOf(
            "chrome://settings",
            "file:///etc/passwd",
            "http://localhost",
            "https://2130706433"
        ).forEach { text ->
            assertThrows(IllegalArgumentException::class.java) {
                InstaBoxClient.validateBrowserRunInput(
                    BrowserRunInput(1, 2, listOf(BrowserStepInput("type_text", """{"text":"$text"}""", text)))
                )
            }
        }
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
