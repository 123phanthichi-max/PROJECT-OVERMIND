package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Test

class VisionCaptureSizeTest {
    @Test fun fitsPortraitCaptureAndDensityWithinMaximumEdge() {
        assertEquals(VisionCaptureSize(573, 1280, 223), VisionCaptureSize.fit(1080, 2408, 420, 1280))
    }

    @Test fun fitsLandscapeCaptureAndDensityWithinMaximumEdge() {
        assertEquals(VisionCaptureSize(1280, 720, 240), VisionCaptureSize.fit(2560, 1440, 480, 1280))
    }

    @Test fun preservesSmallDisplaysWithoutUpscaling() {
        assertEquals(VisionCaptureSize(720, 1280, 420), VisionCaptureSize.fit(720, 1280, 420, 1280))
    }

    @Test fun rejectsInvalidDimensionsDensityAndMaximumEdge() {
        assert(runCatching { VisionCaptureSize.fit(0, 100, 420, 1280) }.isFailure)
        assert(runCatching { VisionCaptureSize.fit(100, 100, 0, 1280) }.isFailure)
        assert(runCatching { VisionCaptureSize.fit(100, 100, 420, 0) }.isFailure)
    }
}
