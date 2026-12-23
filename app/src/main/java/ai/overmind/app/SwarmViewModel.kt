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
    var activeTaskRuns by mutableStateOf(0)
        private set
    private val activeTaskCounts = mutableMapOf<String, Int>()

    init {
        AgentMessageBus.recoverInterruptedTasks(appContext)
        missionHistory.addAll(MissionStore.loadAll(appContext))
    }

    fun startMission(missionDraft: String) {
        val mission = missionDraft.trim()
        if (mission.isBlank() || running) return
        if (activeTaskRuns > 0) {
            errorMessage = "Hãy đợi các agent hoàn tất task hiện tại trước khi khởi chạy mission mới."
            return
        }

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
        if (running) {
            errorMessage = "Hãy đợi mission hiện tại hoàn tất trước khi khôi phục mission khác."
            return
        }
        if (activeTaskCounts.keys.any { it != stored.outcome.missionId }) {
            errorMessage = "Hãy đợi agent hoàn tất task trước khi chuyển sang mission khác."
            return
        }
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
        if (activeTaskCounts.containsKey(missionId)) {
            errorMessage = "Không thể xóa mission khi agent vẫn đang thực thi task."
            return
        }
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
        val wasApproved = boardTasks.firstOrNull { it.id == taskId }?.approved == true
        boardTasks.clear()
        boardTasks.addAll(AgentMessageBus.approveTask(appContext, missionId, taskId))
        busMessages.clear()
        busMessages.addAll(AgentMessageBus.messages(appContext, missionId).takeLast(80))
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
                        while (busMessages.size > 80) busMessages.removeAt(0)
                    },
                    onStageChanged = { stage ->
                        val index = stages.indexOfFirst { it.id == stage.id }
                        if (index >= 0) stages[index] = stage else stages.add(stage)
                    }
                )
                boardTasks.clear()
                boardTasks.addAll(AgentMessageBus.finishTask(appContext, task.missionId, task.id, result = result))
                completedTaskIds = completedTaskIds + task.id
                MissionStore.updateTaskCompletion(appContext, task.missionId, completedTaskIds)
                val historyIndex = missionHistory.indexOfFirst { it.outcome.missionId == task.missionId }
                if (historyIndex >= 0) {
                    missionHistory[historyIndex] = missionHistory[historyIndex].copy(completedTaskIds = completedTaskIds)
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
