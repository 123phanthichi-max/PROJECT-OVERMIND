package ai.overmind.app

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun LlamaCppRuntimePanel(context: Context) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf(ModelLibraryStore.list(context).filter { it.engine == ModelEngine.LLAMA_CPP }) }
    var selectedPath by remember(entries) { mutableStateOf(entries.firstOrNull()?.relativePath.orEmpty()) }
    var expanded by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf("Trả lời chính xác: OVERMIND_LOCAL_OK") }
    var response by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Chưa nạp model. Chỉ chọn GGUF đã xác minh SHA-256.") }
    var busy by remember { mutableStateOf(false) }
    val selected = entries.firstOrNull { it.relativePath == selectedPath }
    val loaded = LlamaCppRuntime.loadedModel()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("llama.cpp trên thiết bị", style = MaterialTheme.typography.titleMedium)
            Text("Nạp GGUF vào bộ nhớ Android và chạy suy luận CPU ngay trong app. Bản hiện tại chỉ hỗ trợ arm64-v8a, một model tại một thời điểm.", style = MaterialTheme.typography.bodySmall)
            Text("Lưu ý: model 30B Q4 cỡ 18,5 GB không thể nạp trên điện thoại 4 GB RAM. Hãy chọn GGUF nhỏ phù hợp RAM trống; llama.cpp không làm model nhỏ đi.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            var version by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) { version = runCatching { LlamaCppRuntime.version() }.getOrNull() }
            Text(version ?: "Native runtime chưa sẵn sàng hoặc chưa được build.", style = MaterialTheme.typography.labelSmall)
            OutlinedButton(enabled = !busy, onClick = {
                entries = ModelLibraryStore.list(context).filter { it.engine == ModelEngine.LLAMA_CPP }
                if (entries.none { it.relativePath == selectedPath }) selectedPath = entries.firstOrNull()?.relativePath.orEmpty()
                status = "Đã làm mới danh sách GGUF đã xác minh."
            }) { Text("Làm mới thư viện model") }
            OutlinedButton(onClick = { expanded = true }, enabled = entries.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) {
                Text(selected?.let { "${it.repoId} · ${it.filename}" } ?: "Chưa có GGUF đã xác minh")
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                entries.forEach { entry ->
                    DropdownMenuItem(text = { Text("${entry.repoId} · ${entry.filename}") }, onClick = {
                        selectedPath = entry.relativePath
                        expanded = false
                    })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = selected != null && !busy, onClick = {
                    val model = selected ?: return@Button
                    scope.launch {
                        busy = true
                        response = ""
                        status = "Đang kiểm tra file và nạp model..."
                        runCatching { LlamaCppRuntime.load(context, model) }
                            .onSuccess { status = "${it.message}. RAM trống lúc nạp: ${it.availableRamMb} MB." }
                            .onFailure { status = "Nạp model thất bại: ${it.message}" }
                        busy = false
                    }
                }) { Text(if (busy) "Đang xử lý..." else "Nạp model") }
                OutlinedButton(enabled = loaded != null && !busy, onClick = {
                    LlamaCppRuntime.unload()
                    status = "Đã giải phóng model khỏi bộ nhớ."
                    response = ""
                }) { Text("Gỡ model") }
            }
            OutlinedTextField(value = prompt, onValueChange = { prompt = it.take(4000) }, modifier = Modifier.fillMaxWidth(), label = { Text("Prompt kiểm thử") }, minLines = 2)
            Button(enabled = loaded != null && !busy && prompt.isNotBlank(), modifier = Modifier.fillMaxWidth(), onClick = {
                scope.launch {
                    busy = true
                    status = "Đang chạy inference..."
                    runCatching { LlamaCppRuntime.generate(prompt, 64) }
                        .onSuccess {
                            response = it
                            status = "Inference hoàn tất. Đây là smoke test, chưa phải chứng nhận năng lực suy luận."
                        }
                        .onFailure { status = "Inference thất bại: ${it.message}" }
                    busy = false
                }
            }) { Text("Chạy prompt thử") }
            Text(status, style = MaterialTheme.typography.bodySmall)
            if (response.isNotBlank()) {
                Text("Kết quả", style = MaterialTheme.typography.labelLarge)
                Text(response, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
