package ai.overmind.app

import android.content.Context

object ToolPermissionStore {
    private const val PREFS = "overmind_tool_permissions"

    fun isAllowed(context: Context, role: String, tool: String): Boolean {
        val key = "${role}_${tool.replace('.', '_')}"
        val defaultValue = when (tool) {
            "workspace.list", "workspace.read", "workspace.search" -> true
            "workspace.write" -> role == "builder"
            "web.search" -> false
            else -> false
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(key, defaultValue)
    }

    fun setAllowed(context: Context, role: String, tool: String, allowed: Boolean) {
        require(role in setOf("commander", "researcher", "builder", "critic"))
        require(tool in setOf("workspace.list", "workspace.read", "workspace.search", "workspace.write", "web.search"))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("${role}_${tool.replace('.', '_')}", allowed)
            .apply()
    }

    fun canUseWebSearch(context: Context): Boolean =
        isAllowed(context, "researcher", "web.search")
}
