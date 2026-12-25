package ai.overmind.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridAgentEngineTest {
    @Test fun routesComputerTasksToVisionTier() {
        val profile = HybridAgentEngine.classify("Mở Chrome và kiểm tra màn hình")
        assertEquals(HybridTaskKind.COMPUTER, profile.kind)
        assertEquals(HybridBrainTier.VISION, profile.brainTier)
        assertTrue(profile.needsVision)
        assertTrue(profile.needsTools)
    }

    @Test fun routesResearchToDeepResearchSpecialist() {
        val profile = HybridAgentEngine.classify("Nghiên cứu và so sánh các kiến trúc agent")
        assertEquals(HybridTaskKind.RESEARCH, profile.kind)
        assertEquals("researcher", profile.preferredRole)
        assertEquals(HybridBrainTier.DEEP, profile.brainTier)
    }

    @Test fun routesBuildTasksToBuilder() {
        val profile = HybridAgentEngine.classify("Triển khai tính năng mới trong repo")
        assertEquals(HybridTaskKind.BUILD, profile.kind)
        assertEquals("builder", profile.preferredRole)
        assertTrue(profile.needsTools)
    }

    @Test fun explainingAProjectDoesNotAutomaticallyRouteToBuilder() {\n        val profile = HybridAgentEngine.classify("Giải thích dự án này hoạt động thế nào")\n        assertEquals(HybridTaskKind.QUICK, profile.kind)\n    }\n\n    @Test fun simpleQuestionUsesFastTier() {
        val profile = HybridAgentEngine.classify("Giải thích biến trong Kotlin")
        assertEquals(HybridTaskKind.QUICK, profile.kind)
        assertEquals(HybridBrainTier.FAST, profile.brainTier)
        assertFalse(profile.needsTools)
    }

    @Test fun mutatingToolsRequireExplicitGrant() {
        assertTrue(HybridAgentEngine.requiresExplicitGrant("workspace.write"))
        assertTrue(HybridAgentEngine.requiresExplicitGrant("instabox.browser.call"))
        assertFalse(HybridAgentEngine.requiresExplicitGrant("workspace.read"))
    }

    @Test fun controlledModeIsDefault() {
        assertTrue(HybridAgentEngine.classify("phân tích kiến trúc").controlledMode)
    }
}
