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

/**
 * 離線佇列。持久化由平台層注入：[initial] 是啟動時讀回的佇列，
 * 每次異動呼叫 [onChange] 寫回（Android 見 PersistentOfflineQueue）。
 * 不注入時退化為純記憶體（desktop / 測試）。
 */
class OfflineQueueManager(
    initial: List<QueuedTask> = emptyList(),
    private val onChange: (List<QueuedTask>) -> Unit = {}
) {
    private val queue = initial.toMutableList()

    fun enqueue(task: VoiceTask, repo: String, targetIssueNumber: Int? = null, lastError: String? = null) {
        val existing = queue.indexOfFirst { it.task.clientUuid == task.clientUuid }
        val entry = QueuedTask(
            task = task,
            repo = repo,
            targetIssueNumber = targetIssueNumber,
            retryCount = if (existing >= 0) queue[existing].retryCount + 1 else 0,
            lastError = lastError
        )
        if (existing >= 0) queue[existing] = entry else queue.add(entry)
        onChange(queue.toList())
    }

    fun getPendingTasks(): List<QueuedTask> = queue.toList()

    fun remove(clientUuid: String) {
        if (queue.removeAll { it.task.clientUuid == clientUuid }) onChange(queue.toList())
    }

    fun clear() {
        if (queue.isNotEmpty()) {
            queue.clear()
            onChange(emptyList())
        }
    }

    fun size(): Int = queue.size
}
