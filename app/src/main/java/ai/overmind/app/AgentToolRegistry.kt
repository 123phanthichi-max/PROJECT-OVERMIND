package ai.overmind.app

import android.content.Context
import org.json.JSONObject
import java.io.File

data class AgentToolResult(
    val toolName: String,
    val success: Boolean,
    val summary: String
) {
    fun auditLine(): String = "[TOOL ${if (success) "SUCCESS" else "BLOCKED"}] $toolName: $summary"
}

/**
 * Explicit allowlist for model-requested tools.
 * All file access is confined to the app-private Overmind workspace.
 */
object AgentToolRegistry {
    private const val MARKER = "OVERMIND_TOOL:"
    private const val MAX_FILE_BYTES = 64 * 1024
    private const val MAX_FILES = 50
    private val safeName = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$")

    private val commonTools = listOf(
        """{"name":"workspace.list","description":"List files in the private workspace","arguments":{}}""",
        """{"name":"workspace.read","description":"Read a workspace file","arguments":{"filename":"example.md"}}""",
        """{"name":"workspace.search","description":"Search text in workspace files","arguments":{"query":"keyword"}}"""
    )

    fun instructionsFor(role: String): String {
        val tools = commonTools.toMutableList()
        if (role == "builder") {
            tools += """{"name":"workspace.write","description":"Create a new text or Markdown file. Existing files cannot be overwritten.","arguments":{"filename":"deliverable.md","content":"file contents"}}"""
        }
        return """
            CÔNG CỤ OVERMIND ĐƯỢC CẤP CHO VAI TRÒ $role:
            ${tools.joinToString("\n")}
            Nếu thật sự cần dùng một công cụ, hãy trả về đúng một dòng theo mẫu:
            $MARKER{"name":"workspace.list","arguments":{}}
            Chỉ yêu cầu một công cụ mỗi lượt. Không đặt yêu cầu công cụ trong dấu markdown.
            Chỉ dùng tên công cụ trong danh sách được cấp. Không giả vờ công cụ đã chạy.
            Nếu không cần công cụ, trả lời bình thường. Workspace là vùng tệp riêng của ứng dụng,
            không phải toàn bộ bộ nhớ điện thoại. Không có quyền terminal hoặc Internet search.
        """.trimIndent()
    }

    fun executeRequested(context: Context, role: String, modelOutput: String): AgentToolResult? {
        val requestLine = modelOutput.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith(MARKER) } ?: return null

        return try {
            val request = JSONObject(requestLine.removePrefix(MARKER).trim())
            val name = request.optString("name")
            val args = request.optJSONObject("arguments") ?: JSONObject()
            val allowed = when (role) {
                "builder" -> setOf("workspace.list", "workspace.read", "workspace.search", "workspace.write")
                "commander", "researcher", "critic" -> setOf("workspace.list", "workspace.read", "workspace.search")
                else -> emptySet()
            }
            if (name !in allowed) {
                return AgentToolResult(name.ifBlank { "unknown" }, false, "Vai trò $role không được cấp công cụ này.")
            }
            when (name) {
                "workspace.list" -> listFiles(context)
                "workspace.read" -> readFile(context, args.optString("filename"))
                "workspace.search" -> searchFiles(context, args.optString("query"))
                "workspace.write" -> writeFile(context, args.optString("filename"), args.optString("content"))
                else -> AgentToolResult(name, false, "Công cụ không tồn tại.")
            }
        } catch (error: Exception) {
            AgentToolResult("invalid_request", false, error.message ?: "Yêu cầu công cụ không hợp lệ.")
        }
    }

    fun hasToolRequest(modelOutput: String): Boolean =
        modelOutput.lineSequence().any { it.trim().startsWith(MARKER) }

    private fun workspace(context: Context): File {
        val root = File(context.filesDir, "overmind_workspace")
        if (!root.exists() && !root.mkdirs()) error("Không thể tạo Workspace.")
        return root.canonicalFile
    }

    private fun resolve(context: Context, filename: String): File {
        require(safeName.matches(filename) && !filename.startsWith(".")) {
            "Tên tệp không hợp lệ. Chỉ dùng chữ, số, dấu chấm, gạch ngang và gạch dưới."
        }
        val root = workspace(context)
        val target = File(root, filename).canonicalFile
        require(target.parentFile == root) { "Đường dẫn nằm ngoài Workspace." }
        return target
    }

    private fun listFiles(context: Context): AgentToolResult {
        val files = workspace(context).listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.name }
            .orEmpty()
        val summary = if (files.isEmpty()) "Workspace hiện chưa có tệp."
        else files.joinToString("\n") { "${it.name} (${it.length()} bytes)" }
        return AgentToolResult("workspace.list", true, summary)
    }

    private fun readFile(context: Context, filename: String): AgentToolResult {
        val file = resolve(context, filename)
        require(file.isFile) { "Không tìm thấy tệp $filename." }
        require(file.length() <= MAX_FILE_BYTES) { "Tệp vượt giới hạn đọc 64 KB." }
        return AgentToolResult("workspace.read", true, file.readText(Charsets.UTF_8))
    }

    private fun searchFiles(context: Context, query: String): AgentToolResult {
        require(query.isNotBlank()) { "Từ khóa tìm kiếm đang trống." }
        val needle = query.trim().take(120)
        val matches = workspace(context).listFiles()
            ?.filter { it.isFile && it.length() <= MAX_FILE_BYTES }
            .orEmpty()
            .flatMap { file ->
                file.readLines(Charsets.UTF_8).mapIndexedNotNull { index, line ->
                    if (line.contains(needle, ignoreCase = true)) "${file.name}:${index + 1}: ${line.take(240)}" else null
                }
            }
            .take(40)
        val summary = if (matches.isEmpty()) "Không tìm thấy nội dung khớp '$needle'."
        else matches.joinToString("\n")
        return AgentToolResult("workspace.search", true, summary)
    }

    private fun writeFile(context: Context, filename: String, content: String): AgentToolResult {
        val file = resolve(context, filename)
        require(content.isNotBlank()) { "Nội dung tệp đang trống." }
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_FILE_BYTES) { "Tệp vượt giới hạn 64 KB." }
        val existingCount = workspace(context).listFiles()?.count { it.isFile } ?: 0
        require(file.exists() || existingCount < MAX_FILES) { "Workspace đã đạt giới hạn $MAX_FILES tệp." }
        require(!file.exists()) { "Tệp đã tồn tại. Builder không được ghi đè tệp cũ." }
        require(file.createNewFile()) { "Không thể tạo tệp mới." }
        return try {
            file.writeText(content, Charsets.UTF_8)
            AgentToolResult("workspace.write", true, "Đã tạo ${file.name} (${file.length()} bytes) trong Workspace.")
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }
}
