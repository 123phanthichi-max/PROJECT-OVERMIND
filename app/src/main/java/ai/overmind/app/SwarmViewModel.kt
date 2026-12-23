package ai.overmind.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Owns the active mission independently of the Swarm tab's composition.
 * The ViewModel survives tab navigation and Activity configuration changes.
 */
class SwarmViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext get() = getApplication<Application>()

    var running by mutableStateOf(false)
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

    init {
        missionHistory.addAll(MissionStore.loadAll(appContext))
    }

    fun startMission(missionDraft: String) {
        val mission = missionDraft.trim()
        if (mission.isBlank() || running) return

        running = true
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
                        while (busMessages.size > 80) busMessages.removeAt(0)
                    }
                ) { update ->
                    val index = stages.indexOfFirst { it.id == update.id }
                    if (index >= 0) stages[index] = update else stages.add(update)
                }
                outcome = completedOutcome
                completedTaskIds = emptySet()
                boardTasks.clear()
                boardTasks.addAll(
                    AgentMessageBus.ensureTasks(appContext, completedOutcome.missionId, completedOutcome.tasks)
                )
                MissionStore.save(appContext, completedOutcome, completedTaskIds)
                missionHistory.removeAll { it.outcome.missionId == completedOutcome.missionId }
                missionHistory.add(0, StoredMission(completedOutcome, emptySet(), System.currentTimeMillis()))
                while (missionHistory.size > 30) missionHistory.removeAt(missionHistory.lastIndex)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                errorMessage = error.message ?: "Nhiệm vụ thất bại."
            } finally {
                running = false
            }
        }
    }

    fun restoreMission(stored: StoredMission) {
        outcome = stored.outcome
        completedTaskIds = stored.completedTaskIds
        busMessages.clear()
        busMessages.addAll(AgentMessageBus.messages(appContext, stored.outcome.missionId).takeLast(60))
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
        MissionStore.delete(appContext, missionId)
        AgentMessageBus.deleteMission(appContext, missionId)
        missionHistory.removeAll { it.outcome.missionId == missionId }
        if (outcome?.missionId == missionId) {
            outcome = null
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
        completedTaskIds = if (completed) completedTaskIds + taskId else completedTaskIds - taskId
        MissionStore.updateTaskCompletion(appContext, missionId, completedTaskIds)
        val historyIndex = missionHistory.indexOfFirst { it.outcome.missionId == missionId }
        if (historyIndex >= 0) {
            missionHistory[historyIndex] = missionHistory[historyIndex].copy(completedTaskIds = completedTaskIds)
        }
    }

    fun approveTask(missionId: String, taskId: String) {
        boardTasks.clear()
        boardTasks.addAll(AgentMessageBus.approveTask(appContext, missionId, taskId))
        busMessages.clear()
        busMessages.addAll(AgentMessageBus.messages(appContext, missionId).takeLast(80))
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
