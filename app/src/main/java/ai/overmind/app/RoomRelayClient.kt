package ai.overmind.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

data class RoomRelayMessage(
    val sequence: Long,
    val clientMessageId: String,
    val sender: String,
    val recipient: String,
    val content: String,
    val createdAt: Long
)

data class RoomRelayPage(val messages: List<RoomRelayMessage>, val cursor: Long)

object RoomRelayStore {
    private const val PREFS = "overmind_room_relay"
    private const val KEY_BASE_URL = "base_url"
    private const val KEY_ROOM_ID = "room_id"

    fun baseUrl(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE_URL, "") ?: ""

    fun roomId(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ROOM_ID, "") ?: ""

    fun validateBaseUrl(raw: String): String {
        val value = raw.trim().removeSuffix("/")
        require(value.length in 12..300) { "Relay URL không hợp lệ." }
        val uri = URI(value)
        require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null &&
            (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") &&
            (uri.port == -1 || uri.port == 443)) {
            "Relay phải là URL HTTPS công khai, không chứa đường dẫn, query hoặc thông tin đăng nhập."
        }
        val host = uri.host.lowercase()
        require(host != "localhost" && !host.endsWith(".local") && !host.contains(":") &&
            !Regex("^(?:[0-9.]+|\\[[0-9a-f:]+\\])$", RegexOption.IGNORE_CASE).matches(host)) {
            "Không cho phép địa chỉ nội bộ hoặc IP trực tiếp."
        }
        return "https://$host"
    }

    fun saveBaseUrl(context: Context, raw: String) {
        val normalized = validateBaseUrl(raw)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_BASE_URL, normalized).apply()
    }

    fun saveRoomId(context: Context, roomId: String) {
        require(roomId.isBlank() || roomId.matches(Regex("^[A-HJ-NP-Z2-9]{12}$"))) {
            "Mã phòng phải có 12 ký tự."
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ROOM_ID, roomId).apply()
    }
}

object RoomRelayClient {
    suspend fun createRoom(context: Context): String = withContext(Dispatchers.IO) {
        val response = request(context, "POST", "/rooms", null)
        val id = response.optString("roomId")
        require(id.matches(Regex("^[A-HJ-NP-Z2-9]{12}$"))) { "Relay trả về mã phòng không hợp lệ." }
        id
    }

    suspend fun messages(context: Context, roomId: String, after: Long): RoomRelayPage =
        withContext(Dispatchers.IO) {
            validateRoomId(roomId)
            require(after >= 0L)
            val response = request(context, "GET", "/rooms/$roomId/messages?after=$after", null)
            val array = response.optJSONArray("messages") ?: JSONArray()
            val messages = buildList {
                for (index in 0 until minOf(array.length(), 300)) {
                    val item = array.optJSONObject(index) ?: continue
                    val sender = item.optString("sender").take(40)
                    val recipient = item.optString("recipient").take(40)
                    val content = item.optString("content").take(4000)
                    if (sender.isNotBlank() && recipient.isNotBlank() && content.isNotBlank()) {
                        add(RoomRelayMessage(
                            sequence = item.optLong("sequence"),
                            clientMessageId = item.optString("clientMessageId").take(80),
                            sender = sender,
                            recipient = recipient,
                            content = content,
                            createdAt = item.optLong("createdAt")
                        ))
                    }
                }
            }
            RoomRelayPage(messages, response.optLong("cursor", after))
        }

    suspend fun sendMessage(
        context: Context,
        roomId: String,
        sender: String,
        recipient: String,
        content: String,
        clientMessageId: String = UUID.randomUUID().toString().replace("-", "")
    ): RoomRelayMessage = withContext(Dispatchers.IO) {
        validateRoomId(roomId)
        require(sender.matches(Regex("^[\\p{L}\\p{N} _.-]{1,40}$")))
        require(recipient.matches(Regex("^[\\p{L}\\p{N} _.-]{1,40}$")))
        require(content.isNotBlank() && content.length <= 4000)
        require(clientMessageId.matches(Regex("^[A-Za-z0-9_-]{1,80}$")))
        val response = request(context, "POST", "/rooms/$roomId/messages", JSONObject()
            .put("sender", sender).put("recipient", recipient)
            .put("content", content).put("clientMessageId", clientMessageId))
        val item = response.optJSONObject("message") ?: error("Relay không trả về message.")
        RoomRelayMessage(
            sequence = item.optLong("sequence"),
            clientMessageId = item.optString("clientMessageId"),
            sender = item.optString("sender"),
            recipient = item.optString("recipient"),
            content = item.optString("content"),
            createdAt = item.optLong("createdAt")
        )
    }

    internal fun validateRoomId(roomId: String) {
        require(roomId.matches(Regex("^[A-HJ-NP-Z2-9]{12}$"))) { "Mã phòng không hợp lệ." }
    }

    private fun request(context: Context, method: String, path: String, body: JSONObject?): JSONObject {
        val base = RoomRelayStore.validateBaseUrl(RoomRelayStore.baseUrl(context))
        val connection = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/RoomRelay")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(4096)
                var total = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 512 * 1024) { "Relay response vượt giới hạn." }
                    out.append(buffer, 0, count)
                }
                out.toString()
            }.orEmpty()
            require(code in 200..299) { "Room relay HTTP $code: ${text.take(240)}" }
            return JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
fun RoomRelayPanel(viewModel: SwarmViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(RoomRelayStore.baseUrl(context)) }
    var roomId by remember { mutableStateOf(RoomRelayStore.roomId(context)) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var remoteMessages by remember { mutableStateOf(emptyList<RoomRelayMessage>()) }
    val currentBusMessages by rememberUpdatedState(viewModel.busMessages.toList())
    var lastPublishedId by remember(roomId) {
        mutableStateOf(viewModel.busMessages.lastOrNull()?.id ?: "")
    }

    LaunchedEffect(roomId, baseUrl) {
        if (roomId.isBlank() || baseUrl.isBlank()) return@LaunchedEffect
        var cursor = 0L
        while (isActive) {
            try {
                val page = RoomRelayClient.messages(context, roomId, cursor)
                if (page.messages.isNotEmpty()) {
                    remoteMessages = (remoteMessages + page.messages).distinctBy { it.sequence }.takeLast(40)
                }
                cursor = maxOf(cursor, page.cursor)
                val bus = currentBusMessages
                val lastIndex = bus.indexOfFirst { it.id == lastPublishedId }
                val pending = when {
                    bus.isEmpty() -> emptyList()
                    lastPublishedId.isBlank() -> bus.takeLast(1)
                    lastIndex >= 0 -> bus.drop(lastIndex + 1)
                    else -> emptyList()
                }
                for (message in pending) {
                    RoomRelayClient.sendMessage(
                        context, roomId, message.sender, message.recipient,
                        message.content.take(4000), message.id.replace("-", "_").take(80)
                    )
                    lastPublishedId = message.id
                }
                status = "Đang đồng bộ · ${remoteMessages.size} thông điệp nhận được"
            } catch (error: Exception) {
                status = error.message ?: "Không thể đồng bộ phòng."
            }
            delay(2500)
        }
    }

    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text("SHARED ROOM RELAY", color = MaterialTheme.colorScheme.secondary, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Text("Đồng bộ log giữa nhiều thiết bị qua mã phòng 24 giờ.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Relay HTTPS URL") },
                singleLine = true
            )
            OutlinedTextField(
                value = roomId,
                onValueChange = { roomId = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(12) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Mã phòng 12 ký tự") },
                singleLine = true
            )
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                RoomRelayStore.saveBaseUrl(context, baseUrl)
                                val created = RoomRelayClient.createRoom(context)
                                RoomRelayStore.saveRoomId(context, created)
                                roomId = created
                                remoteMessages = emptyList()
                                lastPublishedId = viewModel.busMessages.lastOrNull()?.id ?: ""
                                status = "Đã tạo phòng. Chia sẻ mã này với người tham gia."
                            } catch (error: Exception) {
                                status = error.message ?: "Không thể tạo phòng."
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && baseUrl.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) { Text("Tạo phòng") }
                Button(
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                RoomRelayStore.saveBaseUrl(context, baseUrl)
                                val page = RoomRelayClient.messages(context, roomId, 0L)
                                RoomRelayStore.saveRoomId(context, roomId)
                                remoteMessages = page.messages
                                status = "Đã tham gia phòng."
                            } catch (error: Exception) {
                                status = error.message ?: "Không thể tham gia phòng."
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && baseUrl.isNotBlank() && roomId.length == 12,
                    modifier = Modifier.weight(1f)
                ) { Text("Tham gia") }
            }
            if (roomId.isNotBlank()) {
                Text("MÃ PHÒNG: $roomId", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                TextButton(onClick = {
                    RoomRelayStore.saveRoomId(context, "")
                    roomId = ""
                    remoteMessages = emptyList()
                    status = "Đã ngắt kết nối phòng trên thiết bị này."
                }) { Text("Rời phòng") }
            }
            if (status.isNotBlank()) Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
            if (remoteMessages.isNotEmpty()) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 150.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(remoteMessages.takeLast(8), key = { it.sequence }) { message ->
                        Text(
                            "#${message.sequence}  ${message.sender} → ${message.recipient}: ${message.content}",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 9.sp,
                            lineHeight = 13.sp
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(4000) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Gửi vào phòng") },
                    singleLine = true
                )
                Button(
                    onClick = {
                        val content = draft.trim()
                        if (content.isNotEmpty()) scope.launch {
                            busy = true
                            try {
                                RoomRelayClient.sendMessage(context, roomId, "User", "All", content)
                                draft = ""
                                status = "Đã gửi thông điệp."
                            } catch (error: Exception) {
                                status = error.message ?: "Không thể gửi thông điệp."
                            } finally { busy = false }
                        }
                    },
                    enabled = !busy && roomId.isNotBlank() && draft.isNotBlank()
                ) { Text("Gửi") }
            }
            Text(
                "Mã phòng là quyền truy cập. Log agent mới sẽ được chia sẻ; không gửi mật khẩu, API key hoặc dữ liệu riêng tư. Relay chỉ đồng bộ transcript, không chạy agent từ xa.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 9.sp,
                lineHeight = 13.sp
            )
        }
    }
}
