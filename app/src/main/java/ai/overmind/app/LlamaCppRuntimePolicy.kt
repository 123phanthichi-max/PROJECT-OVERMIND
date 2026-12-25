package ai.overmind.app

/** Conservative preflight checks for loading a GGUF into the Android process. */
object LlamaCppRuntimePolicy {
    fun canLoad(fileBytes: Long, availableRamBytes: Long, reserveRatio: Double = 0.15): Boolean {
        if (fileBytes <= 0L || availableRamBytes <= 0L) return false
        if (!reserveRatio.isFinite() || reserveRatio !in 0.05..0.50) return false
        return fileBytes.toDouble() < availableRamBytes.toDouble() * (1.0 - reserveRatio)
    }
    fun contextSize(requested: Int): Int = requested.coerceIn(512, 4096)
    fun threadCount(requested: Int): Int = requested.coerceIn(1, 4)
    fun generationLimit(requested: Int): Int = requested.coerceIn(1, 512)
}
