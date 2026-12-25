package ai.overmind.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertTrue
import org.junit.Test

class RollingPerceptionWorkerTest {
    @Test fun rejectsCaptureFasterThanOneFramePerSecond() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val result = runCatching {
            RollingPerceptionWorker(
                scope = scope,
                source = VisionFrameSource { null },
                consumer = VisionFrameConsumer { _, _ -> null },
                intervalMs = 999L
            )
        }
        assertTrue(result.isFailure)
        scope.coroutineContext[Job]?.cancel()
    }

    @Test fun acceptsOneFramePerSecondCadence() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val worker = RollingPerceptionWorker(
            scope = scope,
            source = VisionFrameSource { null },
            consumer = VisionFrameConsumer { _, _ -> null },
            intervalMs = 1000L
        )
        assertTrue(worker.snapshot().hasFrame.not())
        scope.coroutineContext[SupervisorJob]?.cancel()
    }
}
