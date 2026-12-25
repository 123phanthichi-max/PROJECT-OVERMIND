package ai.overmind.app

import android.content.Context

object ToolPermissionStore {
    private const val PREFS = "overmind_tool_permissions"
    private val validRoles = setOf("commander", "researcher", "builder", "critic")
    private val validTools = setOf(
        "workspace.list", "workspace.read", "workspace.search",
        "workspace.write", "workspace.append", "web.search", "web.open",
        "workspace.info", "workspace.copy", "workspace.rename", "workspace.delete",
        "workspace.replace", "workspace.insert_line", "workspace.remove_line", "workspace.stats",
        "workspace.format_text", "workspace.find_once", "workspace.count_matches", "workspace.toc", "workspace.validate_markdown", "workspace.merge_files", "workspace.split_file", "workspace.create_template",
        "workspace.heading_outline", "workspace.extract_links", "workspace.extract_code", "workspace.word_frequency", "workspace.sort_lines", "workspace.unique_lines", "workspace.reverse_lines", "workspace.prefix_lines", "workspace.suffix_lines", "workspace.filter_lines", "workspace.compare_files", "workspace.backup", "workspace.remove_blank_lines",
        "commander.plan.create", "commander.checklist.create", "commander.risk.create", "commander.handoff.create",
        "web.search_news", "web.search_academic", "web.search_official", "web.search_github", "web.search_reddit", "web.search_docs", "web.search_tutorials", "web.search_videos", "web.search_vietnamese", "web.search_english", "web.search_recent", "web.search_comparison", "web.search_reviews", "web.search_definitions", "web.search_security", "web.search_opensource",
        "instabox.status", "instabox.exec", "instabox.files.list", "instabox.files.read", "instabox.files.write", "instabox.resources", "instabox.project.inspect", "instabox.files.search",
        "instabox.browser.start", "instabox.browser.open", "instabox.browser.tools", "instabox.browser.call", "instabox.browser.watch"
    )

    fun isAllowed(context: Context, role: String, tool: String): Boolean {
        // Fail closed for unknown roles/tools. Common read tools are shared only
        // by the four registered agents, never by arbitrary callers such as chat.
        if (role !in validRoles || tool !in validTools) return false
        val key = "${role}_${tool.replace('.', '_')}"
        val defaultValue = when (tool) {
            "workspace.list", "workspace.read", "workspace.search" -> true
            "workspace.write", "workspace.append", "workspace.copy", "workspace.rename", "workspace.delete",
            "workspace.replace", "workspace.insert_line", "workspace.remove_line", "workspace.merge_files",
            "workspace.split_file", "workspace.create_template", "workspace.extract_code", "workspace.sort_lines",
            "workspace.unique_lines", "workspace.reverse_lines", "workspace.prefix_lines", "workspace.suffix_lines",
            "workspace.filter_lines", "workspace.backup", "workspace.remove_blank_lines" -> false
            "workspace.info", "workspace.stats", "workspace.find_once",
            "workspace.count_matches", "workspace.toc", "workspace.validate_markdown",
            "workspace.heading_outline", "workspace.extract_links", "workspace.word_frequency",
            "workspace.compare_files" -> role == "builder"
            "workspace.format_text" -> false
            "workspace.delete" -> false
            "commander.plan.create", "commander.checklist.create", "commander.risk.create", "commander.handoff.create" -> role == "commander"
            "web.search", "web.open" -> false
            "web.search_news", "web.search_academic", "web.search_official", "web.search_github", "web.search_reddit", "web.search_docs", "web.search_tutorials", "web.search_videos", "web.search_vietnamese", "web.search_english", "web.search_recent", "web.search_comparison", "web.search_reviews", "web.search_definitions", "web.search_security", "web.search_opensource" -> false
            "instabox.status", "instabox.exec", "instabox.files.list", "instabox.files.read", "instabox.files.write", "instabox.resources", "instabox.project.inspect", "instabox.files.search",
            "instabox.browser.start", "instabox.browser.open", "instabox.browser.tools", "instabox.browser.call", "instabox.browser.watch" -> false
            else -> false
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(key, defaultValue)
    }

    fun setAllowed(context: Context, role: String, tool: String, allowed: Boolean) {
        require(role in validRoles) { "Unknown agent role." }
        require(tool in validTools) { "Unknown tool." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("${role}_${tool.replace('.', '_')}", allowed)
            .apply()
    }

    fun canUseWebSearch(context: Context): Boolean =
        isAllowed(context, "researcher", "web.search")
}
