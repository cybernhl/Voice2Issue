package com.cybernhl.voice2issue

import kotlinx.serialization.Serializable

@Serializable
data class QueuedTask(
    val task: VoiceTask,
    val repo: String,
    val targetIssueNumber: Int? = null,
    val retryCount: Int = 0,
    val lastError: String? = null
)

class OfflineQueueManager {
    private val queue = mutableListOf<QueuedTask>()

    fun enqueue(task: VoiceTask, repo: String, targetIssueNumber: Int? = null, lastError: String? = null) {
        if (queue.none { it.task.clientUuid == task.clientUuid }) {
            queue.add(QueuedTask(task = task, repo = repo, targetIssueNumber = targetIssueNumber, lastError = lastError))
        }
    }

    fun getPendingTasks(): List<QueuedTask> = queue.toList()

    fun remove(clientUuid: String) {
        queue.removeAll { it.task.clientUuid == clientUuid }
    }

    fun clear() {
        queue.clear()
    }

    fun size(): Int = queue.size
}
