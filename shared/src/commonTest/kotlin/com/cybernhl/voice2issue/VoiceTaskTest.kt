package com.cybernhl.voice2issue

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceTaskTest {
    @Test
    fun correctsKnownMisrecognitionsAndKeepsRaw() {
        val raw = "你在Evento那邊用Get Action建置，我給你SH key"
        val task = parseTask(raw)
        assertTrue("event-doorbell" in task.correctedTranscript)
        assertTrue("GitHub Actions" in task.correctedTranscript)
        assertTrue("SSH key" in task.correctedTranscript)
        assertEquals(raw, task.rawTranscript)
    }

    @Test
    fun fourVoiceCommands() {
        assertEquals(Intent.CREATE_ISSUE, parseTask("幫我開一張新 Issue，研究穿隧").intent)
        assertEquals(Intent.APPEND_LAST, parseTask("這段話追加到上次那張 Issue，補充說明").intent)
        assertEquals(Intent.BUG, parseTask("幫我記錄今天發現的 Bug，按鈕沒反應").intent)
        assertEquals(Intent.FEATURE_REQUEST, parseTask("把這段語音整理成 Feature Request，想要小工具").intent)
    }

    @Test
    fun defaultAssignee() {
        assertEquals(listOf("333e931"), parseTask("幫我研究一下").assignees)
        assertEquals(listOf("954d02e"), parseTask("954d02e 請你裁示").assignees)
    }
}
