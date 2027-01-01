package com.cybernhl.voice2issue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VoiceTaskFullTest {

    @Test
    fun testIntentDetectionAndPayloadBuilding() {
        val rawBug = "幫我記錄今天發現的 Bug，在Evento點按鈕沒反應"
        val taskBug = parseTask(rawBug)
        assertEquals(Intent.BUG, taskBug.intent)
        val payloadBug = buildIssueRequestPayload(taskBug)
        assertTrue(payloadBug.title.startsWith("[Bug]"))
        assertTrue("event-doorbell" in payloadBug.body)
        assertEquals(listOf("bug"), payloadBug.labels)

        val rawFeature = "把這段語音整理成 Feature Request，想要支援語音自動派任務"
        val taskFeature = parseTask(rawFeature)
        assertEquals(Intent.FEATURE_REQUEST, taskFeature.intent)
        val payloadFeature = buildIssueRequestPayload(taskFeature)
        assertTrue(payloadFeature.title.startsWith("[Feature]"))
        assertEquals(listOf("enhancement"), payloadFeature.labels)
    }

    @Test
    fun testAppendLastCommentPayload() {
        val rawAppend = "追加到上次那張 Issue，補充說明一下 SSH key 的設定細節"
        val taskAppend = parseTask(rawAppend)
        assertEquals(Intent.APPEND_LAST, taskAppend.intent)
        val commentPayload = buildCommentRequestPayload(taskAppend)
        assertTrue("SSH key" in commentPayload.body)
        assertTrue("語音追加" in commentPayload.body)
        assertTrue("client-uuid" in commentPayload.body)
    }

    @Test
    fun testOfflineQueueManager() {
        val queue = OfflineQueueManager()
        val task = parseTask("測試離線佇列")
        queue.enqueue(task, "cybernhl/event-doorbell", lastError = "網絡超時")
        assertEquals(1, queue.size())
        assertEquals(task.clientUuid, queue.getPendingTasks().first().task.clientUuid)

        queue.remove(task.clientUuid)
        assertEquals(0, queue.size())
    }

    @Test
    fun testClientUuidGeneration() {
        val uuid1 = generateUuid()
        val uuid2 = generateUuid()
        assertNotNull(uuid1)
        assertNotNull(uuid2)
        assertTrue(uuid1 != uuid2)
        assertEquals(36, uuid1.length)
    }
}
