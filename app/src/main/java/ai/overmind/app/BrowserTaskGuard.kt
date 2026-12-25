package ai.overmind.app

import org.json.JSONObject

data class BrowserTaskDecision(
    val allowed: Boolean,
    val reason: String = ""
)

/**
 * Deterministic loop and budget guard for one agent's browser task.
 * It limits repeated non-observational actions and total browser calls.
 */
class BrowserTaskGuard(
    private val maxBrowserCalls: Int = DEFAULT_MAX_BROWSER_CALLS,
    private val maxIdenticalActionAttempts: Int = DEFAULT_MAX_IDENTICAL_ACTION_ATTEMPTS
) {
    private var browserCalls = 0
    private val actionAttempts = mutableMapOf<String, Int>()

    init {
        require(maxBrowserCalls in 1..100)
        require(maxIdenticalActionAttempts in 1..5)
    }

    @Synchronized
    fun check(requestJson: String): BrowserTaskDecision {
        val request = runCatching { JSONObject(requestJson) }.getOrNull()
            ?: return BrowserTaskDecision(false, "Browser guard: yêu cầu công cụ không phải JSON hợp lệ; đã dừng an toàn.")

        val name = request.optString("name")
        if (!name.startsWith("instabox.browser.")) return BrowserTaskDecision(true)

        browserCalls += 1
        if (browserCalls > maxBrowserCalls) {
            return BrowserTaskDecision(
                false,
                "Browser guard: đã đạt giới hạn " + maxBrowserCalls + " lời gọi trình duyệt cho task này. Hãy báo cáo trạng thái và chờ người dùng quyết định."
            )
        }

        if (name != "instabox.browser.call") return BrowserTaskDecision(true)

        val outerArguments = request.optJSONObject("arguments")
            ?: return BrowserTaskDecision(false, "Browser guard: thiếu arguments; đã dừng an toàn.")
        if (outerArguments.optString("tool") != "run_steps") return BrowserTaskDecision(true)

        val runArguments = outerArguments.optJSONObject("arguments")
            ?: return BrowserTaskDecision(false, "Browser guard: thiếu run_steps arguments; đã dừng an toàn.")
        val steps = runArguments.optJSONArray("steps") ?: return BrowserTaskDecision(true)

        for (index in 0 until steps.length()) {
            val step = steps.optJSONObject(index) ?: continue
            val action = step.optString("tool").ifBlank { step.optString("action") }
            if (action.isBlank() || action in OBSERVATION_ONLY_ACTIONS) continue

            val payload = step.optJSONObject("args") ?: JSONObject()
            val signature = action + ":" + payload.toString()
            val attempts = (actionAttempts[signature] ?: 0) + 1
            actionAttempts[signature] = attempts
            if (attempts > maxIdenticalActionAttempts) {
                return BrowserTaskDecision(
                    false,
                    "Browser guard: hành động '" + action + "' với cùng tham số đã được thử " + maxIdenticalActionAttempts + " lần. Đã chặn lần lặp tiếp theo để tránh mắc kẹt; hãy quan sát lại hoặc yêu cầu người dùng can thiệp."
                )
            }
        }

        return BrowserTaskDecision(true)
    }

    @Synchronized
    fun browserCallCount(): Int = browserCalls

    companion object {
        const val DEFAULT_MAX_BROWSER_CALLS = 24
        const val DEFAULT_MAX_IDENTICAL_ACTION_ATTEMPTS = 3
        private val OBSERVATION_ONLY_ACTIONS = setOf("get_window_state", "screenshot", "wait", "list_windows")
    }
}
