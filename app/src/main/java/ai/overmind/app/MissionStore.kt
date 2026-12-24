package ai.overmind.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class StoredMission(
    val outcome: MissionOutcome,
    val completedTaskIds: Set<String>,
    val createdAt: Long
)

/**
 * Small on-device mission archive backed by private SharedPreferences.
 * Stores mission outputs and task completion state. No network or API calls.
 */
object MissionStore {
    private const val PREFS = "overmind_mission_archive"
    private const val KEY_MISSIONS = "missions"
    private const val KEY_CORRUPT_BACKUP = "missions_corrupt_backup"
    private const val MAX_MISSIONS = 30

    fun loadAll(context: Context): List<StoredMission> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MISSIONS, null) ?: return emptyList()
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
                    val mission = decode(item)
                    if (mission == null) skippedRecord = true else add(mission)
                }
            }
            if (skippedRecord && !prefs.contains(KEY_CORRUPT_BACKUP)) {
                prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
            }
            decoded.sortedByDescending { it.createdAt }
        } catch (_: Exception) {
            if (!prefs.contains(KEY_CORRUPT_BACKUP)) {
                prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
            }
            emptyList()
        }
    }

    fun save(
        context: Context,
        outcome: MissionOutcome,
        completedTaskIds: Set<String> = emptySet()
    ) {
        val current = loadAll(context).filterNot { it.outcome.missionId == outcome.missionId }
        val updated = StoredMission(outcome, completedTaskIds, System.currentTimeMillis())
        write(context, (listOf(updated) + current).take(MAX_MISSIONS))
    }

    fun updateTaskCompletion(
        context: Context,
        missionId: String,
        completedTaskIds: Set<String>
    ) {
        val current = loadAll(context)
        val updated = current.map {
            if (it.outcome.missionId == missionId) it.copy(completedTaskIds = completedTaskIds) else it
        }
        write(context, updated)
    }

    fun delete(context: Context, missionId: String) {
        write(context, loadAll(context).filterNot { it.outcome.missionId == missionId })
    }

    private fun write(context: Context, missions: List<StoredMission>) {
        val array = JSONArray()
        missions.take(MAX_MISSIONS).forEach { array.put(encode(it)) }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MISSIONS, null)
        if (!raw.isNullOrBlank() && runCatching { JSONArray(raw) }.isFailure && !prefs.contains(KEY_CORRUPT_BACKUP)) {
            prefs.edit().putString(KEY_CORRUPT_BACKUP, raw).apply()
        }
        prefs.edit().putString(KEY_MISSIONS, array.toString()).apply()
    }

    private fun encode(stored: StoredMission): JSONObject {
        val result = stored.outcome
        val tasks = JSONArray()
        result.tasks.forEach { task ->
            tasks.put(
                JSONObject()
                    .put("id", task.id)
                    .put("title", task.title)
                    .put("assignee", task.assignee)
                    .put("source", task.source)
                    .put("approved", task.approved)
            )
        }
        val completed = JSONArray()
        stored.completedTaskIds.forEach { taskId -> completed.put(taskId) }

        return JSONObject()
            .put("missionId", result.missionId)
            .put("mission", result.mission)
            .put("plan", result.plan)
            .put("research", result.research)
            .put("build", result.build)
            .put("review", result.review)
            .put("revision", result.revision)
            .put("synthesis", result.synthesis)
            .put("finalOutput", result.finalOutput)
            .put("tasks", tasks)
            .put("completedTaskIds", completed)
            .put("createdAt", stored.createdAt)
    }

    private fun decode(item: JSONObject): StoredMission? {
        return try {
            val tasksJson = item.optJSONArray("tasks") ?: JSONArray()
            val tasks = buildList {
                for (index in 0 until tasksJson.length()) {
                    val task = tasksJson.optJSONObject(index) ?: continue
                    add(
                        MissionTask(
                            id = task.optString("id"),
                            title = task.optString("title"),
                            assignee = task.optString("assignee", "Builder"),
                            source = task.optString("source", "Commander plan"),
                            approved = task.optBoolean("approved", true)
                        )
                    )
                }
            }
            val completedJson = item.optJSONArray("completedTaskIds") ?: JSONArray()
            val completed = buildSet {
                for (index in 0 until completedJson.length()) {
                    completedJson.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            val outcome = MissionOutcome(
                missionId = item.getString("missionId"),
                mission = item.optString("mission"),
                plan = item.optString("plan"),
                research = item.optString("research"),
                build = item.optString("build"),
                review = item.optString("review"),
                revision = item.optString("revision"),
                synthesis = item.optString("synthesis"),
                tasks = tasks,
                finalOutput = item.optString("finalOutput")
            )
            StoredMission(
                outcome = outcome,
                completedTaskIds = completed,
                createdAt = item.optLong("createdAt", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}
