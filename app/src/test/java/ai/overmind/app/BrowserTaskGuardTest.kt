package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserTaskGuardTest {
    private fun request(action: String, args: String = """{"index":7}"""): String =
        """{"name":"instabox.browser.call","arguments":{"tool":"run_steps","arguments":{"steps":[{"tool":"$action","args":$args}]}}}"""

    @Test
    fun allowsThreeAttemptsButBlocksFourthIdenticalAction() {
        val guard = BrowserTaskGuard()
        repeat(3) { assertTrue(guard.check(request("click_element")).allowed) }
        val blocked = guard.check(request("click_element"))
        assertFalse(blocked.allowed)
        assertTrue(blocked.reason.contains("đã được thử 3 lần"))
    }

    @Test
    fun allowsDifferentActionsAndDifferentArguments() {
        val guard = BrowserTaskGuard()
        assertTrue(guard.check(request("click_element", """{"index":7}""")).allowed)
        assertTrue(guard.check(request("click_element", """{"index":8}""")).allowed)
        assertTrue(guard.check(request("type_text", """{"text":"hello"}""")).allowed)
    }

    @Test
    fun observationActionsDoNotConsumeRetryBudget() {
        val guard = BrowserTaskGuard()
        repeat(5) { assertTrue(guard.check(request("get_window_state")).allowed) }
        assertTrue(guard.check(request("click_element")).allowed)
    }

    @Test
    fun enforcesTotalBrowserCallBudget() {
        val guard = BrowserTaskGuard(maxBrowserCalls = 2)
        val open = """{"name":"instabox.browser.open","arguments":{"url":"https://example.com"}}"""
        assertTrue(guard.check(open).allowed)
        assertTrue(guard.check(open).allowed)
        assertFalse(guard.check(open).allowed)
        assertEquals(3, guard.browserCallCount())
    }

    @Test
    fun doesNotCountNonBrowserTools() {
        val guard = BrowserTaskGuard(maxBrowserCalls = 1)
        val workspace = """{"name":"workspace.read","arguments":{"filename":"notes.md"}}"""
        assertTrue(guard.check(workspace).allowed)
        assertTrue(guard.check(workspace).allowed)
        assertEquals(0, guard.browserCallCount())
    }

    @Test
    fun failsClosedForMalformedRequest() {
        assertFalse(BrowserTaskGuard().check("not-json").allowed)
    }
}
