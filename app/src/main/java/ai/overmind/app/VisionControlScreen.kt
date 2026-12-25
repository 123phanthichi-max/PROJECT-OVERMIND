package ai.overmind.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun VisionControlScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val config = remember { InferenceRouterStore.config(context) }
    val prefs = remember {
        context.getSharedPreferences(MediaProjectionVisionService.PREFS, Context.MODE_PRIVATE)
    }
    var running by remember { mutableStateOf(prefs.getBoolean(MediaProjectionVisionService.KEY_RUNNING, false)) }
    var status by remember { mutableStateOf("Chưa cấp quyền quan sát màn hình.") }
    var observation by remember {
        mutableStateOf(prefs.getString(MediaProjectionVisionService.KEY_LATEST_OBSERVATION, null).orEmpty())
    }
    var lastError by remember {
        mutableStateOf(prefs.getString(MediaProjectionVisionService.KEY_LAST_ERROR, null).orEmpty())
    }
    var reflexEnabled by remember {
        mutableStateOf(prefs.getBoolean(MediaProjectionVisionService.KEY_REFLEX_ENABLED, false))
    }
    var lastReflex by remember {
        mutableStateOf(prefs.getString(MediaProjectionVisionService.KEY_LAST_REFLEX, null).orEmpty())
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val serviceIntent = Intent(context, MediaProjectionVisionService::class.java).apply {
                action = MediaProjectionVisionService.ACTION_START
                putExtra(MediaProjectionVisionService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MediaProjectionVisionService.EXTRA_RESULT_DATA, data)
            }
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(serviceIntent)
            else context.startService(serviceIntent)
            running = true
            status = "Đã gửi yêu cầu khởi động. Android sẽ hiển thị chỉ báo chia sẻ màn hình."
            lastError = ""
        } else {
            status = "Bạn đã từ chối quyền chia sẻ màn hình."
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("VISION STREAM", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
        Text("Rolling Perception", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            "Thu nhận màn hình với sự đồng ý của bạn, giữ frame mới nhất trong bộ đệm và gửi đến model có hỗ trợ ảnh.",
            style = MaterialTheme.typography.bodyMedium
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (running) "ĐANG CHẠY" else "ĐANG DỪNG", fontWeight = FontWeight.Bold)
                Text("Nhịp thu nhận: 1 FPS · Latest frame wins")
                Text("Model: ${config.modelId.ifBlank { "Chưa cấu hình" }}")
                Text("Endpoint: ${config.baseUrl.ifBlank { "Chưa cấu hình" }}")
                Text(status, style = MaterialTheme.typography.bodySmall)
                if (lastError.isNotBlank()) Text("Lỗi gần nhất: $lastError", color = MaterialTheme.colorScheme.error)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Phản xạ chẩn đoán tự động", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Chỉ đọc trạng thái VM hoặc CPU/RAM/disk khi phát hiện lỗi kết nối hay cảnh báo tài nguyên.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(
                        checked = reflexEnabled,
                        onCheckedChange = { enabled ->
                            reflexEnabled = enabled
                            prefs.edit().putBoolean(MediaProjectionVisionService.KEY_REFLEX_ENABLED, enabled).apply()
                        }
                    )
                }
                if (lastReflex.isNotBlank()) {
                    Text("Phản xạ gần nhất: $lastReflex", style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !running && config.baseUrl.isNotBlank() && config.modelId.isNotBlank(),
                        onClick = {
                            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            permissionLauncher.launch(manager.createScreenCaptureIntent())
                        }
                    ) { Text("Bắt đầu quan sát") }
                    OutlinedButton(
                        enabled = running,
                        onClick = {
                            context.startService(
                                Intent(context, MediaProjectionVisionService::class.java)
                                    .setAction(MediaProjectionVisionService.ACTION_STOP)
                            )
                            running = false
                            status = "Đã gửi yêu cầu dừng."
                        }
                    ) { Text("Dừng") }
                }
                if (config.baseUrl.isBlank() || config.modelId.isBlank()) {
                    Text(
                        "Hãy cấu hình và kiểm tra Inference Router trước. Model/endpoint phải hỗ trợ ảnh đầu vào.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("NHẬN THỨC GẦN NHẤT", fontWeight = FontWeight.Bold)
                Text(
                    observation.ifBlank { "Chưa có quan sát. Khi model phân tích được frame đầu tiên, mô tả sẽ xuất hiện tại đây." },
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedButton(onClick = {
                    observation = prefs.getString(MediaProjectionVisionService.KEY_LATEST_OBSERVATION, null).orEmpty()
                    lastError = prefs.getString(MediaProjectionVisionService.KEY_LAST_ERROR, null).orEmpty()
                    lastReflex = prefs.getString(MediaProjectionVisionService.KEY_LAST_REFLEX, null).orEmpty()
                    reflexEnabled = prefs.getBoolean(MediaProjectionVisionService.KEY_REFLEX_ENABLED, reflexEnabled)
                    running = prefs.getBoolean(MediaProjectionVisionService.KEY_RUNNING, running)
                    status = if (running) "Đang cập nhật trạng thái từ dịch vụ." else "Dịch vụ hiện đang dừng."
                }) { Text("Làm mới trạng thái") }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            "Quyền chia sẻ màn hình do Android hỏi mỗi phiên. Ảnh chỉ được giữ trong RAM và gửi tới endpoint bạn cấu hình. Phản xạ mặc định tắt; khi bật, chỉ dùng công cụ đọc trạng thái/tài nguyên đã được cấp quyền trong Permission Center và mỗi lần gọi tiêu thụ 1 credit.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
