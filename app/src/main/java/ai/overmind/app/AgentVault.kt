package ai.overmind.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class AgentDefinition(
    val id: String,
    val name: String,
    val description: String,
    val systemPrompt: String,
    val providerId: String,
    val model: String,
    val createdAt: Long
)

enum class AgentVaultCreateResult {
    Created,
    InsufficientCredits,
    DuplicateName,
    VaultFull,
    SaveFailed
}

/**
 * Local, bounded store for user-created specialist agents.
 * Dynamic agents are chat-only: no tool permissions are granted by this vault.
 */
object AgentVaultStore {
    private const val PREFS = "overmind_agent_vault"
    private const val KEY_AGENTS = "agents"
    private const val MAX_AGENTS = 30

    @Synchronized
    fun list(context: Context): List<AgentDefinition> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_AGENTS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until minOf(array.length(), MAX_AGENTS)) {
                    val item = array.optJSONObject(index) ?: continue
                    val agent = AgentDefinition(
                        id = item.optString("id"),
                        name = item.optString("name").trim().take(32),
                        description = item.optString("description").trim().take(240),
                        systemPrompt = item.optString("systemPrompt").trim().take(6000),
                        providerId = item.optString("providerId"),
                        model = item.optString("model").trim().take(160),
                        createdAt = item.optLong("createdAt")
                    )
                    if (agent.id.isNotBlank() && agent.name.isNotBlank() &&
                        agent.systemPrompt.isNotBlank() &&
                        ApiProviders.all.any { it.id == agent.providerId } &&
                        agent.model.isNotBlank()) add(agent)
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun createWithCredit(context: Context, agent: AgentDefinition): AgentVaultCreateResult {
        require(agent.name.isNotBlank() && agent.name.length <= 32)
        require(agent.description.isNotBlank() && agent.description.length <= 240)
        require(agent.systemPrompt.length in 80..6000)
        require(agent.model.isNotBlank() && agent.model.length <= 160)
        require(ApiProviders.all.any { it.id == agent.providerId })

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val oldRaw = prefs.getString(KEY_AGENTS, null)
        val current = list(context)
        if (current.any { it.name.trim().lowercase(Locale.ROOT) == agent.name.trim().lowercase(Locale.ROOT) }) {
            return AgentVaultCreateResult.DuplicateName
        }
        if (current.size >= MAX_AGENTS) return AgentVaultCreateResult.VaultFull

        val next = JSONArray()
        current.forEach { next.put(it.toJson()) }
        next.put(agent.toJson())
        if (!prefs.edit().putString(KEY_AGENTS, next.toString()).commit()) {
            return AgentVaultCreateResult.SaveFailed
        }

        // Persist the agent first, then atomically debit. If the debit fails,
        // restore the previous vault snapshot so no free agent is created.
        if (!CreditStore.chargeExact(context, 50)) {
            val rollback = prefs.edit()
            if (oldRaw == null) rollback.remove(KEY_AGENTS) else rollback.putString(KEY_AGENTS, oldRaw)
            rollback.commit()
            return AgentVaultCreateResult.InsufficientCredits
        }
        return AgentVaultCreateResult.Created
    }

    @Synchronized
    fun delete(context: Context, agentId: String): Boolean {
        require(agentId.isNotBlank() && agentId.length <= 80)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = list(context)
        if (current.none { it.id == agentId }) return false
        val next = JSONArray()
        current.filterNot { it.id == agentId }.forEach { next.put(it.toJson()) }
        return prefs.edit().putString(KEY_AGENTS, next.toString()).commit()
    }

    @Synchronized
    fun resolveMention(agents: List<AgentDefinition>, message: String): Pair<AgentDefinition, String>? {
        val match = agents.sortedByDescending { it.name.length }.firstNotNullOfOrNull { agent ->
            val token = "@${agent.name}"
            val index = message.indexOf(token, ignoreCase = true)
            if (index < 0) return@firstNotNullOfOrNull null
            val end = index + token.length
            if (end < message.length && !message[end].isWhitespace() && message[end] !in ".,:;!?") {
                return@firstNotNullOfOrNull null
            }
            agent to (message.substring(0, index) + " " + message.substring(end)).trim()
        } ?: return null
        if (match.second.isBlank()) return null
        return match
    }

    private fun AgentDefinition.toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("systemPrompt", systemPrompt)
        .put("providerId", providerId)
        .put("model", model)
        .put("createdAt", createdAt)
}