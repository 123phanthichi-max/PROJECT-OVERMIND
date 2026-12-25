package ai.overmind.app

import java.text.Normalizer
import java.util.Locale

/**
 * Deterministic, opt-in reflex policy for Vision observations.
 * It may request only read-only machine diagnostics, never browser clicks,
 * typing, navigation, shell execution, or file mutation.
 */
data class VisionReflexAction(
    val toolName: String,
    val reason: String,
    val eventKey: String
)

object VisionReflexPolicy {
    private val connectionSignals = listOf(
        "http 5", "http 502", "http 503", "http 504",
        "connection refused", "connection timed out",
        "mất kết nối", "mat ket noi", "không kết nối", "khong ket noi",
        "browser disconnected"
    )
    private val resourceSignals = listOf(
        "out of memory", "low memory", "ram đầy", "ram day",
        "thiếu bộ nhớ", "thieu bo nho", "disk full", "no space left",
        "hết dung lượng", "het dung luong"
    )

    fun detect(observation: String): VisionReflexAction? {
        if (observation.isBlank()) return null
        val normalized = normalize(observation)
        return when {
            connectionSignals.any { normalize(it) in normalized } ->
                VisionReflexAction(
                    toolName = "instabox.status",
                    reason = "Phát hiện dấu hiệu lỗi kết nối; kiểm tra trạng thái VM.",
                    eventKey = "connection"
                )
            resourceSignals.any { normalize(it) in normalized } ->
                VisionReflexAction(
                    toolName = "instabox.resources",
                    reason = "Phát hiện cảnh báo bộ nhớ/dung lượng; đọc chỉ số tài nguyên VM.",
                    eventKey = "resources"
                )
            else -> null
        }
    }

    private fun normalize(value: String): String {
        val decomposed = Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{Mn}+"), "").replace('đ', 'd')
    }
}

/** Per-action cooldown prevents repeated observations from spamming diagnostics. */
class VisionReflexGate(private val cooldownMs: Long = 30_000L) {
    private val lastTriggeredAt = mutableMapOf<String, Long>()

    init {
        require(cooldownMs >= 1_000L)
    }

    @Synchronized
    fun tryAcquire(action: VisionReflexAction, nowMs: Long): Boolean {
        val previous = lastTriggeredAt[action.eventKey]
        if (previous != null && nowMs - previous in 0 until cooldownMs) return false
        lastTriggeredAt[action.eventKey] = nowMs
        return true
    }
}
