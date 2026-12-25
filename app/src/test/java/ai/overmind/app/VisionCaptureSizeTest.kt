package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Test

class VisionCaptureSizeTest {
    @Test fun fitsPortraitCaptureWithinMaximumEdge() {
        assertEquals(VisionCaptureSize(573, 1280), VisionCaptureSize.fit(1080, 2408, 1280))
    }

    @Test fun fitsLandscapeCaptureWithinMaximumEdge() {
        assertEquals(VisionCaptureSize(1280, 720), VisionCaptureSize.fit(2560, 1440, 1280))
    }

    @Test fun preservesSmallDisplaysWithoutUpscaling() {
        assertEquals(VisionCaptureSize(720, 1280), VisionCaptureSize.fit(720, 1280, 1280))
    }

    @Test fun rejectsInvalidDimensions() {
        assert(runCatching { VisionCaptureSize.fit(0, 100, 1280) }.isFailure)
        assert(runCatching { VisionCaptureSize.fit(100, 100, 0) }.isFailure)
    }
}
