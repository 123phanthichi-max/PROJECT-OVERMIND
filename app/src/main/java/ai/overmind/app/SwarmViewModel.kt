package ai.overmind.app

import android.app.Application
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the active mission independently of the Swarm tab's composition.
 * The ViewModel survives tab navigation and Activity configuration changes.
 */

data class UserChatMessage(
    val id: Long,
    val text: String,
    val fromUser: Boolean,
    val time: String
)

internal object CreditStore {
    const val STARTER_CREDITS = 1000
    private const val PREFS = "overmind_credits"
    private const val KEY_BALANCE = "balance"
    private const val KEY_USED = "used"

    @Synchronized
    fun snapshot(context: Context): Pair<Int, Int> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_BALANCE)) {
            prefs.edit().putInt(KEY_BALANCE, STARTER_CREDITS).putInt(KEY_USED, 0).apply()
        }
        return prefs.getInt(KEY_BALANCE, STARTER_CREDITS) to prefs.getInt(KEY_USED, 0)
    }

    @Synchronized
    fun charge(context: Context, amount: Int): Pair<Int, Int> {
        val safeAmount = amount.coerceAtLeast(0)
        val (balance, used) = snapshot(context)
        val nextBalance = (balance - safeAmount).coerceAtLeast(0)
        val nextUsed = (used.toLong() + safeAmount.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BALANCE, nextBalance)
            .putInt(KEY_USED, nextUsed)
            .apply()
        return nextBalance to nextUsed
    }

    @Synchronized
    fun chargeExact(context: Context, amount: Int): Boolean {
        val safeAmount = amount.coerceAtLeast(0)
        val (balance, used) = snapshot(context)
        if (balance < safeAmount) return false
        val nextUsed = (used.toLong() + safeAmount.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BALANCE, balance - safeAmount)
            .putInt(KEY_USED, nextUsed)
            .commit()
    }
}

private object UserChatStore {
    private const val PREFS = "overmind_user_chat"
    private const val KEY_MESSAGES = "messages"
    private const val KEY_CORRUPT_BACKUP = "messages_corrupt_backup"

    fun load(context: Context): List<UserChatMessage> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MESSAGES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            var skippedRecord = false
            val decoded = buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index)
                    if (item == null) {
                        skippedRecord = true
                        continue
                    }
                    val text = item.optString("text")
                    if (text.isNotBlank()) add(
                        UserChatMessage(
                            id = item.optLong("id", System.currentTimeMillis() + index),
                            text = text.take(12000),
                            fromUser = item.optBoolean("fromUser"),
                            time = item.optString("time", "")
                        )
                    ) else skippedRecord = true
                }
            }
            if (skippedRecord && !prefs.contains(KEY_CORRUPT_BACKUP)) {
                prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
            }
            decoded.takeLast(160)
        } catch (_: Exception) {
            if (!prefs.contains(KEY_CORRUPT_BACKUP)) {
                prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
            }
            emptyList()
        }
    }

    fun save(context: Context, messages: List<UserChatMessage>) {
        val array = JSONArray()
        messages.takeLast(160).forEach { message ->
            array.put(
                JSONObject()
                    .put("id", message.id)
                    .put("text", message.text.take(12000))
                    .put("fromUser", message.fromUser)
                    .put("time", message.time)
            )
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MESSAGES, null)
        if (!raw.isNullOrBlank() && runCatching { JSONArray(raw) }.isFailure &&
            !prefs.contains(KEY_CORRUPT_BACKUP)) {
            prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
        }
        prefs.edit().putString(KEY_MESSAGES, array.toString()).apply()
    }
}

class SwarmViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext get() = getApplication<Application>()

    val chatMessages = mutableStateListOf<UserChatMessage>()
    var chatDraft by mutableStateOf("")
    // In-memory only: survives tab changes through the ViewModel, never enters saved state.
    var apiKeyDraft by mutableStateOf("")
    var apiTesting by mutableStateOf(false)
        private set
    var apiTestMessage by mutableStateOf("")
        private set
    var apiTestSuccess by mutableStateOf(false)
        private set

    fun clearApiTestResult() {
        if (!apiTesting) {
            apiTestMessage = ""
            apiTestSuccess = false
        }
    }

    fun testApiConnection() {
        if (apiTesting) return
        apiTesting = true
        apiTestMessage = "Đang kiểm tra endpoint /models..."
        apiTestSuccess = false
        viewModelScope.launch {
            try {
                val result = ApiCompatibleClient.testConnection(appContext)
                apiTestSuccess = result.isSuccess
                apiTestMessage = result.fold(
                    { it },
                    { it.message ?: "Không thể kết nối API." }
                )
            } finally {
                apiTesting = false
            }
        }
    }

    var creditBalance by mutableStateOf(CreditStore.STARTER_CREDITS)
        private set
    var creditsUsed by mutableStateOf(0)
        private set

    private fun refreshCreditMeter() {
        val snapshot = CreditStore.snapshot(appContext)
        creditBalance = snapshot.first
        creditsUsed = snapshot.second
    }

    val agentVault = mutableStateListOf<AgentDefinition>()
    var agentFactoryBusy by mutableStateOf(false)
        private set
    var agentFactoryStatus by mutableStateOf("")
        private set

    fun insertAgentMention(agent: AgentDefinition) {
        val mention = "@${agent.name}"
        chatDraft = if (chatDraft.isBlank()) "$mention " else chatDraft.trimEnd() + " $mention "
    }

    fun deleteAgent(agentId: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { AgentVaultStore.delete(appContext, agentId) }
            if (deleted) {
                agentVault.clear()
                agentVault.addAll(withContext(Dispatchers.IO) { AgentVaultStore.list(appContext) })
                agentFactoryStatus = "Đã xóa agent khỏi Agent Vault. Credit đã sử dụng không được hoàn lại."
            } else {
                agentFactoryStatus = "Không thể xóa agent hoặc agent không còn tồn tại."
            }
        }
    }

    fun createAgentFromTask(task: String) {
        val request = task.trim().take(6000)
        if (request.isBlank() || agentFactoryBusy) return
        refreshCreditMeter()
        if (creditBalance < 50) {
            agentFactoryStatus = "Không đủ 50 CR. Chưa gọi model và chưa tạo agent."
            return
        }
        if (agentVault.size >= 30) {
            agentFactoryStatus = "Agent Vault đã đạt giới hạn 30 chuyên gia."
            return
        }
        agentFactoryBusy = true
        agentFactoryStatus = "Commander đang thiết kế chuyên gia..."
        viewModelScope.launch {
            try {
                val route = AgentRouteStore.get(appContext, "commander")
                val raw = ApiCompatibleClient.chat(
                    context = appContext,
                    history = listOf("user" to request),
                    systemPrompt = AgentIdentityBoundary.apply("""
                        Bạn là Dynamic Agent Factory của PROJECT-OVERMIND.
                        Tạo một chuyên gia AI hẹp, hữu ích và an toàn dựa trên mục tiêu người dùng.
                        Chỉ trả về một JSON object hợp lệ, không markdown:
                        {"name":"Tên ngắn","description":"Năng lực và phạm vi","systemPrompt":"Chỉ dẫn hệ thống đầy đủ"}
                        Không yêu cầu API key, thông tin bí mật, quyền truy cập thiết bị hoặc quyền thực thi công cụ.
                        Chuyên gia chỉ được tư vấn và phân tích trong hội thoại, không tự tuyên bố đã thao tác.
                        Tên tối đa 32 ký tự; description tối đa 240 ký tự; systemPrompt tối đa 6000 ký tự.
                        Chỉ dẫn phải từ chối yêu cầu nguy hiểm, bất hợp pháp hoặc xâm phạm riêng tư.
                    """.trimIndent()),
                    route = route
                )
                val cleaned = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                val first = cleaned.indexOf('{')
                val last = cleaned.lastIndexOf('}')
                require(first >= 0 && last > first) { "Factory không trả về JSON hợp lệ." }
                val json = JSONObject(cleaned.substring(first, last + 1))
                val definition = AgentDefinition(
                    id = java.util.UUID.randomUUID().toString(),
                    name = json.optString("name").trim().take(32),
                    description = json.optString("description").trim().take(240),
                    systemPrompt = json.optString("systemPrompt").trim().take(6000),
                    providerId = route.providerId,
                    model = route.model,
                    createdAt = System.currentTimeMillis()
                )
                require(definition.name.isNotBlank() && definition.description.isNotBlank() &&
                    definition.systemPrompt.length >= 80) {
                    "Hồ sơ agent thiếu tên, mô tả hoặc chỉ dẫn đủ rõ."
                }
                val result = withContext(Dispatchers.IO) {
                    AgentVaultStore.createWithCredit(appContext, definition)
                }
                when (result) {
                    AgentVaultCreateResult.Created -> {
                        agentVault.clear()
                        agentVault.addAll(withContext(Dispatchers.IO) { AgentVaultStore.list(appContext) })
                        refreshCreditMeter()
                        agentFactoryStatus = "Đã tạo ${definition.name}. Đã trừ 50 CR."
                    }
                    AgentVaultCreateResult.InsufficientCredits -> {
                        agentFactoryStatus = "Không đủ 50 CR. Agent chưa được lưu và không bị trừ credit."
                    }
                    AgentVaultCreateResult.DuplicateName -> {
                        agentFactoryStatus = "Tên agent đã tồn tại. Hãy tạo chuyên gia với tên khác."
                    }
                    AgentVaultCreateResult.VaultFull -> {
                        agentFactoryStatus = "Agent Vault đã đạt giới hạn 30 chuyên gia."
                    }
                    AgentVaultCreateResult.SaveFailed -> {
                        agentFactoryStatus = "Không thể lưu agent. Không trừ credit."
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                agentFactoryStatus = "Không tạo được agent: ${error.message ?: "Lỗi không xác định"}"
            } finally {
                agentFactoryBusy = false
            }
        }
    }

    var chatBusy by mutableStateOf(false)
        private set

    private var chatGeneration = 0L
    private var chatJob: Job? = null
    private val chatSaveMutex = Mutex()
    private var chatSaveRevision = 0L
    private var persistedChatRevision = 0L

    private fun persistChatHistory() {
        val snapshot = chatMessages.toList()
        val revision = ++chatSaveRevision
        viewModelScope.launch(Dispatchers.IO) {
            chatSaveMutex.withLock {
                if (revision <= persistedChatRevision) return@withLock
                UserChatStore.save(appContext, snapshot)
                persistedChatRevision = revision
            }
        }
    }

    private fun trimChatHistory() {
        while (chatMessages.size > 160) chatMessages.removeAt(0)
    }

    private fun nextChatMessageId(): Long {
        val previous = chatMessages.lastOrNull()?.id ?: 0L
        return maxOf(System.currentTimeMillis(), previous + 1L)
    }

    private fun buildChatContext(): List<Pair<String, String>> {
        var remaining = 80_000
        val recent = mutableListOf<Pair<String, String>>()
        for (message in chatMessages.asReversed()) {
            if (remaining <= 0) break
            val content = message.text.take(remaining)
            recent += (if (message.fromUser) "user" else "assistant") to content
            remaining -= content.length
        }
        return recent.asReversed()
    }

    private val chatSystemPrompt = """
        Bạn là bộ định tuyến hội thoại của PROJECT-OVERMIND.
        Người dùng chỉ tương tác với một khung chat duy nhất. Bạn là Commander và quyết định:
        - mode="chat": câu hỏi thông thường, giải thích, trò chuyện, tư vấn hoặc yêu cầu chưa cần đội agent thực thi.
        - mode="mission": người dùng yêu cầu thực hiện công việc có nhiều bước, nghiên cứu chuyên sâu,
          tạo/chỉnh sửa sản phẩm, kiểm tra dự án, hoặc sử dụng các agent/công cụ.
        Khi mode="mission", giữ nguyên yêu cầu người dùng trong trường mission, không tự bịa phạm vi.
        Khi mode="chat", viết câu trả lời tiếng Việt tự nhiên trong trường reply.
        Chỉ xuất một JSON object hợp lệ, không Markdown, không code fence:
        {"mode":"chat","reply":"...","mission":""}
        hoặc
        {"mode":"mission","reply":"Tôi đang giao việc cho nhóm...","mission":"..."}
        Không xuất tool marker. Không tuyên bố đã thực thi; đây chỉ là bước phân loại.
        Nếu không chắc yêu cầu có cần thực thi hay không, chọn mode="chat".
    """.trimIndent()

    fun startNewUserChat() {
        chatGeneration += 1
        chatJob?.cancel()
        chatJob = null
        chatBusy = false
        chatMessages.clear()
        chatMessages.add(
            UserChatMessage(
                id = nextChatMessageId(),
                text = "Cuộc trò chuyện mới đã sẵn sàng. Bạn muốn bắt đầu từ đâu?",
                fromUser = false,
                time = "BÂY GIỜ"
            )
        )
        chatDraft = ""
        persistChatHistory()
    }

    private fun appendAssistantChatMessage(text: String, label: String = "") {
        chatMessages.add(
            UserChatMessage(
                id = nextChatMessageId(),
                text = text.take(12000),
                fromUser = false,
                time = label.ifBlank { android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis()).toString() }
            )
        )
        trimChatHistory()
        persistChatHistory()
    }

    private fun parseConversationDecision(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val first = cleaned.indexOf('{')
        val last = cleaned.lastIndexOf('}')
        if (first < 0 || last <= first) return null
        return runCatching { JSONObject(cleaned.substring(first, last + 1)) }
            .getOrNull()
            ?.takeIf { it.optString("mode") in setOf("chat", "mission") }
    }

    private suspend fun executeUnifiedMission(missionDraft: String): String {
        val mission = missionDraft.trim().take(12000)
        require(mission.isNotBlank()) { "Nhiệm vụ đang trống." }
        require(!running && activeTaskRuns == 0) {
            "Nhóm agent đang xử lý một nhiệm vụ khác. Hãy đợi nhiệm vụ hiện tại hoàn tất."
        }
        running = true
        activeMissionName = mission
        errorMessage = ""
        outcome = null
        completedTaskIds = emptySet()
        stages.clear()
        busMessages.clear()
        boardTasks.clear()
        return try {
            val completedOutcome = AgentOrchestrator.runMission(
                context = appContext,
                mission = mission,
                onMessage = { message ->
                    busMessages.add(message)
                    while (busMessages.size > 160) busMessages.removeAt(0)
                }
            ) { update ->
                val index = stages.indexOfFirst { it.id == update.id }
                if (index >= 0) stages[index] = update else stages.add(update)
            }
            outcome = completedOutcome
            completedTaskIds = emptySet()
            boardTasks.clear()
            val persistedTasks = withContext(Dispatchers.IO) {
                AgentMessageBus.ensureTasks(appContext, completedOutcome.missionId, completedOutcome.tasks)
            }
            boardTasks.addAll(persistedTasks)
            withContext(Dispatchers.IO) {
                MissionStore.save(appContext, completedOutcome, completedTaskIds)
            }
            refreshCreditMeter()
            missionHistory.removeAll { it.outcome.missionId == completedOutcome.missionId }
            missionHistory.add(0, StoredMission(completedOutcome, emptySet(), System.currentTimeMillis()))
            while (missionHistory.size > 30) {
                val expired = missionHistory.removeAt(missionHistory.lastIndex)
                withContext(Dispatchers.IO) {
                    AgentMessageBus.deleteMission(appContext, expired.outcome.missionId)
                }
            }
            val approvedCount = completedOutcome.tasks.count { it.approved }
            "Đội agent đã hoàn tất lượt xử lý.\n\n${completedOutcome.synthesis}\n\nTask được tạo: ${completedOutcome.tasks.size} (đã duyệt: $approvedCount).\nMã mission: ${completedOutcome.missionId}"
        } finally {
            running = false
        }
    }

    fun sendUserChatMessage() {
        val message = chatDraft.trim().take(12000)
        if (message.isEmpty() || chatBusy) return
        chatMessages.add(
            UserChatMessage(
                id = nextChatMessageId(),
                text = message,
                fromUser = true,
                time = android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis()).toString()
            )
        )
        chatDraft = ""
        trimChatHistory()
        persistChatHistory()

        val memoryResponse = try {
            UserMemoryStore.applyExplicitCommand(appContext, message)
        } catch (error: Exception) {
            "Yêu cầu bộ nhớ bị từ chối: ${error.message ?: "nội dung không hợp lệ"}"
        }
        if (memoryResponse != null) {
            appendAssistantChatMessage(memoryResponse)
            return
        }

        val selectedAgent = AgentVaultStore.resolveMention(agentVault.toList(), message)
        chatBusy = true
        val requestGeneration = chatGeneration
        val history = buildChatContext()
        chatJob = viewModelScope.launch {
            try {
                if (selectedAgent != null) {
                    val (agent, agentPrompt) = selectedAgent
                    val agentHistory = history.dropLast(1) + ("user" to agentPrompt)
                    val agentReply = ApiCompatibleClient.chat(
                        context = appContext,
                        history = agentHistory,
                        systemPrompt = AgentIdentityBoundary.apply(agent.systemPrompt),
                        route = AgentModelRoute(agent.providerId, agent.model)
                    )
                    if (requestGeneration != chatGeneration) return@launch
                    appendAssistantChatMessage("${agent.name} · ${agent.model}\n\n$agentReply")
                    return@launch
                }
                val route = AgentRouteStore.get(appContext, "commander")
                val rawDecision = ApiCompatibleClient.chat(
                    context = appContext,
                    history = history,
                    systemPrompt = AgentIdentityBoundary.apply(chatSystemPrompt),
                    route = route
                )
                if (requestGeneration != chatGeneration) return@launch
                val decision = parseConversationDecision(rawDecision)
                if (decision == null) {
                    val safeText = if (AgentToolRegistry.hasToolRequest(rawDecision)) {
                        AgentToolRegistry.removeToolRequestLines(rawDecision)
                    } else rawDecision
                    appendAssistantChatMessage(
                        safeText.ifBlank { "Commander chưa trả về kết quả có cấu trúc. Hãy thử diễn đạt lại yêu cầu." }
                    )
                    return@launch
                }

                when (decision.optString("mode")) {
                    "chat" -> {
                        val reply = decision.optString("reply").ifBlank {
                            "Tôi chưa hiểu rõ yêu cầu. Bạn có thể diễn đạt lại không?"
                        }
                        appendAssistantChatMessage(reply)
                    }
                    "mission" -> {
                        val mission = decision.optString("mission").ifBlank { message }
                        val acknowledgement = decision.optString("reply")
                            .ifBlank { "Tôi đang điều phối nhóm agent xử lý yêu cầu này." }
                        appendAssistantChatMessage("$acknowledgement\n\nĐang làm việc trong Agent Room…", "ĐANG ĐIỀU PHỐI")
                        val result = executeUnifiedMission(mission)
                        appendAssistantChatMessage(result)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (requestGeneration != chatGeneration) return@launch
                errorMessage = error.message ?: "Không thể hoàn thành yêu cầu."
                appendAssistantChatMessage(
                    "Chưa thể hoàn thành yêu cầu: ${error.message ?: "Lỗi không xác định"}. Không có kết quả thực thi nào được xác nhận."
                , "EXECUTION ERROR")
            } finally {
                if (requestGeneration == chatGeneration) {
                    chatBusy = false
                    chatJob = null
                }
            }
        }
    }

    var running by mutableStateOf(false)
    var activeMissionName by mutableStateOf("")
    var errorMessage by mutableStateOf("")
    var outcome by mutableStateOf<MissionOutcome?>(null)
    val stages = mutableStateListOf<AgentStage>()
    var completedTaskIds by mutableStateOf(setOf<String>())
    val missionHistory = mutableStateListOf<StoredMission>()
    val busMessages = mutableStateListOf<AgentBusMessage>()
    val boardTasks = mutableStateListOf<BoardTask>()
    var newTaskTitle by mutableStateOf("")
    var taskAssignee by mutableStateOf("Builder")
    var assigneeMenuExpanded by mutableStateOf(false)
    var activeTaskRuns by mutableStateOf(0)
        private set
    private val activeTaskCounts = mutableMapOf<String, Int>()

    init {
        refreshCreditMeter()
        agentVault.addAll(AgentVaultStore.list(appContext))
        AgentMessageBus.recoverInterruptedTasks(appContext)
        missionHistory.addAll(MissionStore.loadAll(appContext))
        val latestBusMission = AgentMessageBus.latestMission(appContext)
        val storedMission = latestBusMission?.let { (missionId, _) ->
            missionHistory.firstOrNull { it.outcome.missionId == missionId }
        } ?: if (latestBusMission == null) missionHistory.firstOrNull() else null

        if (latestBusMission != null) {
            val (missionId, missionName) = latestBusMission
            outcome = storedMission?.outcome
            activeMissionName = storedMission?.outcome?.mission ?: missionName.ifBlank { "Mission chưa hoàn tất" }
            completedTaskIds = storedMission?.completedTaskIds ?: emptySet()
            busMessages.addAll(AgentMessageBus.messages(appContext, missionId).takeLast(160))
            boardTasks.addAll(
                AgentMessageBus.ensureTasks(appContext, missionId, storedMission?.outcome?.tasks.orEmpty())
                    .map { it.copy(completed = it.id in completedTaskIds || it.completed) }
            )
            if (storedMission == null) {
                errorMessage = "Đã khôi phục nhật ký của một mission chưa có báo cáo hoàn tất. Nhật ký vẫn được giữ trong Room; mission không tự chạy lại."
            }
        } else {
            missionHistory.firstOrNull()?.let { latest ->
                outcome = latest.outcome
                activeMissionName = latest.outcome.mission
                completedTaskIds = latest.completedTaskIds
                busMessages.addAll(AgentMessageBus.messages(appContext, latest.outcome.missionId).takeLast(160))
                boardTasks.addAll(
                    AgentMessageBus.ensureTasks(appContext, latest.outcome.missionId, latest.outcome.tasks)
                        .map { it.copy(completed = it.id in latest.completedTaskIds || it.completed) }
                )
            }
        }
        chatMessages.addAll(UserChatStore.load(appContext))
        if (chatMessages.isEmpty()) {
            chatMessages.add(
                UserChatMessage(
                    id = 1L,
                    text = "Xin chào! Tôi là OVERMIND. Bạn chỉ cần nói điều mình muốn làm. Tôi sẽ tự quyết định khi nào cần gọi đội agent, phối hợp công cụ được cấp và đưa kết quả trở lại cuộc trò chuyện. Hãy cấu hình API để bắt đầu.",
                    fromUser = false,
                    time = "BÂY GIỜ"
                )
            )
            persistChatHistory()
        }
    }

    fun startMission(missionDraft: String) {
        val mission = missionDraft.trim()
        if (mission.isBlank() || running) return
        if (activeTaskRuns > 0) {
            errorMessage = "Hãy đợi các agent hoàn tất task hiện tại trước khi khởi chạy mission mới."
            return
        }

        running = true
        activeMissionName = mission
        errorMessage = ""
        outcome = null
        completedTaskIds = emptySet()
        stages.clear()
        busMessages.clear()
        boardTasks.clear()

        viewModelScope.launch {
            try {
                val completedOutcome = AgentOrchestrator.runMission(
                    context = appContext,
                    mission = mission,
                    onMessage = { message ->
                        busMessages.add(message)
                        while (busMessages.size > 160) busMessages.removeAt(0)
                    }
                ) { update ->
                    val index = stages.indexOfFirst { it.id == update.id }
                    if (index >= 0) stages[index] = update else stages.add(update)
                }
                outcome = completedOutcome
                completedTaskIds = emptySet()
                boardTasks.clear()
                val persistedTasks = withContext(Dispatchers.IO) {
                    AgentMessageBus.ensureTasks(appContext, completedOutcome.missionId, completedOutcome.tasks)
                }
                boardTasks.addAll(persistedTasks)
                withContext(Dispatchers.IO) {
                    MissionStore.save(appContext, completedOutcome, completedTaskIds)
                }
                missionHistory.removeAll { it.outcome.missionId == completedOutcome.missionId }
                missionHistory.add(0, StoredMission(completedOutcome, emptySet(), System.currentTimeMillis()))
                while (missionHistory.size > 30) {
                    val expired = missionHistory.removeAt(missionHistory.lastIndex)
                    withContext(Dispatchers.IO) {
                        AgentMessageBus.deleteMission(appContext, expired.outcome.missionId)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                errorMessage = error.message ?: "Nhiệm vụ thất bại."
            } finally {
                running = false
                refreshCreditMeter()
            }
        }
    }

    fun restoreMission(stored: StoredMission) {
        if (running) {
            errorMessage = "Hãy đợi mission hiện tại hoàn tất trước khi khôi phục mission khác."
            return
        }
        if (activeTaskCounts.keys.any { it != stored.outcome.missionId }) {
            errorMessage = "Hãy đợi agent hoàn tất task trước khi chuyển sang mission khác."
            return
        }
        outcome = stored.outcome
        activeMissionName = stored.outcome.mission
        completedTaskIds = stored.completedTaskIds
        busMessages.clear()
        busMessages.addAll(AgentMessageBus.messages(appContext, stored.outcome.missionId).takeLast(160))
        boardTasks.clear()
        boardTasks.addAll(
            AgentMessageBus.ensureTasks(appContext, stored.outcome.missionId, stored.outcome.tasks)
                .map { it.copy(completed = it.id in stored.completedTaskIds || it.completed) }
        )
        errorMessage = ""
        stages.clear()
        newTaskTitle = ""
    }

    fun deleteMission(missionId: String) {
        if (activeTaskCounts.containsKey(missionId)) {
            errorMessage = "Không thể xóa mission khi agent vẫn đang thực thi task."
            return
        }
        try {
            AgentMessageBus.deleteMission(appContext, missionId)
            MissionStore.delete(appContext, missionId)
        } catch (error: Exception) {
            errorMessage = error.message ?: "Không thể xóa mission an toàn."
            return
        }
        missionHistory.removeAll { it.outcome.missionId == missionId }
        if (outcome?.missionId == missionId) {
            outcome = null
            activeMissionName = ""
            completedTaskIds = emptySet()
            boardTasks.clear()
            busMessages.clear()
            stages.clear()
        }
    }

    fun setTaskCompleted(missionId: String, taskId: String, completed: Boolean) {
        val updated = AgentMessageBus.setCompleted(appContext, missionId, taskId, completed)
        boardTasks.clear()
        boardTasks.addAll(updated)

        // Reflect the state that was actually accepted by the task store. A running
        // or unapproved task may reject the requested toggle; never mark it complete
        // in the mission archive merely because the UI callback fired.
        val persistedTask = updated.firstOrNull { it.id == taskId } ?: return
        val historyIndex = missionHistory.indexOfFirst { it.outcome.missionId == missionId }
        // The task board is the source of truth for task-level completion. Rebuild
        // the set from its persisted snapshot so an earlier interrupted archive
        // update cannot silently drop another task's completed state.
        val persistedIds = updated.asSequence()
            .filter { it.approved && it.completed && !it.running }
            .mapTo(mutableSetOf()) { it.id }

        if (outcome?.missionId == missionId) completedTaskIds = persistedIds
        MissionStore.updateTaskCompletion(appContext, missionId, persistedIds)
        if (historyIndex >= 0) {
            missionHistory[historyIndex] = missionHistory[historyIndex].copy(completedTaskIds = persistedIds)
        }
    }

    fun approveTask(missionId: String, taskId: String) {
        val wasApproved = boardTasks.firstOrNull { it.id == taskId }?.approved == true
        boardTasks.clear()
        boardTasks.addAll(AgentMessageBus.approveTask(appContext, missionId, taskId))
        busMessages.clear()
        busMessages.addAll(AgentMessageBus.messages(appContext, missionId).takeLast(160))
        val task = boardTasks.firstOrNull { it.id == taskId }
        if (!wasApproved && task?.running == true) executeTask(task)
    }

    fun retryTask(missionId: String, taskId: String) {
        val current = boardTasks.firstOrNull { it.id == taskId } ?: return
        if (current.running || current.completed || !current.approved) return
        boardTasks.clear()
        boardTasks.addAll(AgentMessageBus.startTask(appContext, missionId, taskId))
        val task = boardTasks.firstOrNull { it.id == taskId } ?: return
        if (task.running) executeTask(task)
    }

    private fun executeTask(task: BoardTask) {
        val mission = outcome?.takeIf { it.missionId == task.missionId }?.mission ?: run {
            val error = "Không tìm thấy nhiệm vụ gốc để cung cấp ngữ cảnh cho agent."
            boardTasks.clear()
            boardTasks.addAll(AgentMessageBus.finishTask(appContext, task.missionId, task.id, error = error))
            return
        }
        activeTaskRuns += 1
        activeTaskCounts[task.missionId] = (activeTaskCounts[task.missionId] ?: 0) + 1
        viewModelScope.launch {
            try {
                val result = AgentOrchestrator.runApprovedTask(
                    context = appContext,
                    missionId = task.missionId,
                    mission = mission,
                    taskId = task.id,
                    taskTitle = task.title,
                    assignee = task.assignee,
                    onMessage = { message ->
                        busMessages.add(message)
                        while (busMessages.size > 160) busMessages.removeAt(0)
                    },
                    onStageChanged = { stage ->
                        val index = stages.indexOfFirst { it.id == stage.id }
                        if (index >= 0) stages[index] = stage else stages.add(stage)
                    }
                )
                boardTasks.clear()
                boardTasks.addAll(AgentMessageBus.finishTask(appContext, task.missionId, task.id, result = result))
                val persistedIds = boardTasks.asSequence()
                    .filter { it.approved && it.completed && !it.running }
                    .mapTo(mutableSetOf()) { it.id }
                if (outcome?.missionId == task.missionId) completedTaskIds = persistedIds
                MissionStore.updateTaskCompletion(appContext, task.missionId, persistedIds)
                val historyIndex = missionHistory.indexOfFirst { it.outcome.missionId == task.missionId }
                if (historyIndex >= 0) {
                    missionHistory[historyIndex] = missionHistory[historyIndex].copy(completedTaskIds = persistedIds)
                }
            } catch (cancelled: CancellationException) {
                boardTasks.clear()
                boardTasks.addAll(
                    AgentMessageBus.finishTask(
                        appContext, task.missionId, task.id,
                        error = "Lượt thực thi đã bị hủy."
                    )
                )
                throw cancelled
            } catch (error: Exception) {
                val message = error.message ?: "Agent không thể hoàn thành task."
                boardTasks.clear()
                boardTasks.addAll(
                    AgentMessageBus.finishTask(appContext, task.missionId, task.id, error = message)
                )
                busMessages.add(
                    AgentMessageBus.publish(
                        appContext, task.missionId, "Swarm", "Commander",
                        "Task thất bại: ${task.title}. $message"
                    )
                )
            } finally {
                activeTaskRuns = (activeTaskRuns - 1).coerceAtLeast(0)
                refreshCreditMeter()
                val remaining = (activeTaskCounts[task.missionId] ?: 1) - 1
                if (remaining <= 0) activeTaskCounts.remove(task.missionId)
                else activeTaskCounts[task.missionId] = remaining
            }
        }
    }

    fun proposeTask(missionId: String) {
        try {
            val task = AgentMessageBus.proposeTask(appContext, missionId, newTaskTitle, taskAssignee)
            boardTasks.add(task)
            busMessages.addAll(AgentMessageBus.messages(appContext, missionId).takeLast(1))
            newTaskTitle = ""
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            errorMessage = error.message ?: "Không thể tạo task."
        }
    }
}
