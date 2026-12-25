package ai.overmind.app

/** Bounds screen capture dimensions before allocating ImageReader's RGBA buffers. */
data class VisionCaptureSize(val width: Int, val height: Int) {
    companion object {
        fun fit(screenWidth: Int, screenHeight: Int, maxEdge: Int = 1280): VisionCaptureSize {
            require(screenWidth > 0 && screenHeight > 0) { "Screen dimensions must be positive." }
            require(maxEdge > 0) { "maxEdge must be positive." }
            val longest = maxOf(screenWidth, screenHeight)
            if (longest <= maxEdge) return VisionCaptureSize(screenWidth, screenHeight)
            return if (screenWidth >= screenHeight) {
                VisionCaptureSize(maxEdge, (screenHeight.toLong() * maxEdge / screenWidth).toInt().coerceAtLeast(1))
            } else {
                VisionCaptureSize((screenWidth.toLong() * maxEdge / screenHeight).toInt().coerceAtLeast(1), maxEdge)
            }
        }
    }
}
