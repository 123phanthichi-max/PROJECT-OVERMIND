package ai.overmind.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * User-consented Android screen capture foreground service.
 * Captured pixels stay in memory and are passed to the rolling 1-FPS pipeline.
 */
class MediaProjectionVisionService : Service() {
    private var projection: MediaProjection? = null
    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var worker: RollingPerceptionWorker? = null
    private var pipelineScope: CoroutineScope? = null
    private val reflexGate = VisionReflexGate()
    @Volatile private var reflexInFlight = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                val data = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == 0 || data == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForeground(NOTIFICATION_ID, buildNotification())
                startCapture(resultCode, data)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCapture(resultCode: Int, permissionData: Intent) {
        if (worker != null) return
        val config = InferenceRouterStore.config(this)
        if (config.baseUrl.isBlank() || config.modelId.isBlank()) {
            stopSelf()
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val activeProjection = manager.getMediaProjection(resultCode, permissionData)
        projection = activeProjection

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val captureSize = VisionCaptureSize.fit(
            metrics.widthPixels,
            metrics.heightPixels,
            metrics.densityDpi,
            MAX_CAPTURE_EDGE_PX
        )
        val width = captureSize.width
        val height = captureSize.height
        val density = captureSize.densityDpi
        // Cap the VirtualDisplay itself, not just the later JPEG. This avoids
        // allocating a full-resolution RGBA image on memory-constrained phones.
        val imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        reader = imageReader
        activeProjection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopCapture(stopProjection = false)
                stopSelf()
            }
        }, null)
        display = activeProjection.createVirtualDisplay(
            "OVERMIND-Vision",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            null
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        pipelineScope = scope
        val source = VisionFrameSource {
            withContext(Dispatchers.IO) {
                val image = imageReader.acquireLatestImage() ?: run {
                    delay(150)
                    imageReader.acquireLatestImage()
                }
                image?.let { encodeLatestImage(it) }
            }
        }
        worker = RollingPerceptionWorker(
            scope = scope,
            source = source,
            consumer = OpenAiCompatibleVisionConsumer(this, config),
            intervalMs = RollingPerceptionWorker.DEFAULT_INTERVAL_MS,
            onStateChanged = { state ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_LATEST_OBSERVATION, state.facts["latest_observation"])
                    .putLong(KEY_LAST_OBSERVED_AT, state.updatedAtMs)
                    .apply()
                updateNotification("Đang quan sát · 1 FPS")
                val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
                if (prefs.getBoolean(KEY_REFLEX_ENABLED, false)) {
                    val action = VisionReflexPolicy.detect(state.facts["latest_observation"].orEmpty())
                    val scopeForReflex = pipelineScope
                    if (action != null && !reflexInFlight &&
                        reflexGate.tryAcquire(action, System.currentTimeMillis()) &&
                        scopeForReflex != null
                    ) {
                        reflexInFlight = true
                        scopeForReflex.launch {
                            try {
                                if (!ToolPermissionStore.isAllowed(this@MediaProjectionVisionService, "builder", action.toolName)) {
                                    prefs.edit().putString(
                                        KEY_LAST_REFLEX,
                                        "Đã nhận diện: ${action.reason} Chưa chạy vì quyền ${action.toolName} đang tắt trong Permission Center."
                                    ).apply()
                                    return@launch
                                }
                                val result = AgentToolRegistry.executeCall(
                                    context = this@MediaProjectionVisionService,
                                    role = "builder",
                                    toolName = action.toolName,
                                    arguments = org.json.JSONObject()
                                )
                                prefs.edit().putString(
                                    KEY_LAST_REFLEX,
                                    result?.let { "${it.auditLine()} · ${it.summary}" }
                                        ?: "Không có kết quả công cụ."
                                ).apply()
                            } catch (error: Exception) {
                                prefs.edit().putString(
                                    KEY_LAST_REFLEX,
                                    "Phản xạ thất bại: ${error.message ?: "lỗi không xác định"}"
                                ).apply()
                            } finally {
                                reflexInFlight = false
                            }
                        }
                    }
                }
            },
            onError = { message ->
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putString(KEY_LAST_ERROR, message.take(300))
                    .apply()
                updateNotification("Vision gặp lỗi · đang thử khung hình tiếp theo")
            }
        )
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, true)
            .remove(KEY_LAST_ERROR)
            .apply()
        worker?.start()
    }

    private fun encodeLatestImage(image: Image): CapturedVisionFrame? {
        try {
            val plane = image.planes.firstOrNull() ?: return null
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val paddedWidth = (rowStride / pixelStride).coerceAtLeast(image.width)
            val paddedBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            paddedBitmap.copyPixelsFromBuffer(plane.buffer)
            val cropped = if (paddedWidth == image.width) paddedBitmap else {
                Bitmap.createBitmap(paddedBitmap, 0, 0, image.width, image.height).also {
                    paddedBitmap.recycle()
                }
            }
            val scale = minOf(1f, 1280f / maxOf(cropped.width, cropped.height).toFloat())
            val resized = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    cropped,
                    (cropped.width * scale).toInt().coerceAtLeast(1),
                    (cropped.height * scale).toInt().coerceAtLeast(1),
                    true
                ).also { if (it !== cropped) cropped.recycle() }
            } else cropped
            val output = ByteArrayOutputStream()
            resized.compress(Bitmap.CompressFormat.JPEG, 72, output)
            resized.recycle()
            return CapturedVisionFrame(
                bytes = output.toByteArray(),
                capturedAtMs = System.currentTimeMillis(),
                mimeType = "image/jpeg"
            )
        } finally {
            image.close()
        }
    }

    private fun buildNotification(text: String = "Đang khởi động Vision"): Notification {
        val channelId = "overmind_vision"
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                channelId,
                "OVERMIND Vision",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val stopIntent = Intent(this, MediaProjectionVisionService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            22,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, channelId)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("OVERMIND Vision")
                .setContentText(text)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Dừng", stopPending).build())
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("OVERMIND Vision")
                .setContentText(text)
                .setOngoing(true)
                .build()
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun stopCapture(stopProjection: Boolean = true) {
        worker?.stop()
        worker = null
        pipelineScope?.cancel()
        pipelineScope = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        val oldProjection = projection
        projection = null
        if (stopProjection) oldProjection?.stop()
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_RUNNING, false)
            .apply()
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "ai.overmind.app.VISION_START"
        const val ACTION_STOP = "ai.overmind.app.VISION_STOP"
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val PREFS = "overmind_vision"
        const val KEY_RUNNING = "running"
        const val KEY_LATEST_OBSERVATION = "latest_observation"
        const val KEY_LAST_OBSERVED_AT = "last_observed_at"
        const val KEY_LAST_ERROR = "last_error"
        const val KEY_REFLEX_ENABLED = "reflex_enabled"
        const val KEY_LAST_REFLEX = "last_reflex"
        private const val NOTIFICATION_ID = 4201
        private const val MAX_CAPTURE_EDGE_PX = 1280
    }
}
