package ai.overmind.app

import kotlin.math.roundToInt

/** Bounds screen capture dimensions before allocating ImageReader's RGBA buffers. */
data class VisionCaptureSize(val width: Int, val height: Int, val densityDpi: Int) {
    companion object {
        fun fit(
            screenWidth: Int,
            screenHeight: Int,
            sourceDensityDpi: Int,
            maxEdge: Int = 1280
        ): VisionCaptureSize {
            require(screenWidth > 0 && screenHeight > 0) { "Screen dimensions must be positive." }
            require(sourceDensityDpi > 0) { "Display density must be positive." }
            require(maxEdge > 0) { "maxEdge must be positive." }
            val longest = maxOf(screenWidth, screenHeight)
            if (longest <= maxEdge) {
                return VisionCaptureSize(screenWidth, screenHeight, sourceDensityDpi)
            }
            val scale = maxEdge.toFloat() / longest.toFloat()
            val width = (screenWidth * scale).roundToInt().coerceAtLeast(1)
            val height = (screenHeight * scale).roundToInt().coerceAtLeast(1)
            // Scale density with the surface so Android preserves the original
            // logical dp dimensions instead of reflowing the mirrored UI.
            val density = (sourceDensityDpi * scale).roundToInt().coerceAtLeast(1)
            return VisionCaptureSize(width, height, density)
        }
    }
}
