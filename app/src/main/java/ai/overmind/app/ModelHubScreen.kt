package ai.overmind.app

import android.content.Context
import android.app.ActivityManager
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
import androidx.compose.runtime.livedata.observeAsState
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class HubModel(
    val id: String,
    val downloads: Long,
    val likes: Long,
    val tags: List<String>
)

object HuggingFaceHubClient {
    suspend fun listFiles(repoId: String, context: Context): List<HubModelFile> = withContext(Dispatchers.IO) {
        require(ModelFileCatalog.isValidRepoId(repoId)) { "Model ID không hợp lệ." }
        val encodedRepo = repoId.split("/").joinToString("/") {
            java.net.URLEncoder.encode(it, "UTF-8")
        }
        val url = URL("https://huggingface.co/api/models/$encodedRepo?blobs=true")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 25000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/ModelFileCatalog")
            HuggingFaceAuth.authorizationHeader(context)?.let { setRequestProperty("Authorization", it) }
            instanceFollowRedirects = false
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "Hugging Face trả về HTTP $code khi đọc danh sách file." }
            val output = StringBuilder()
            connection.inputStream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                var total = 0
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 4_000_000) { "Danh sách file vượt giới hạn an toàn." }
                    output.append(buffer, 0, count)
                }
            }
            val siblings = JSONObject(output.toString()).optJSONArray("siblings") ?: JSONArray()
            buildList {
                for (i in 0 until minOf(siblings.length(), 2000)) {
                    val item = siblings.optJSONObject(i) ?: continue
                    val path = item.optString("rfilename").takeIf { it.isNotBlank() } ?: continue
                    val size = item.optLong("size", -1L).takeIf { it >= 0L }
                    val lfs = item.optJSONObject("lfs")
                    val rawOid = lfs?.optString("oid").orEmpty()
                    val digest = rawOid.removePrefix("sha256:").takeIf {
                        it.matches(Regex("^[a-fA-F0-9]{64}$"))
                    }
                    runCatching { HubModelFile(path, size, digest) }.getOrNull()?.let(::add)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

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


/** Read-only Hugging Face inspection. It never downloads model weight files. */
object HuggingFaceModelIntelligenceClient {
    suspend fun inspect(repoId: String, context: Context): ModelIntelligenceReport = withContext(Dispatchers.IO) {
        require(ModelFileCatalog.isValidRepoId(repoId)) { "Model ID không hợp lệ." }
        val encodedRepo = repoId.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8") }
        val apiUrl = URL("https://huggingface.co/api/models/$encodedRepo?blobs=true")
        val api = (apiUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PROJECT-OVERMIND/ModelIntelligence")
            HuggingFaceAuth.authorizationHeader(context)?.let { setRequestProperty("Authorization", it) }
        }
        val metadata = try {
            val code = api.responseCode
            require(code in 200..299) { "Hugging Face trả về HTTP $code khi đọc metadata." }
            JSONObject(readBounded(api.inputStream, 1_000_000))
        } finally { api.disconnect() }

        val revision = metadata.optString("sha").takeIf { it.isNotBlank() && it != "null" } ?: "main"
        fun fetchText(path: String, limit: Int): String {
            val url = URL("https://huggingface.co/$encodedRepo/raw/$revision/$path")
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("User-Agent", "PROJECT-OVERMIND/ModelIntelligence")
                HuggingFaceAuth.authorizationHeader(context)?.let { setRequestProperty("Authorization", it) }
                instanceFollowRedirects = true
            }
            return try {
                if (connection.responseCode !in 200..299) return ""
                readBounded(connection.inputStream, limit)
            } catch (_: Exception) { "" } finally { connection.disconnect() }
        }
        val tagsArray = metadata.optJSONArray("tags") ?: JSONArray()
        val tags = (0 until minOf(tagsArray.length(), 100)).mapNotNull { tagsArray.optString(it).takeIf(String::isNotBlank) }
        val card = metadata.optJSONObject("cardData")?.toString().orEmpty() + "\n" + fetchText("README.md", 512_000)
        val config = fetchText("config.json", 256_000)
        val tokenizer = fetchText("tokenizer_config.json", 256_000)
        val siblings = metadata.optJSONArray("siblings") ?: JSONArray()
        val filenames = (0 until minOf(siblings.length(), 2000)).mapNotNull { index ->
            siblings.optJSONObject(index)?.optString("rfilename")?.takeIf { it.isNotBlank() && it != "null" }
        }
        ModelIntelligenceAnalyzer.analyze(
            repoId = repoId,
            tags = tags,
            modelCard = card,
            configJson = config,
            tokenizerConfigJson = tokenizer,
            files = filenames
        )
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): String {
        input.bufferedReader().use { reader ->
            val out = StringBuilder()
            val buffer = CharArray(8192)
            var total = 0
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Tệp metadata vượt giới hạn an toàn." }
                out.append(buffer, 0, count)
            }
            return out.toString()
        }
    }
}

object ModelHubStore {
    private const val PREFS = "overmind_model_hub"
    private const val KEY_SELECTED = "selected_repo"
    private const val KEY_ENGINE = "install_engine"
    private const val KEY_QUANT = "install_quantization"
    private const val KEY_SELECTED_FILE = "selected_file"
    private const val KEY_SELECTED_FILE_SHA = "selected_file_sha256"
    private const val KEY_SELECTED_FILE_SIZE = "selected_file_size_bytes"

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

    fun selectedFile(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED_FILE, "") ?: ""

    fun selectedFileSha256(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED_FILE_SHA, "") ?: ""

    fun selectedFileSize(context: Context): Long? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_SELECTED_FILE_SIZE, -1L).takeIf { it >= 0L }

    fun selectFile(context: Context, file: HubModelFile) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_SELECTED_FILE, file.path)
            .putString(KEY_SELECTED_FILE_SHA, file.sha256.orEmpty())
            .putLong(KEY_SELECTED_FILE_SIZE, file.sizeBytes ?: -1L)
            .apply()
    }

    fun selected(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, "") ?: ""

    fun select(context: Context, repo: String) {
        require(repo.matches(Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$"))) {
            "Model ID không hợp lệ."
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY_SELECTED, repo)
        if (prefs.getString(KEY_SELECTED, "") != repo) {
            editor.remove(KEY_SELECTED_FILE)
                .remove(KEY_SELECTED_FILE_SHA)
                .remove(KEY_SELECTED_FILE_SIZE)
        }
        editor.apply()
    }
}


@Composable
private fun ModelLibraryPanel(context: Context) {
    var entries by remember { mutableStateOf(ModelLibraryStore.list(context)) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("MODEL LIBRARY", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                Text("${entries.size} model đã xác minh", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = { entries = ModelLibraryStore.list(context) }) { Text("Làm mới") }
        }
        if (entries.isEmpty()) {
            Text("Chưa có model hoàn tất. Model chỉ xuất hiện ở đây sau khi tải xong và SHA-256 được xác minh.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            entries.forEach { entry ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(entry.repoId, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(entry.filename, fontSize = 11.sp)
                        Text(
                            "${String.format(java.util.Locale.US, "%.2f", entry.sizeBytes / 1_000_000_000.0)} GB · ${entry.quantization.name} · SHA-256 OK",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (entry.isPinned) "Đã ghim, bảo vệ khỏi thao tác dọn dẹp" else "Có thể ghim để bảo vệ", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = {
                                ModelLibraryStore.setPinned(context, entry.relativePath, !entry.isPinned)
                                entries = ModelLibraryStore.list(context)
                            }) { Text(if (entry.isPinned) "Bỏ ghim" else "Ghim") }
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun InferenceRouterPanel(context: Context) {
    val scope = rememberCoroutineScope()
    val saved = remember { InferenceRouterStore.config(context) }
    var endpoint by remember { mutableStateOf(saved.baseUrl) }
    var modelId by remember { mutableStateOf(saved.modelId) }
    var modelOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var probePassed by remember { mutableStateOf(false) }
    var benchmarkPassed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Kết nối một máy chủ llama.cpp hoặc API tương thích OpenAI qua HTTPS.") }
    var lastBenchmark by remember { mutableStateOf(InferenceRouterStore.lastBenchmark(context)) }
    val activeRoute = InferenceRouterStore.activeRoute(context)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("INFERENCE ROUTER", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Text("Kết nối bộ máy suy luận", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it; probePassed = false; benchmarkPassed = false },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Endpoint, ví dụ https://host.example/v1") },
                supportingText = { Text("HTTPS bắt buộc. HTTP chỉ được chấp nhận cho localhost.") }
            )
            OutlinedTextField(
                value = modelId,
                onValueChange = { modelId = it; benchmarkPassed = false },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Model ID từ máy chủ") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy && InferenceRouterPolicy.isAllowedBaseUrl(endpoint),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        status = "Đang kiểm tra endpoint…"
                        scope.launch {
                            runCatching {
                                InferenceRouter.probe(context, InferenceEndpointConfig(endpoint, modelId.ifBlank { "probe" }))
                            }.onSuccess { result ->
                                probePassed = result.reachable
                                modelOptions = result.models
                                if (modelId.isBlank() && result.models.isNotEmpty()) modelId = result.models.first()
                                status = result.message
                                if (result.models.isEmpty() && result.reachable) {
                                    status += " Hãy nhập Model ID thủ công nếu máy chủ không liệt kê model."
                                }
                            }.onFailure {
                                probePassed = false
                                status = it.message ?: "Không thể kết nối endpoint."
                            }
                            busy = false
                        }
                    }
                ) { Text("Kiểm tra") }
                Button(
                    enabled = !busy && probePassed && modelId.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        status = "Đang chạy phép thử inference ngắn…"
                        scope.launch {
                            runCatching {
                                val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                                val memory = ActivityManager.MemoryInfo()
                                manager.getMemoryInfo(memory)
                                val availableMb = memory.availMem / (1024L * 1024L)
                                InferenceRouter.benchmark(context, InferenceEndpointConfig(endpoint, modelId), availableMb)
                            }.onSuccess { result ->
                                val response = result.first
                                val record = result.second
                                InferenceRouterStore.saveBenchmark(context, record)
                                lastBenchmark = record
                                benchmarkPassed = true
                                status = "Model phản hồi: ${response.text.take(80)}"
                            }.onFailure {
                                benchmarkPassed = false
                                status = it.message ?: "Benchmark thất bại."
                            }
                            busy = false
                        }
                    }
                ) { Text("Benchmark") }
            }
            if (modelOptions.isNotEmpty()) {
                Text("Model máy chủ: ${modelOptions.joinToString(" · ")}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(
                enabled = !busy && InferenceRouterPolicy.canActivate(probePassed, benchmarkPassed, modelId),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    runCatching {
                        InferenceRouterStore.activate(context, InferenceEndpointConfig(endpoint, modelId), probePassed, benchmarkPassed)
                    }.onSuccess { status = "Đã đặt route hoạt động. Máy chủ inference vẫn do bạn vận hành riêng." }
                        .onFailure { status = it.message ?: "Không thể kích hoạt route." }
                }
            ) { Text("Đặt làm route hoạt động") }
            Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (activeRoute.isNotBlank()) {
                Text("Route đã lưu: $activeRoute", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary)
            }
            lastBenchmark?.let { record ->
                Text(
                    "Lần đo gần nhất: ${record.modelId} · ${record.responseLatencyMs} ms · ${String.format(java.util.Locale.US, "%.1f", record.estimatedTokensPerSecond)} token/s ước tính · RAM trống ${record.availableRamMb} MB",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "Benchmark hiện đo thời gian phản hồi và tốc độ ước tính, chưa chấm điểm chất lượng suy luận. OVERMIND chưa tự khởi chạy llama.cpp hoặc tạo máy chủ từ file model.",
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


@Composable
private fun BackgroundTransferStatus(context: Context, transferId: String) {
    val workName = remember(transferId) { InstaBoxStagingWork.uniqueName(transferId) }
    val workInfos by WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkLiveData(workName)
        .observeAsState(initial = emptyList())
    val info = workInfos.firstOrNull()
    val state = info?.state
    val progress = info?.progress
    val total = progress?.getLong(InstaBoxStagingWork.KEY_TOTAL_BYTES, -1L) ?: -1L
    val acknowledged = progress?.getLong(InstaBoxStagingWork.KEY_ACKNOWLEDGED_BYTES, 0L) ?: 0L
    val chunks = progress?.getInt(InstaBoxStagingWork.KEY_CHUNKS_ACKNOWLEDGED, 0) ?: 0
    val label = when (state) {
        WorkInfo.State.ENQUEUED -> "Transfer nền đang chờ mạng / lịch Android."
        WorkInfo.State.RUNNING -> "Transfer nền đang chạy · $chunks chunk · ${acknowledged / 1_000_000} / ${(total.coerceAtLeast(0)) / 1_000_000} MB."
        WorkInfo.State.SUCCEEDED -> "Transfer nền hoàn tất và đã xác minh."
        WorkInfo.State.FAILED -> "Transfer nền thất bại: ${info?.outputData?.getString(InstaBoxStagingWork.KEY_ERROR).orEmpty()}"
        WorkInfo.State.CANCELLED -> "Transfer nền đã dừng. Các chunk đã xác nhận được giữ lại."
        else -> "Chưa có transfer nền."
    }
    Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state == WorkInfo.State.RUNNING || state == WorkInfo.State.ENQUEUED) {
        TextButton(onClick = { InstaBoxStagingWork.cancel(context, transferId) }) { Text("Hủy transfer nền") }
    }
}

@Composable
private fun ModelTransferPanel(context: Context) {
    var entries by remember { mutableStateOf(ModelLibraryStore.list(context)) }
    var activeManifest by remember { mutableStateOf<InstaBoxStagingManifest?>(null) }
    var activeSourceSha by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Chuyển các model đã xác minh sang vùng staging InstaBox theo từng chunk.") }
    var transferJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("overmind_model_transfer_links", Context.MODE_PRIVATE) }
    val connected = InstaBoxConfigStore.machineId(context).isNotBlank() && InstaBoxConfigStore.hasApiKey(context)

    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("TRANSFER ENGINE", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text("InstaBox staging", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = { entries = ModelLibraryStore.list(context) }) { Text("Làm mới") }
            }
            Text(
                "Chunk mặc định 256 MiB. Chỉ đánh dấu chunk đã chuyển khi InstaBox xác nhận đúng kích thước và SHA-256. File gốc trên điện thoại không bị xóa.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!connected) {
                Text("Hãy kết nối InstaBox và lưu Machine ID cùng API key trong API Settings trước.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            if (entries.isEmpty()) {
                Text("Model Library chưa có file hoàn tất để chuyển.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                entries.forEach { entry ->
                    val key = "transfer_${entry.sha256.lowercase()}"
                    val savedId = prefs.getString(key, null)
                    val savedManifest = savedId?.let { runCatching { InstaBoxStagingEngine.load(context, it) }.getOrNull() }
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(entry.filename, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${String.format(java.util.Locale.US, "%.2f", entry.sizeBytes / 1_000_000_000.0)} GB · ${savedManifest?.let { "${it.acknowledgedBytes / 1_000_000} / ${it.totalBytes / 1_000_000} MB đã xác nhận" } ?: "Chưa staging"}",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                if (busy) {
                                    transferJob?.cancel()
                                    status = "Đã yêu cầu tạm dừng. Các chunk đã xác nhận được giữ trong manifest."
                                } else {
                                    busy = true
                                    activeSourceSha = entry.sha256
                                    status = "Đang chuẩn bị manifest và kiểm tra file nguồn…"
                                    transferJob = scope.launch {
                                        try {
                                            val root = File(context.filesDir, "models/completed").canonicalFile
                                            val source = File(root, entry.relativePath).canonicalFile
                                            require(source.toPath().startsWith(root.toPath()) && source.isFile) {
                                                "Không tìm thấy file model trong Model Library."
                                            }
                                            var manifest = withContext(Dispatchers.IO) {
                                                savedId?.let { runCatching { InstaBoxStagingEngine.load(context, it) }.getOrNull() }
                                                    ?.takeIf { it.totalBytes == source.length() && it.wholeSha256.equals(entry.sha256, true) }
                                                    ?: InstaBoxStagingEngine.createManifest(context, source)
                                            }
                                            if (manifest.transferId != savedId) prefs.edit().putString(key, manifest.transferId).apply()
                                            activeManifest = manifest
                                            status = "Đang chuyển các chunk sang InstaBox…"
                                            manifest = InstaBoxStagingEngine.uploadPendingChunks(context, source, manifest.transferId) { updated ->
                                                withContext(Dispatchers.Main) { activeManifest = updated }
                                            }
                                            activeManifest = manifest
                                            if (manifest.isStagedOnInstaBox) {
                                                status = "Đang xác minh từng chunk và SHA-256 toàn file trên InstaBox…"
                                                val verification = InstaBoxClient.verifyStagedTransfer(context, manifest)
                                                require(verification.success) { verification.summary }
                                                status = "Đã staging và xác minh ${manifest.chunks.size} chunk trên InstaBox. File gốc vẫn được giữ trên điện thoại."
                                            } else {
                                                status = "Transfer chưa hoàn tất."
                                            }
                                        } catch (error: Exception) {
                                            status = error.message ?: "Không thể chuyển model sang InstaBox."
                                        } finally {
                                            busy = false
                                            transferJob = null
                                        }
                                    }
                                }
                            },
                            enabled = connected && ((!busy && savedManifest?.isStagedOnInstaBox != true) || (busy && activeSourceSha == entry.sha256)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (busy && activeSourceSha == entry.sha256) "Tạm dừng transfer" else if (savedManifest?.isStagedOnInstaBox == true) "Đã staging" else if (savedManifest != null) "Tiếp tục transfer" else "Chuyển sang InstaBox")
                        }
                        if (savedManifest != null) {
                            BackgroundTransferStatus(context, savedManifest.transferId)
                        }
                        OutlinedButton(
                            enabled = connected && !busy && savedManifest?.isStagedOnInstaBox != true,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        val root = File(context.filesDir, "models/completed").canonicalFile
                                        val source = File(root, entry.relativePath).canonicalFile
                                        require(source.toPath().startsWith(root.toPath()) && source.isFile) {
                                            "Không tìm thấy file model trong Model Library."
                                        }
                                        val manifest = withContext(Dispatchers.IO) {
                                            savedId?.let { runCatching { InstaBoxStagingEngine.load(context, it) }.getOrNull() }
                                                ?.takeIf { it.totalBytes == source.length() && it.wholeSha256.equals(entry.sha256, true) }
                                                ?: InstaBoxStagingEngine.createManifest(context, source)
                                        }
                                        prefs.edit().putString(key, manifest.transferId).apply()
                                        activeManifest = manifest
                                        InstaBoxStagingWork.enqueue(context, manifest.transferId, entry.relativePath)
                                        status = "Đã xếp transfer vào WorkManager. Tiến trình tiếp tục khi rời Model Hub; Android vẫn quyết định lịch chạy nền."
                                    } catch (error: Exception) {
                                        status = error.message ?: "Không thể xếp transfer nền."
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        ) { Text("Chạy transfer nền") }
                        if (savedManifest?.isStagedOnInstaBox == true) {
                            OutlinedButton(
                                enabled = connected && !busy,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    busy = true
                                    activeSourceSha = entry.sha256
                                    activeManifest = savedManifest
                                    status = "Đang kiểm tra lại dữ liệu staging trên InstaBox…"
                                    transferJob = scope.launch {
                                        try {
                                            val verification = InstaBoxClient.verifyStagedTransfer(context, savedManifest)
                                            require(verification.success) { verification.summary }
                                            status = verification.summary
                                        } catch (error: Exception) {
                                            status = error.message ?: "Không thể xác minh dữ liệu staging."
                                        } finally {
                                            busy = false
                                            transferJob = null
                                        }
                                    }
                                }
                            ) { Text("Xác minh lại trên InstaBox") }
                        }
                    }
                    HorizontalDivider()
                }
            }
            activeManifest?.let { manifest ->
                val fraction = (manifest.acknowledgedBytes.toDouble() / manifest.totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
                Text("${manifest.chunks.count { it.state == InstaBoxStagingChunkState.INSTA_BOX_ACKNOWLEDGED }} / ${manifest.chunks.size} chunk · ${String.format(java.util.Locale.US, "%.1f", fraction * 100)}%", fontSize = 10.sp)
            }
            Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}


@Composable
private fun ModelIntelligencePanel() {
    var repoId by remember { mutableStateOf("Qwen/Qwen3-4B") }
    var report by remember { mutableStateOf<ModelIntelligenceReport?>(null) }
    var benchmarkReport by remember { mutableStateOf<ReasoningBenchmarkReport?>(null) }
    var status by remember { mutableStateOf("Phân tích metadata và chat template. Không tải trọng số model.") }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("MODEL INTELLIGENCE ANALYZER", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Text("Kiểm tra khả năng reasoning", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = repoId, onValueChange = { repoId = it; report = null; benchmarkReport = null },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Hugging Face model ID") }
            )
            Button(
                enabled = !busy && ModelFileCatalog.isValidRepoId(repoId.trim()),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    status = "Đang đọc model card, config và tokenizer template…"
                    scope.launch {
                        runCatching { HuggingFaceModelIntelligenceClient.inspect(repoId.trim(), context) }
                            .onSuccess { report = it; status = "Đã phân tích metadata. Đây không phải benchmark năng lực thực tế." }
                            .onFailure { status = it.message ?: "Không thể phân tích model." }
                        busy = false
                    }
                }
            ) { Text(if (busy) "Đang phân tích…" else "Phân tích model") }
            report?.let { result ->
                Text(result.classification.displayName, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("Kiến trúc: ${result.architectures.ifEmpty { listOf("Chưa xác định") }.joinToString()}", fontSize = 12.sp)
                Text("Template suy luận: ${if (result.thinkingTemplateDetected) "Có dấu hiệu hỗ trợ" else "Chưa phát hiện"}", fontSize = 12.sp)
                Text("GGUF: ${if (result.hasGgufTag) "Có dấu hiệu tệp/tag GGUF" else "Chưa xác nhận"}", fontSize = 12.sp)
                result.evidence.forEach { Text("• $it", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(result.warning, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            val route = InferenceRouterStore.config(context)
            val routeReady = route.baseUrl.isNotBlank() && route.modelId.isNotBlank()
            Button(
                enabled = !busy && routeReady,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    status = "Đang chạy 4 bài thử qua inference route đã cấu hình…"
                    scope.launch {
                        runCatching { InferenceRouter.reasoningBenchmark(context, route) }
                            .onSuccess {
                                benchmarkReport = it
                                status = "Benchmark hoàn tất. Kết quả chỉ phản ánh 4 bài thử ngắn này."
                            }
                            .onFailure {
                                status = it.message ?: "Không thể chạy benchmark reasoning."
                            }
                        busy = false
                    }
                }
            ) { Text(if (busy) "Đang chạy…" else "Chạy benchmark reasoning") }
            if (!routeReady) {
                Text("Hãy cấu hình và kiểm tra inference endpoint trong Inference Router trước.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            benchmarkReport?.let { result ->
                Text("KẾT QUẢ: ${result.correctCount}/${result.totalCount} đúng (${result.scorePercent}%)", fontWeight = FontWeight.Bold)
                Text("Model: ${result.modelId}", fontSize = 11.sp)
                result.items.forEach { item ->
                    val mark = if (item.correct) "✓" else "✗"
                    val actual = item.actualAnswer.ifBlank { "Không trả ANSWER" }
                    Text(
                        "$mark ${item.id}: $actual (đáp án: ${item.expectedAnswer})",
                        fontSize = 11.sp,
                        color = if (item.correct) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    )
                }
                Text("Bài thử nhỏ, không phải chứng nhận năng lực reasoning tổng quát.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(status, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
    var selectedFile by remember { mutableStateOf(ModelHubStore.selectedFile(context)) }
    var selectedFileSize by remember { mutableStateOf(ModelHubStore.selectedFileSize(context)) }
    var selectedFileSha by remember { mutableStateOf(ModelHubStore.selectedFileSha256(context)) }
    val downloadWorkName = remember(selected, selectedFile) { ModelDownloadWork.uniqueName(selected, selectedFile) }
    var downloadMessage by remember(downloadWorkName) { mutableStateOf("") }
    val downloadWorkInfos by remember(downloadWorkName) {
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkLiveData(downloadWorkName)
    }.observeAsState(initial = emptyList())
    val downloadWorkInfo = downloadWorkInfos.firstOrNull()
    val downloadWorkState = downloadWorkInfo?.state
    val downloadBusy = downloadWorkState == WorkInfo.State.ENQUEUED ||
        downloadWorkState == WorkInfo.State.RUNNING || downloadWorkState == WorkInfo.State.BLOCKED
    val progressData = if (downloadWorkState == WorkInfo.State.SUCCEEDED) {
        downloadWorkInfo?.outputData
    } else {
        downloadWorkInfo?.progress
    }
    val downloadProgress = progressData?.let { data ->
        ModelDownloadProgress(
            data.getLong(ModelDownloadWorker.KEY_DOWNLOADED_BYTES, 0L),
            data.getLong(ModelDownloadWorker.KEY_TOTAL_BYTES, -1L).takeIf { it >= 0L }
        )
    }
    val downloadStatus = downloadMessage.ifBlank {
        when (downloadWorkState) {
            WorkInfo.State.ENQUEUED -> "Đang chờ kết nối mạng để tải model…"
            WorkInfo.State.BLOCKED -> "Tác vụ đang chờ lượt chạy."
            WorkInfo.State.RUNNING -> "Đang tải model trong nền…"
            WorkInfo.State.SUCCEEDED -> "Đã tải và xác minh SHA-256. File nằm trong vùng lưu trữ riêng của ứng dụng."
            WorkInfo.State.FAILED -> downloadWorkInfo?.outputData?.getString(ModelDownloadWorker.KEY_ERROR) ?: "Tải model thất bại."
            WorkInfo.State.CANCELLED -> "Đã tạm dừng. Có thể bấm tiếp tục để tải phần còn thiếu."
            else -> "Chưa tải file model."
        }
    }
    var fileCatalogs by remember { mutableStateOf<Map<String, List<HubModelFile>>>(emptyMap()) }
    var fileLoading by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fileErrors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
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
                Text("Tìm model trên Hugging Face Hub. Chọn model sẽ lưu cấu hình trong ứng dụng.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        }
        item { ModelIntelligencePanel() }
        item { ModelLibraryPanel(context) }
        item { ModelTransferPanel(context) }
        item { LlamaCppRuntimePanel(context) }
        item { InferenceRouterPanel(context) }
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
                                            status = "Tìm thấy ${it.size} repository phù hợp."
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
                        if (selectedFile.isNotBlank()) Text("File: $selectedFile", fontSize = 12.sp)
                        else Text("Chưa chọn file cụ thể.", fontSize = 12.sp)
                        Text("SHA-256: ${selectedFileSha.ifBlank { "Chưa có" }}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(downloadStatus, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        downloadProgress?.let { progress ->
                            val fraction = progress.fraction
                            if (fraction != null) {
                                LinearProgressIndicator(progress = fraction.toFloat(), modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            Text(
                                "${String.format(java.util.Locale.US, "%.2f", progress.downloadedBytes / 1_000_000_000.0)} GB" +
                                    (progress.totalBytes?.let { " / ${String.format(java.util.Locale.US, "%.2f", it / 1_000_000_000.0)} GB" } ?: ""),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    if (downloadBusy) {
                                        WorkManager.getInstance(context).cancelUniqueWork(downloadWorkName)
                                    } else {
                                        if (!ModelDownloadPolicy.isSha256(selectedFileSha)) {
                                            downloadMessage = "File chưa có SHA-256 từ Hugging Face, không thể xác minh an toàn."
                                        } else {
                                            downloadMessage = ""
                                            ModelDownloadWork.enqueue(
                                                context, selected, "main", selectedFile,
                                                selectedFileSize, selectedFileSha
                                            )
                                        }
                                    }
                                },
                                enabled = selected.isNotBlank() && selectedFile.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (downloadBusy) "Tạm dừng" else "Tải / tiếp tục")
                            }
                        }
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
                        Text(if (installConfig.engine == ModelEngine.LLAMA_CPP) "GGUF" else "MODEL", fontSize = 10.sp, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.Bold)
                    }
                    val relevantTags = model.tags.filter { it.contains("qwen", true) || it.contains("gguf", true) || it.contains("license", true) }.take(4)
                    if (relevantTags.isNotEmpty()) {
                        Text(relevantTags.joinToString(" · "), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                if (model.id !in fileLoading) {
                                    fileLoading = fileLoading + model.id
                                    fileErrors = fileErrors - model.id
                                    scope.launch {
                                        runCatching { HuggingFaceHubClient.listFiles(model.id, context) }
                                            .onSuccess { loaded -> fileCatalogs = fileCatalogs + (model.id to loaded) }
                                            .onFailure { error -> fileErrors = fileErrors + (model.id to (error.message ?: "Không đọc được danh sách file.")) }
                                        fileLoading = fileLoading - model.id
                                    }
                                }
                            },
                            enabled = model.id !in fileLoading,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (model.id in fileLoading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            else Text("Xem file")
                        }
                        OutlinedButton(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/${model.id}")))
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("Xem kho") }
                        Button(
                            onClick = {
                                val changedRepo = selected != model.id
                                ModelHubStore.select(context, model.id)
                                selected = model.id
                                if (changedRepo) {
                                    selectedFile = ""
                                    selectedFileSize = null
                                    selectedFileSha = ""
                                }
                                status = "Đã chọn kho ${model.id}. Hãy chọn file cụ thể trước khi tải."
                            },
                            enabled = !downloadBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text(if (selected == model.id) "Đã chọn kho" else "Chọn kho") }
                    }
                    fileErrors[model.id]?.let { error ->
                        Text(error, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                    }
                    fileCatalogs[model.id]?.let { allFiles ->
                        val compatible = ModelFileCatalog.compatible(allFiles, installConfig)
                        Text("FILE TƯƠNG THÍCH: ${compatible.size}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                        if (compatible.isEmpty()) {
                            Text(
                                if (installConfig.engine == ModelEngine.LLAMA_CPP)
                                    "Kho này không có file GGUF khớp ${installConfig.quantization.name}. Chọn quantization khác hoặc kho khác."
                                else "Không tìm thấy file trọng số thuộc định dạng được hỗ trợ.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            compatible.take(30).forEach { candidate ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(candidate.path, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            candidate.sizeBytes?.let { String.format(java.util.Locale.US, "%.2f GB", it / 1_000_000_000.0) } ?: "Kích thước chưa rõ",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        enabled = !downloadBusy,
                                        onClick = {
                                        ModelHubStore.selectFile(context, candidate)
                                        ModelHubStore.select(context, model.id)
                                        selected = model.id
                                        selectedFile = candidate.path
                                        selectedFileSize = candidate.sizeBytes
                                        selectedFileSha = candidate.sha256.orEmpty()
                                        status = "Đã chọn file ${candidate.path}. Sẵn sàng tải nếu có SHA-256."
                                    }) {
                                        Text(if (selected == model.id && selectedFile == candidate.path) "Đã chọn" else "Chọn")
                                    }
                                }
                                HorizontalDivider()
                            }
                            if (compatible.size > 30) Text("Đang hiển thị 30/${compatible.size} file phù hợp.", fontSize = 10.sp)
                        }
                    }
                }
            }
        }
        item {
            Text(
                "Tìm repository, chọn file và tải trực tiếp về vùng lưu trữ riêng. Runtime llama.cpp và chuyển tiếp file sang InstaBox sẽ được nối ở các bước tiếp theo.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
