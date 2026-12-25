package ai.overmind.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Composable
fun InstaBoxPairingCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var relayUrl by rememberSaveable { mutableStateOf(RoomRelayStore.baseUrl(context)) }
    var terminalUrl by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf(InstaBoxPairingStore.code(context)) }
    var command by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf(if (InstaBoxPairingStore.isPaired(context)) "Đã lưu thông tin ghép đôi. Đang kiểm tra bridge..." else "Chưa kết nối") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(code) {
        if (code.isBlank() || !InstaBoxPairingStore.isPaired(context)) return@LaunchedEffect
        while (isActive) {
            runCatching { InstaBoxPairingClient.status(context) }
                .onSuccess { state ->
                    status = when { state.online -> "ĐÃ KẾT NỐI · Bridge đang hoạt động"; state.claimed -> "Đã ghép đôi nhưng bridge đang ngoại tuyến"; else -> "Đang chờ InstaBox Terminal nhận mã..." }
                }
                .onFailure { status = it.message ?: "Chưa liên lạc được relay." }
            delay(3000)
        }
    }

    Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("INSTABOX · TERMINAL PAIRING", color = androidx.compose.material3.MaterialTheme.colorScheme.secondary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text("Kết nối bằng mã một lần", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("Không cần Machine ID hoặc API key. Cần triển khai relay một lần trước khi ghép đôi.", fontSize = 10.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(value = relayUrl, onValueChange = { relayUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Relay HTTPS URL") }, singleLine = true)
            OutlinedTextField(value = terminalUrl, onValueChange = { terminalUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Trang InstaBox Terminal URL") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    runCatching {
                        require(terminalUrl.startsWith("https://")) { "Hãy nhập URL Terminal HTTPS chính thức." }
                        uriHandler.openUri(terminalUrl)
                    }.onFailure { status = it.message ?: "Không mở được Terminal." }
                }, enabled = terminalUrl.startsWith("https://"), modifier = Modifier.weight(1f)) { Text("Mở Terminal") }
                Button(onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val pairing = InstaBoxPairingClient.createPairing(context, relayUrl)
                            code = pairing.code
                            command = pairing.command
                            status = "Đã tạo mã. Mở Terminal, dán lệnh bên dưới và chạy trong 5 phút."
                        } catch (error: Exception) {
                            status = error.message ?: "Không thể tạo mã ghép đôi."
                        } finally { busy = false }
                    }
                }, enabled = !busy && relayUrl.isNotBlank(), modifier = Modifier.weight(1f)) { Text(if (busy) "Đang tạo..." else "Tạo mã") }
            }
            if (code.isNotBlank()) {
                Text("PAIRING CODE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = androidx.compose.material3.MaterialTheme.colorScheme.secondary)
                Text(code, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (command.isNotBlank()) {
                Text("LỆNH DÁN VÀO INSTABox TERMINAL", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Text(command, fontSize = 10.sp, lineHeight = 14.sp)
                OutlinedButton(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("OVERMIND pairing command", command))
                    status = "Đã sao chép lệnh ghép đôi."
                }, modifier = Modifier.fillMaxWidth()) { Text("Sao chép lệnh") }
            }
            Text(status, fontSize = 10.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
            if (InstaBoxPairingStore.isPaired(context)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        busy = true
                        InstaBoxPairingClient.disconnect(context)
                        code = ""
                        command = ""
                        status = "Đã ngắt kết nối và xóa app token khỏi thiết bị."
                        busy = false
                    }
                }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Ngắt kết nối") }
            }
            Text("Bridge chạy ở cửa sổ Terminal và cần giữ phiên đó mở. Chỉ công cụ đã được cấp quyền trong Permission Center mới gửi lệnh; không dùng shell tự do.", fontSize = 9.sp, lineHeight = 13.sp, color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
