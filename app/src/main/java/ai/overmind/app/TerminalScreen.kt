package ai.overmind.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

data class TerminalCommandResult(
    val command: String,
    val output: String,
    val succeeded: Boolean,
    val completedAt: Long
)

/**
 * User-facing terminal policy is intentionally narrower than the internal
 * agent exec API. It exposes fixed, auditable commands only: no shell, scripts,
 * arbitrary arguments, network clients, or credential inspection.
 */
object TerminalCommandPolicy {
    private val commands = linkedMapOf(
        "pwd" to listOf("pwd"),
        "ls" to listOf("ls", "-la"),
        "find project files" to listOf("find", ".", "-maxdepth", "2", "-type", "f"),
        "git status" to listOf("git", "status", "--short"),
        "git diff summary" to listOf("git", "diff", "--stat"),
        "git recent commits" to listOf("git", "log", "-5", "--oneline"),
        "disk usage" to listOf("df", "-h"),
        "memory usage" to listOf("free", "-h"),
        "system info" to listOf("uname", "-a"),
        "project size" to listOf("du", "-sh", "."),
        "Python version" to listOf("python3", "--version"),
        "Java version" to listOf("java", "-version"),
        "Gradle version" to listOf("gradle", "--version"),
    )

    fun presets(): List<Pair<String, String>> = commands.map { it.key to it.value.joinToString(" ") }

    fun parse(raw: String): List<String> {
        val normalized = raw.trim().replace(Regex("\\s+"), " ")
        require(normalized.isNotEmpty() && normalized.length <= 180) { "Hãy chọn hoặc nhập một lệnh có sẵn." }
        require(normalized.none { it in listOf(';', '|', '&', '$', '`', '>', '<', '\\', '\'', '"', '\n', '\r') }) {
            "Không hỗ trợ shell, nối lệnh, chuyển hướng hoặc dấu nháy."
        }
        return commands.values.firstOrNull { it.joinToString(" ") == normalized }
            ?: throw IllegalArgumentException("Lệnh chưa nằm trong danh sách an toàn. Hãy chọn một lệnh có sẵn.")
    }
}

@Composable
fun TerminalScreen(padding: PaddingValues, onOpenRoom: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var command by remember { mutableStateOf("git status --short") }
    var roomCode by remember { mutableStateOf(RoomRelayStore.roomId(context)) }
    var busy by remember { mutableStateOf(false) }
    var machineState by remember { mutableStateOf("Chưa kiểm tra kết nối") }
    var statusMessage by remember { mutableStateOf("") }
    val history = remember { mutableStateListOf<TerminalCommandResult>() }

    suspend fun checkMachine() {
        if (!InstaBoxPairingStore.isPaired(context)) {
            machineState = "Chưa ghép đôi InstaBox"
            statusMessage = "Mở thẻ InstaBox Pairing, tạo mã và chạy lệnh bridge trong Terminal."
            return
        }
        busy = true
        try {
            val result = InstaBoxPairingClient.status(context)
            machineState = if (result.online) "Bridge đang hoạt động" else if (result.claimed) "Bridge đang ngoại tuyến" else "Đang chờ Terminal nhận mã"
            statusMessage = if (result.online) "Bridge đang nhận lệnh. Giữ cửa sổ Terminal mở." else if (result.claimed) "Đã ghép đôi, nhưng tiến trình bridge không gửi heartbeat gần đây." else "Mã ghép đôi chưa được nhận."
        } catch (error: Exception) {
            machineState = "Mất kết nối relay"
            statusMessage = error.message ?: "Không thể kiểm tra bridge."
        } finally {
            busy = false
        }
    }

    LaunchedEffect(Unit) { checkMachine() }

    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(modifier = Modifier.weight(1f)) {
                Text("INSTABOX TERMINAL", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                Text("Command workspace", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(machineState, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = { scope.launch { checkMachine() } }, enabled = !busy) { Text("Kết nối") }
        }

        Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                Text("Workspace: /data/home/project", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Chỉ chạy các lệnh có sẵn, không có shell tự do, không đọc biến môi trường hay thông tin xác thực.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (statusMessage.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(statusMessage, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OutlinedTextField(
            value = roomCode,
            onValueChange = { roomCode = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(12) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Mã phòng để tham gia từ Terminal") },
            singleLine = true
        )
        Button(
            onClick = {
                runCatching { RoomRelayStore.saveRoomId(context, roomCode) }
                    .onSuccess { onOpenRoom() }
                    .onFailure { statusMessage = it.message ?: "Mã phòng không hợp lệ." }
            },
            enabled = roomCode.length == 12,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Lưu mã và mở Agent Room") }

        Text("LỆNH NHANH", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(0.72f, fill = false),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 2.dp)
        ) {
            items(TerminalCommandPolicy.presets(), key = { it.first }) { preset ->
                Surface(
                    color = if (command == preset.second) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    onClick = { command = preset.second }
                ) {
                    Text("${preset.first}  ·  ${preset.second}", modifier = Modifier.fillMaxWidth().padding(10.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        OutlinedTextField(
            value = command,
            onValueChange = { command = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Lệnh được phép") },
            singleLine = true
        )
        Button(
            onClick = {
                val argv = runCatching { TerminalCommandPolicy.parse(command) }
                if (argv.isFailure) {
                    statusMessage = argv.exceptionOrNull()?.message ?: "Lệnh không hợp lệ."
                } else {
                    scope.launch {
                        busy = true
                        try {
                            val result = InstaBoxClient.execute(context, argv.getOrThrow(), timeoutSeconds = 90)
                            history.add(0, TerminalCommandResult(command, result.summary, result.success, System.currentTimeMillis()))
                            while (history.size > 20) history.removeAt(history.lastIndex)
                            statusMessage = if (result.success) "Lệnh hoàn tất." else "Lệnh thất bại hoặc bị giới hạn."
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            enabled = !busy && InstaBoxPairingStore.isPaired(context),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (busy) CircularProgressIndicator() else Text("Chạy lệnh")
        }

        Text("OUTPUT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(history, key = { it.completedAt }) { item ->
                Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text("$ ${item.command}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                        Text(
                            item.output,
                            modifier = Modifier.padding(top = 6.dp),
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.succeeded) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
