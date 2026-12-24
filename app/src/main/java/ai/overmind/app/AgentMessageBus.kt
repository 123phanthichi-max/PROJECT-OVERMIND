package ai.overmind.app

import android.content.Context
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AgentBusMessage(
    val id: String,
    val missionId: String,
    val sender: String,
    val recipient: String,
    val content: String,
    val createdAt: Long
)

data class BoardTask(
    val id: String,
    val missionId: String,
    val title: String,
    val assignee: String,
    val source: String = "Commander plan",
    val approved: Boolean,
    val completed: Boolean,
    val createdAt: Long,
    val running: Boolean = false,
    val result: String = "",
    val error: String = ""
)

/**
 * On-device message bus and dynamic task board.
 *
 * Messages are stored in one private app file per mission; tasks are scoped to
 * missions and stored in private app preferences. This is an auditable local
 * hand-off log, not a remote multi-device message broker.
 */
object AgentMessageBus {
    private const val PREFS = "overmind_agent_bus"
    private const val KEY_MESSAGES = "messages"
    private const val KEY_TASKS = "tasks"
    private const val MAX_MESSAGES_PER_MISSION = 160
    private const val MAX_MESSAGE_FILE_BYTES = 2 * 1024 * 1024
    private const val MAX_TASKS = 900
    private val roles = setOf("Commander", "Researcher", "Builder", "Critic", "User", "Swarm")

    @Synchronized
    fun publish(
        context: Context,
        missionId: String,
        sender: String,
        recipient: String,
        content: String
    ): AgentBusMessage {
        require(missionId.isNotBlank())
        require(sender in roles && recipient in roles)
        val message = AgentBusMessage(
            id = UUID.randomUUID().toString(),
            missionId = missionId,
            sender = sender,
            recipient = recipient,
            content = content.take(
                if (sender == "User" && recipient == "Swarm" && content.startsWith("Bắt đầu mission: ")) 12000 else 1800
            ),
            createdAt = System.currentTimeMillis()
        )
        val items = readMissionMessages(context, missionId).toMutableList()
        items.add(message)
        writeMissionMessages(context, missionId, items.takeLast(MAX_MESSAGES_PER_MISSION))
        return message
    }

    @Synchronized
    fun messages(context: Context, missionId: String): List<AgentBusMessage> =
        readMissionMessages(context, missionId).sortedBy { it.createdAt }

    @Synchronized
    fun latestMission(context: Context): Pair<String, String>? {
        val directory = File(context.filesDir, "agent_bus_messages")
        val fromFiles = directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.firstNotNullOfOrNull { file ->
                val missionId = file.nameWithoutExtension
                val transcript = runCatching { readMissionMessages(context, missionId) }
                    .getOrDefault(emptyList())
                transcript.firstOrNull()?.let { missionId to missionNameFrom(transcript) }
            }
        if (fromFiles != null) return fromFiles

        // Older app versions stored every mission's messages in one preference.
        // Recover the most recently active mission from that legacy collection.
        val legacy = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES, null)
        if (legacy.isNullOrBlank() || legacy.toByteArray(Charsets.UTF_8).size > MAX_MESSAGE_FILE_BYTES) return null
        val legacyMessages = readMessages(legacy)
        val latestLegacyMessage = legacyMessages.maxByOrNull { it.createdAt }
        return latestLegacyMessage?.let { message ->
            message.missionId to missionNameFrom(legacyMessages.filter { it.missionId == message.missionId })
        }
    }

    private fun missionNameFrom(messages: List<AgentBusMessage>): String =
        messages.firstOrNull {
            it.sender == "User" && it.content.startsWith("Bắt đầu mission: ")
        }?.content?.removePrefix("Bắt đầu mission: ")?.trim().orEmpty()

    private fun messageFile(context: Context, missionId: String): File {
        require(missionId.matches(Regex("^[A-Za-z0-9_-]{1,80}$"))) { "Mission ID không hợp lệ." }
        return File(File(context.filesDir, "agent_bus_messages"), "$missionId.json")
    }

    private fun readMissionMessages(context: Context, missionId: String): List<AgentBusMessage> {
        val file = messageFile(context, missionId)
        if (file.isFile) {
            if (file.length() > MAX_MESSAGE_FILE_BYTES) {
                val backup = File(file.parentFile, file.name + ".oversize.bak")
                if (!backup.exists()) runCatching { file.copyTo(backup, overwrite = false) }
                return readLegacyMissionMessages(context, missionId)
            }
            val raw = file.readText(Charsets.UTF_8)
            val array = runCatching { JSONArray(raw) }.getOrNull()
            if (array == null) {
                val backup = File(file.parentFile, file.name + ".corrupt.bak")
                if (!backup.exists()) runCatching { file.copyTo(backup, overwrite = false) }
                return readLegacyMissionMessages(context, missionId)
            }
            val decoded = readMessages(raw)
            if (decoded.size < array.length()) {
                val backup = File(file.parentFile, file.name + ".partial.bak")
                if (!backup.exists()) runCatching { file.copyTo(backup, overwrite = false) }
                // Recover any older records still available in the legacy store.
                return (readLegacyMissionMessages(context, missionId) + decoded)
                    .distinctBy { it.id }
                    .sortedBy { it.createdAt }
                    .takeLast(MAX_MESSAGES_PER_MISSION)
            }
            return decoded
        }
        return readLegacyMissionMessages(context, missionId)
    }

    private fun readLegacyMissionMessages(context: Context, missionId: String): List<AgentBusMessage> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val legacy = prefs.getString(KEY_MESSAGES, null)
        if (legacy.isNullOrBlank()) return emptyList()
        if (legacy.toByteArray(Charsets.UTF_8).size > MAX_MESSAGE_FILE_BYTES) {
            if (!prefs.contains("messages_oversize_backup")) {
                prefs.edit().putString("messages_oversize_backup", legacy).apply()
            }
            return emptyList()
        }
        val array = runCatching { JSONArray(legacy) }.getOrNull()
        if (array == null) {
            if (!prefs.contains("messages_corrupt_backup")) {
                prefs.edit().putString("messages_corrupt_backup", legacy).apply()
            }
            return emptyList()
        }
        val decoded = readMessages(legacy)
        if (decoded.size < array.length() && !prefs.contains("messages_partial_backup")) {
            prefs.edit().putString("messages_partial_backup", legacy).apply()
        }
        return decoded.filter { it.missionId == missionId }
    }

    private fun writeMissionMessages(context: Context, missionId: String, messages: List<AgentBusMessage>) {
        val target = messageFile(context, missionId)
        val directory = target.parentFile ?: error("Không thể xác định thư mục Message Bus.")
        if (!directory.exists() && !directory.mkdirs()) error("Không thể tạo thư mục Message Bus.")
        val temporary = File(directory, target.name + ".tmp")
        temporary.writeText(encodeMessages(messages).toString(), Charsets.UTF_8)
        try {
            java.nio.file.Files.move(temporary.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(temporary.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    @Synchronized
    fun ensureTasks(
        context: Context,
        missionId: String,
        initialTasks: List<MissionTask>
    ): List<BoardTask> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).toMutableList()
        val existing = all.filter { it.missionId == missionId }
        val seenIds = existing.mapTo(mutableSetOf()) { it.id }
        // Merge missing seed records instead of treating any partial mission record
        // as proof that the entire task list was persisted. Existing user decisions,
        // results and running states are never overwritten. Duplicate seed IDs are
        // discarded in the same pass.
        val missing = initialTasks
            .asSequence()
            .filter { it.id.isNotBlank() && seenIds.add(it.id) }
            .take((30 - existing.size).coerceAtLeast(0))
            .map { task ->
                BoardTask(
                    id = task.id,
                    missionId = missionId,
                    title = task.title.take(180),
                    assignee = task.assignee,
                    source = task.source,
                    approved = task.approved,
                    completed = false,
                    createdAt = System.currentTimeMillis()
                )
            }
            .toList()
        if (missing.isNotEmpty()) saveTasks(prefs, all + missing)
        return (existing + missing).sortedBy { it.createdAt }
    }

    @Synchronized
    fun proposeTask(
        context: Context,
        missionId: String,
        title: String,
        assignee: String
    ): BoardTask {
        require(missionId.isNotBlank())
        require(title.isNotBlank() && title.length <= 180)
        require(assignee in setOf("Commander", "Researcher", "Builder", "Critic"))
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).toMutableList()
        require(all.count { it.missionId == missionId } < 30) {
            "Mỗi nhiệm vụ chỉ được có tối đa 30 task."
        }
        val task = BoardTask(
            id = UUID.randomUUID().toString(),
            missionId = missionId,
            title = title.trim(),
            assignee = assignee,
            source = "User proposal",
            approved = false,
            completed = false,
            createdAt = System.currentTimeMillis()
        )
        saveTasks(prefs, all + task)
        publish(context, missionId, "User", "Commander", "Đề xuất task mới: [${task.assignee}] ${task.title}")
        return task
    }

    @Synchronized
    fun approveTask(context: Context, missionId: String, taskId: String): List<BoardTask> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = readTasks(prefs.getString(KEY_TASKS, null))
        val target = current.firstOrNull { it.missionId == missionId && it.id == taskId }
        if (target != null && !target.approved && !target.completed && !target.running) {
            val all = current.map { task ->
                if (task.missionId == missionId && task.id == taskId) {
                    task.copy(approved = true, running = true, result = "", error = "")
                } else task
            }
            saveTasks(prefs, all)
            publish(context, missionId, "User", target.assignee, "Người dùng đã duyệt và giao task: ${target.title}")
            return all.filter { it.missionId == missionId }.sortedBy { it.createdAt }
        }
        return current.filter { it.missionId == missionId }.sortedBy { it.createdAt }
    }

    @Synchronized
    fun startTask(context: Context, missionId: String, taskId: String): List<BoardTask> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).map { task ->
            if (task.missionId == missionId && task.id == taskId &&
                task.approved && !task.completed && !task.running) {
                task.copy(running = true, result = "", error = "")
            } else task
        }
        saveTasks(prefs, all)
        return all.filter { it.missionId == missionId }.sortedBy { it.createdAt }
    }

    @Synchronized
    fun recoverInterruptedTasks(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).map { task ->
            if (task.running) {
                task.copy(
                    running = false,
                    result = "",
                    error = "Ứng dụng đã đóng trước khi agent hoàn tất. Một thao tác Workspace có thể đã được áp dụng một phần; hãy kiểm tra tệp trước khi chạy lại."
                )
            } else task
        }
        saveTasks(prefs, all)
    }

    @Synchronized
    fun finishTask(
        context: Context,
        missionId: String,
        taskId: String,
        result: String = "",
        error: String = ""
    ): List<BoardTask> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).map { task ->
            if (task.missionId == missionId && task.id == taskId && task.approved && task.running) {
                task.copy(
                    running = false,
                    completed = error.isBlank(),
                    result = result.take(5000),
                    error = error.take(500)
                )
            } else task
        }
        saveTasks(prefs, all)
        return all.filter { it.missionId == missionId }.sortedBy { it.createdAt }
    }

    @Synchronized
    fun setCompleted(
        context: Context,
        missionId: String,
        taskId: String,
        completed: Boolean
    ): List<BoardTask> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = readTasks(prefs.getString(KEY_TASKS, null)).map { task ->
            if (task.missionId == missionId && task.id == taskId && task.approved && !task.running) {
                task.copy(completed = completed)
            } else task
        }
        saveTasks(prefs, all)
        return all.filter { it.missionId == missionId }.sortedBy { it.createdAt }
    }

    fun tasks(context: Context, missionId: String): List<BoardTask> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TASKS, null)
        return readTasks(raw).filter { it.missionId == missionId }.sortedBy { it.createdAt }
    }

    @Synchronized
    fun deleteMission(context: Context, missionId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawMessages = prefs.getString(KEY_MESSAGES, null)
        val rawTasks = prefs.getString(KEY_TASKS, null)
        if (!rawMessages.isNullOrBlank()) {
            val array = runCatching { JSONArray(rawMessages) }.getOrNull()
            if ((array == null || array.length() != readMessages(rawMessages).size) &&
                !prefs.contains("messages_corrupt_backup")) {
                prefs.edit().putString("messages_corrupt_backup", rawMessages).apply()
            }
        }
        if (!rawTasks.isNullOrBlank()) {
            val array = runCatching { JSONArray(rawTasks) }.getOrNull()
            if ((array == null || array.length() != readTasks(rawTasks).size) &&
                !prefs.contains("tasks_corrupt_backup")) {
                prefs.edit().putString("tasks_corrupt_backup", rawTasks).apply()
            }
        }
        val messages = readMessages(rawMessages)
            .filterNot { it.missionId == missionId }
        val currentTasks = readTasks(rawTasks)
        require(currentTasks.none { it.missionId == missionId && it.running }) {
            "Không thể xóa mission khi task của nó đang chạy."
        }
        val tasks = currentTasks.filterNot { it.missionId == missionId }
        val transcript = messageFile(context, missionId)
        if (transcript.exists() && !transcript.delete()) {
            error("Không thể xóa nhật ký Message Bus của mission.")
        }
        prefs.edit()
            .putString(KEY_MESSAGES, encodeMessages(messages).toString())
            .putString(KEY_TASKS, encodeTasks(tasks).toString())
            .apply()
    }

    private fun saveTasks(
        prefs: android.content.SharedPreferences,
        tasks: List<BoardTask>
    ) {
        val raw = prefs.getString(KEY_TASKS, null)
        if (!raw.isNullOrBlank()) {
            val array = runCatching { JSONArray(raw) }.getOrNull()
            val malformed = array == null || array.length() != readTasks(raw).size
            if (malformed && !prefs.contains("tasks_corrupt_backup")) {
                prefs.edit().putString("tasks_corrupt_backup", raw).apply()
            }
        }
        prefs.edit().putString(KEY_TASKS, encodeTasks(tasks.takeLast(MAX_TASKS)).toString()).apply()
    }

    private fun readMessages(raw: String?): List<AgentBusMessage> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        AgentBusMessage(
                            id = item.optString("id"),
                            missionId = item.optString("missionId"),
                            sender = item.optString("sender"),
                            recipient = item.optString("recipient"),
                            content = item.optString("content"),
                            createdAt = item.optLong("createdAt")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun readTasks(raw: String?): List<BoardTask> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        BoardTask(
                            id = item.optString("id"),
                            missionId = item.optString("missionId"),
                            title = item.optString("title"),
                            assignee = item.optString("assignee"),
                            source = item.optString("source", "Commander plan"),
                            approved = item.optBoolean("approved"),
                            completed = item.optBoolean("completed"),
                            createdAt = item.optLong("createdAt"),
                            running = item.optBoolean("running"),
                            result = item.optString("result"),
                            error = item.optString("error")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeMessages(items: List<AgentBusMessage>) = JSONArray().apply {
        items.forEach { item ->
            put(
                JSONObject()
                    .put("id", item.id)
                    .put("missionId", item.missionId)
                    .put("sender", item.sender)
                    .put("recipient", item.recipient)
                    .put("content", item.content)
                    .put("createdAt", item.createdAt)
            )
        }
    }

    private fun encodeTasks(items: List<BoardTask>) = JSONArray().apply {
        items.forEach { item ->
            put(
                JSONObject()
                    .put("id", item.id)
                    .put("missionId", item.missionId)
                    .put("title", item.title)
                    .put("assignee", item.assignee)
                    .put("source", item.source)
                    .put("approved", item.approved)
                    .put("completed", item.completed)
                    .put("createdAt", item.createdAt)
                    .put("running", item.running)
                    .put("result", item.result)
                    .put("error", item.error)
            )
        }
    }
}
