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
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Background, resumable transfer to InstaBox. The source model is never removed. */
object InstaBoxStagingWork {
    fun uniqueName(transferId: String): String {
        require(transferId.matches(Regex("^[0-9a-fA-F-]{36}$")))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(transferId.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it) }
        return "overmind-instabox-stage-$digest"
    }

    fun enqueue(context: Context, transferId: String, relativePath: String) {
        require(transferId.matches(Regex("^[0-9a-fA-F-]{36}$")))
        require(relativePath.isNotBlank() && relativePath.length <= 1024 &&
            !relativePath.startsWith("/") && relativePath.split('/').none { it.isBlank() || it == "." || it == ".." } &&
            !relativePath.contains('\\') && !relativePath.contains('\u0000')) {
            "Đường dẫn model không hợp lệ."
        }
        val input = Data.Builder()
            .putString(KEY_TRANSFER_ID, transferId)
            .putString(KEY_RELATIVE_PATH, relativePath)
            .build()
        val request = OneTimeWorkRequestBuilder<InstaBoxStagingWorker>()
            .setInputData(input)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            uniqueName(transferId), ExistingWorkPolicy.KEEP, request
        )
    }

    fun cancel(context: Context, transferId: String) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(transferId))
    }

    const val KEY_TRANSFER_ID = "transfer_id"
    const val KEY_RELATIVE_PATH = "relative_path"
    const val KEY_ACKNOWLEDGED_BYTES = "acknowledged_bytes"
    const val KEY_TOTAL_BYTES = "total_bytes"
    const val KEY_CHUNKS_ACKNOWLEDGED = "chunks_acknowledged"
    const val KEY_ERROR = "error"
}

class InstaBoxStagingWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val transferId = inputData.getString(InstaBoxStagingWork.KEY_TRANSFER_ID).orEmpty()
        val relativePath = inputData.getString(InstaBoxStagingWork.KEY_RELATIVE_PATH).orEmpty()
        return try {
            require(transferId.matches(Regex("^[0-9a-fA-F-]{36}$")))
            require(relativePath.isNotBlank() && !relativePath.startsWith("/") &&
                relativePath.split('/').none { it.isBlank() || it == "." || it == ".." } &&
                !relativePath.contains('\\') && !relativePath.contains('\u0000'))
            require(InstaBoxConfigStore.hasApiKey(applicationContext) &&
                InstaBoxConfigStore.machineId(applicationContext).isNotBlank()) {
                "InstaBox chưa được cấu hình."
            }
            val root = File(applicationContext.filesDir, "models/completed").canonicalFile
            val source = File(root, relativePath).canonicalFile
            require(source.toPath().startsWith(root.toPath()) && source.isFile) {
                "Không tìm thấy file model đã xác minh trong Model Library."
            }
            var manifest = InstaBoxStagingEngine.load(applicationContext, transferId)
            require(manifest.totalBytes == source.length()) { "Kích thước file nguồn đã thay đổi." }
            manifest = InstaBoxStagingEngine.uploadPendingChunks(
                applicationContext, source, transferId
            ) { updated ->
                setProgress(workDataOf(
                    InstaBoxStagingWork.KEY_ACKNOWLEDGED_BYTES to updated.acknowledgedBytes,
                    InstaBoxStagingWork.KEY_TOTAL_BYTES to updated.totalBytes,
                    InstaBoxStagingWork.KEY_CHUNKS_ACKNOWLEDGED to updated.chunks.count {
                        it.state == InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED
                    }
                ))
            }
            require(manifest.isStagedOnInstaBox) { "Transfer chưa xác nhận đủ tất cả chunk." }
            val verification = InstaBoxClient.verifyStagedTransfer(applicationContext, manifest)
            require(verification.success) { verification.summary }
            Result.success(workDataOf(
                InstaBoxStagingWork.KEY_ACKNOWLEDGED_BYTES to manifest.totalBytes,
                InstaBoxStagingWork.KEY_TOTAL_BYTES to manifest.totalBytes,
                InstaBoxStagingWork.KEY_CHUNKS_ACKNOWLEDGED to manifest.chunks.size
            ))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            Result.retry()
        } catch (error: Exception) {
            Result.failure(workDataOf(
                InstaBoxStagingWork.KEY_ERROR to (error.message ?: "InstaBox staging thất bại.").take(500)
            ))
        }
    }
}
