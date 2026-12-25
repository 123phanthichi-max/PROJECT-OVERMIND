package ai.overmind.app

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Enqueues resumable Hugging Face downloads independently of the Model Hub screen. */
object ModelDownloadWork {
    fun uniqueName(repoId: String, filename: String): String {
        if (repoId.isBlank() || filename.isBlank()) return "overmind-model-download-none"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$repoId\n$filename".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        return "overmind-model-download-$digest"
    }

    fun enqueue(
        context: Context,
        repoId: String,
        revision: String,
        filename: String,
        expectedSizeBytes: Long?,
        expectedSha256: String
    ) {
        require(ModelFileCatalog.isValidRepoId(repoId))
        require(revision.isNotBlank() && revision.length <= 200 && !revision.contains(".."))
        require(filename.isNotBlank() && filename.length <= 1024)
        require(expectedSizeBytes == null || expectedSizeBytes >= 0L)
        require(ModelDownloadPolicy.isSha256(expectedSha256))

        val input = Data.Builder()
            .putString(ModelDownloadWorker.KEY_REPO_ID, repoId)
            .putString(ModelDownloadWorker.KEY_REVISION, revision)
            .putString(ModelDownloadWorker.KEY_FILENAME, filename)
            .putLong(ModelDownloadWorker.KEY_EXPECTED_SIZE, expectedSizeBytes ?: -1L)
            .putString(ModelDownloadWorker.KEY_EXPECTED_SHA256, expectedSha256)
            .build()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(input)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            uniqueName(repoId, filename),
            ExistingWorkPolicy.KEEP,
            request
        )
    }
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repoId = inputData.getString(KEY_REPO_ID).orEmpty()
        val revision = inputData.getString(KEY_REVISION).orEmpty()
        val filename = inputData.getString(KEY_FILENAME).orEmpty()
        val sha256 = inputData.getString(KEY_EXPECTED_SHA256).orEmpty()
        val expectedSize = inputData.getLong(KEY_EXPECTED_SIZE, -1L).takeIf { it >= 0L }

        return try {
            require(ModelFileCatalog.isValidRepoId(repoId))
            require(revision.isNotBlank() && filename.isNotBlank())
            require(ModelDownloadPolicy.isSha256(sha256))

            var lastBytes = -1L
            var lastUpdateMs = 0L
            val result = ModelDownloadManager.download(
                context = applicationContext,
                repoId = repoId,
                revision = revision,
                filename = filename,
                expectedSizeBytes = expectedSize,
                expectedSha256 = sha256
            ) { progress ->
                val now = System.nanoTime() / 1_000_000L
                val shouldPublish = progress.downloadedBytes - lastBytes >= PROGRESS_BYTES ||
                    now - lastUpdateMs >= PROGRESS_INTERVAL_MS ||
                    progress.fraction == 1.0
                if (shouldPublish) {
                    setProgress(workDataOf(
                        KEY_DOWNLOADED_BYTES to progress.downloadedBytes,
                        KEY_TOTAL_BYTES to (progress.totalBytes ?: -1L)
                    ))
                    lastBytes = progress.downloadedBytes
                    lastUpdateMs = now
                }
            }
            Result.success(workDataOf(
                KEY_DOWNLOADED_BYTES to result.sizeBytes,
                KEY_TOTAL_BYTES to result.sizeBytes,
                KEY_RESULT_SHA256 to result.sha256
            ))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            Result.retry()
        } catch (error: Exception) {
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: "Tải model thất bại.").take(500)))
        }
    }

    companion object {
        const val KEY_REPO_ID = "repo_id"
        const val KEY_REVISION = "revision"
        const val KEY_FILENAME = "filename"
        const val KEY_EXPECTED_SIZE = "expected_size"
        const val KEY_EXPECTED_SHA256 = "expected_sha256"
        const val KEY_DOWNLOADED_BYTES = "downloaded_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_RESULT_SHA256 = "result_sha256"
        const val KEY_ERROR = "error"
        private const val PROGRESS_BYTES = 2L * 1024L * 1024L
        private const val PROGRESS_INTERVAL_MS = 1000L
    }
}
