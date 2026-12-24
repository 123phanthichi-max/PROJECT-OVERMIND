package ai.overmind.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class HubModel(
    val id: String,
    val downloads: Long,
    val likes: Long,
    val tags: List<String>
)

object HuggingFaceHubClient {
    suspend fun search(query: String, context: Context, config: ModelInstallConfig): List<HubModel> = withContext(Dispatchers.IO) {
        val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
        val filter = ModelInstallPolicy.searchFilter(config)?.let { "&filter=$it" }.orEmpty()
        val url = URL("https://huggingface.co/api/models?search=$encoded$filter&sort=downloads&limit=25")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/ModelHub")
            HuggingFaceAuth.authorizationHeader(context)?.let { setRequestProperty("Authorization", it) }
            instanceFollowRedirects = false
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Hugging Face trả về HTTP $code." }
            val output = StringBuilder()
            connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                var total = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 2_000_000) { "Kết quả tìm kiếm quá lớn." }
                    output.append(buffer, 0, count)
                }
            }
            val array = JSONArray(output.toString())
            buildList {
                for (i in 0 until minOf(array.length(), 25)) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("modelId").ifBlank { item.optString("id") }
                    if (id.isNotBlank() && id.length <= 200 && !id.contains("..")) {
                        val tags = item.optJSONArray("tags") ?: JSONArray()
                        add(HubModel(
                            id = id,
                            downloads = item.optLong("downloads", 0L),
                            likes = item.optLong("likes", 0L),
                            tags = (0 until minOf(tags.length(), 30)).mapNotNull { index ->
                                tags.optString(index).takeIf { it.isNotBlank() && it != "null" }
                            }
                        ))
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}

object ModelHubStore {
    private const val PREFS = "overmind_model_hub"
    private const val KEY_SELECTED = "selected_repo"
    private const val KEY_ENGINE = "install_engine"
    private const val KEY_QUANT = "install_quantization"

    fun installConfig(context: Context): ModelInstallConfig {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val engine = runCatching { ModelEngine.valueOf(prefs.getString(KEY_ENGINE, ModelEngine.LLAMA_CPP.name)!!) }
            .getOrDefault(ModelEngine.LLAMA_CPP)
        val requestedQuant = runCatching { ModelQuantization.valueOf(prefs.getString(KEY_QUANT, ModelQuantization.Q4_K_M.name)!!) }
            .getOrDefault(ModelQuantization.Q4_K_M)
        val quant = if (engine == ModelEngine.SOURCE_FORMAT) ModelQuantization.NONE
            else requestedQuant.takeIf { it != ModelQuantization.NONE } ?: ModelQuantization.Q4_K_M
        return ModelInstallConfig(engine, quant)
    }

    fun saveInstallConfig(context: Context, config: ModelInstallConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ENGINE, config.engine.name)
            .putString(KEY_QUANT, config.quantization.name)
            .apply()
    }

    fun selected(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, "") ?: ""

    fun select(context: Context, repo: String) {
        require(repo.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$"))) {
            "Model ID không hợp lệ."
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, repo).apply()
    }
}

@Composable
fun ModelHubScreen(padding: PaddingValues) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var clientId by remember { mutableStateOf(HuggingFaceAuth.configuredClientId(context)) }
    var account by remember { mutableStateOf(HuggingFaceAuth.savedUsername(context).ifBlank { "" }) }
    var login by remember { mutableStateOf<HuggingFaceDeviceLogin?>(null) }
    var authBusy by remember { mutableStateOf(false) }
    var authStatus by remember { mutableStateOf("Kết nối tài khoản Hugging Face để truy cập kho riêng tư và model gated.") }
    var query by remember { mutableStateOf("Qwen3") }
    var models by remember { mutableStateOf<List<HubModel>>(emptyList()) }
    var selected by remember { mutableStateOf(ModelHubStore.selected(context)) }
    var installConfig by remember { mutableStateOf(ModelHubStore.installConfig(context)) }
    var engineMenu by remember { mutableStateOf(false) }
    var quantMenu by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Tìm model GGUF công khai trên Hugging Face.") }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("MODEL HUB", fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                Text("Chọn bộ não cho OVERMIND", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("Tìm model GGUF từ Hugging Face Hub. Chọn model sẽ lưu cấu hình trong ứng dụng.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("HUGGING FACE ACCOUNT", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    if (account.isNotBlank()) {
                        Text("Đã kết nối: @$account", fontWeight = FontWeight.SemiBold)
                        OutlinedButton(
                            onClick = {
                                authBusy = true
                                scope.launch {
                                    HuggingFaceAuth.disconnect(context)
                                    account = ""
                                    login = null
                                    authStatus = "Đã ngắt kết nối và yêu cầu thu hồi quyền."
                                    authBusy = false
                                }
                            },
                            enabled = !authBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Ngắt kết nối") }
                    } else {
                        OutlinedTextField(
                            value = clientId,
                            onValueChange = { clientId = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Public OAuth Client ID") },
                            supportingText = { Text("Client ID công khai của ứng dụng OVERMIND, không phải mật khẩu hay token.") }
                        )
                        OutlinedButton(
                            onClick = {
                                runCatching { HuggingFaceAuth.saveClientId(context, clientId) }
                                    .onFailure { authStatus = it.message ?: "Client ID không hợp lệ." }
                                    .onSuccess { authStatus = "Đã lưu Client ID trên thiết bị." }
                            },
                            enabled = clientId.isNotBlank() && !authBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Lưu Client ID") }
                        Button(
                            onClick = {
                                authBusy = true
                                authStatus = "Đang tạo phiên đăng nhập…"
                                scope.launch {
                                    runCatching {
                                        HuggingFaceAuth.saveClientId(context, clientId)
                                        HuggingFaceAuth.beginDeviceLogin(context)
                                    }.onSuccess { pending ->
                                        login = pending
                                        authStatus = "Mở Hugging Face và nhập mã bên dưới để cấp quyền."
                                        runCatching { uriHandler.openUri(pending.verificationUri) }
                                        scope.launch {
                                            runCatching { HuggingFaceAuth.awaitDeviceLogin(context, pending) }
                                                .onSuccess {
                                                    account = it.username
                                                    login = null
                                                    authStatus = "Đăng nhập thành công với @$account."
                                                }
                                                .onFailure {
                                                    login = null
                                                    authStatus = it.message ?: "Đăng nhập thất bại."
                                                }
                                            authBusy = false
                                        }
                                    }.onFailure {
                                        authStatus = it.message ?: "Không thể bắt đầu đăng nhập."
                                        authBusy = false
                                    }
                                }
                            },
                            enabled = clientId.isNotBlank() && !authBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (authBusy && login == null) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Đăng nhập bằng Hugging Face")
                        }
                    }
                    login?.let { pending ->
                        Text("Mã xác nhận", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(pending.userCode, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        OutlinedButton(
                            onClick = { uriHandler.openUri(pending.verificationUri) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Mở trang xác nhận") }
                        Text("Đang chờ bạn cấp quyền…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(authStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("OVERMIND chỉ yêu cầu quyền đọc kho model (read-repos, gated-repos) và hồ sơ cơ bản. Token được mã hóa bằng Android Keystore.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("ĐỊNH DẠNG CÀI ĐẶT", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Box {
                        OutlinedButton(onClick = { engineMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (installConfig.engine == ModelEngine.LLAMA_CPP) "llama.cpp · GGUF" else "Giữ định dạng gốc · chưa chạy trong app")
                        }
                        DropdownMenu(expanded = engineMenu, onDismissRequest = { engineMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("llama.cpp · GGUF") },
                                onClick = {
                                    installConfig = ModelInstallConfig(ModelEngine.LLAMA_CPP, installConfig.quantization.takeIf { it != ModelQuantization.NONE } ?: ModelQuantization.Q4_K_M)
                                    ModelHubStore.saveInstallConfig(context, installConfig)
                                    engineMenu = false
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Giữ định dạng gốc · chỉ lưu/tải") },
                                onClick = {
                                    installConfig = ModelInstallConfig(ModelEngine.SOURCE_FORMAT, ModelQuantization.NONE)
                                    ModelHubStore.saveInstallConfig(context, installConfig)
                                    engineMenu = false
                                }
                            )
                        }
                    }
                    if (installConfig.engine == ModelEngine.LLAMA_CPP) {
                        Box {
                            OutlinedButton(onClick = { quantMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Quantization: ${installConfig.quantization.name}")
                            }
                            DropdownMenu(expanded = quantMenu, onDismissRequest = { quantMenu = false }) {
                                ModelQuantization.entries.filter { it != ModelQuantization.NONE }.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.name) },
                                        onClick = {
                                            installConfig = ModelInstallConfig(ModelEngine.LLAMA_CPP, option)
                                            ModelHubStore.saveInstallConfig(context, installConfig)
                                            quantMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        Text("Chỉ lọc kho GGUF tương thích. Việc đổi quantization không tự chuyển đổi file; cần artifact đúng định dạng.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text("Tìm model ở định dạng nguồn. Ứng dụng chưa thể chạy định dạng này trực tiếp; không tự chuyển đổi hoặc khởi chạy.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Tìm model, ví dụ Qwen3 30B") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) }
                    )
                    Button(
                        onClick = {
                            if (query.isNotBlank() && !loading) {
                                loading = true
                                status = "Đang tìm trên Hugging Face…"
                                scope.launch {
                                    runCatching { HuggingFaceHubClient.search(query, context, installConfig) }
                                        .onSuccess {
                                            models = it
                                            status = "Tìm thấy ${it.size} model GGUF."
                                        }
                                        .onFailure {
                                            status = it.message ?: "Không thể tìm model."
                                        }
                                    loading = false
                                }
                            }
                        },
                        enabled = query.isNotBlank() && !loading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("Tìm model")
                    }
                    Text(status, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (selected.isNotBlank()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("MODEL ĐANG CHỌN", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text(selected, fontWeight = FontWeight.Bold)
                        Text("Đã lưu lựa chọn. Chưa tải hoặc khởi chạy model trên máy chủ.", fontSize = 12.sp)
                    }
                }
            }
        }
        items(models, key = { it.id }) { model ->
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(model.id, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("↓ ${model.downloads}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("★ ${model.likes}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("GGUF", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    }
                    val relevantTags = model.tags.filter { it.contains("qwen", true) || it.contains("gguf", true) || it.contains("license", true) }.take(4)
                    if (relevantTags.isNotEmpty()) {
                        Text(relevantTags.joinToString(" · "), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${model.id}")))
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Xem kho") }
                        Button(
                            onClick = {
                                ModelHubStore.select(context, model.id)
                                selected = model.id
                                status = "Đã chọn ${model.id}. Đây mới là lựa chọn model, chưa phải cài đặt."
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text(if (selected == model.id) "Đang chọn" else "Chọn model") }
                    }
                }
            }
        }
        item {
            Text(
                "Tìm kiếm và chọn model GGUF. Đăng nhập HF dùng OAuth Device Flow; việc tải model và khởi chạy llama.cpp sẽ được nối ở bước tiếp theo.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
