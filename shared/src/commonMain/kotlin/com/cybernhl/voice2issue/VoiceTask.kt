package com.cybernhl.voice2issue

import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class Intent(val labels: List<String>) {
    CREATE_ISSUE(emptyList()),
    APPEND_LAST(emptyList()),
    BUG(listOf("bug")),
    FEATURE_REQUEST(listOf("enhancement")),
}

@Serializable
data class VoiceTask(
    val rawTranscript: String,
    val correctedTranscript: String,
    val corrections: List<String>,
    val intent: Intent,
    val assignees: List<String>,
    val clientUuid: String = generateUuid(),
    val createdAt: String = "2027-01-01T20:00:00+08:00",
    val needsReview: Boolean = false,
    val labels: List<String> = emptyList()
)

fun generateUuid(): String {
    val chars = "0123456789abcdef"
    fun randomHex(length: Int) = (1..length).map { chars[Random.nextInt(chars.length)] }.joinToString("")
    return "${randomHex(8)}-${randomHex(4)}-4${randomHex(3)}-a${randomHex(3)}-${randomHex(12)}"
}

// 已知誤辨詞彙表：來自使用者實際語音訊息的誤辨樣態（與 poc/voice_task_poc.py 同步）
private val CORRECTIONS: List<Pair<Regex, String>> = listOf(
    Regex("Evento|Event\\s*到|event\\s*到", RegexOption.IGNORE_CASE) to "event-doorbell",
    Regex("Get\\s*Action|Git\\s*Action(?!s)", RegexOption.IGNORE_CASE) to "GitHub Actions",
    Regex("SS\\s*key|SH\\s*key", RegexOption.IGNORE_CASE) to "SSH key",
    Regex("Report\\s*擁有人", RegexOption.IGNORE_CASE) to "repo 擁有人",
    Regex("(新的|另外一個|另外的)\\s*report", RegexOption.IGNORE_CASE) to "$1repo",
    Regex("hand\\s*off", RegexOption.IGNORE_CASE) to "HANDOFF",
    Regex("tiny\\s*ASR|T那個", RegexOption.IGNORE_CASE) to "TinyASR",
    Regex("監制|建制", RegexOption.IGNORE_CASE) to "建置",
    Regex("鬼鬼頭|鬼頭", RegexOption.IGNORE_CASE) to "（權限確認）",
)

private val INTENT_PATTERNS: List<Triple<Intent, Regex, List<String>>> = listOf(
    Triple(Intent.APPEND_LAST, Regex("追加到(上次|上一張|剛才那張|前一張)|補充到(上次|上一張)"), emptyList()),
    Triple(Intent.BUG, Regex("(記錄|記下|記一個|發現).{0,6}(bug|Bug|BUG|錯誤)|這是.{0,4}(bug|Bug)", RegexOption.IGNORE_CASE), listOf("bug")),
    Triple(Intent.FEATURE_REQUEST, Regex("feature\\s*request|功能需求|整理成.{0,6}(需求|feature)", RegexOption.IGNORE_CASE), listOf("enhancement")),
    Triple(Intent.CREATE_ISSUE, Regex("開一張新|開個新|新增.{0,4}issue|幫我開"), emptyList()),
)

private val MUSE_ID = Regex("\\b[0-9a-f]{7}\\b")
const val DEFAULT_ASSIGNEE = "333e931"
const val DEFAULT_REPO = "cybernhl/event-doorbell"

// TinyASR set_context 偏置詞彙（辨識前）
val CONTEXT_VOCAB = listOf(
    "event-doorbell", "GitHub Actions", "SSH key", "TinyASR", "MOSS",
    "HANDOFF", "repo", "issue", "Muse", "333e931", "954d02e",
    "23b536b", "24e1240", "770463f", "token", "deploy key",
)

fun correctTranscript(raw: String): Pair<String, List<String>> {
    var text = raw
    val applied = mutableListOf<String>()
    for ((pattern, replacement) in CORRECTIONS) {
        val next = pattern.replace(text, replacement)
        if (next != text) {
            applied += "${pattern.pattern} -> $replacement"
            text = next
        }
    }
    return text to applied
}

fun detectIntent(corrected: String): Pair<Intent, List<String>> =
    INTENT_PATTERNS.firstOrNull { it.second.containsMatchIn(corrected) }?.let { it.first to it.third }
        ?: (Intent.CREATE_ISSUE to emptyList())

fun parseTask(
    raw: String,
    defaultAssignee: String = DEFAULT_ASSIGNEE,
    overrideIntent: Intent? = null,
    overrideUuid: String? = null
): VoiceTask {
    val (corrected, applied) = correctTranscript(raw.trim())
    val assignees = MUSE_ID.findAll(corrected).map { it.value }.distinct().sorted().toList()
        .ifEmpty { listOf(defaultAssignee) }
    val (detectedIntent, labels) = detectIntent(corrected)
    val finalIntent = overrideIntent ?: detectedIntent
    val finalLabels = if (overrideIntent != null) overrideIntent.labels else labels
    return VoiceTask(
        rawTranscript = raw.trim(),
        correctedTranscript = corrected,
        corrections = applied,
        intent = finalIntent,
        assignees = assignees,
        clientUuid = overrideUuid ?: generateUuid(),
        needsReview = corrected.length < 8 || applied.size >= 5,
        labels = finalLabels
    )
}

fun issueTitle(task: VoiceTask): String {
    val prefix = when (task.intent) {
        Intent.BUG -> "[Bug]"
        Intent.FEATURE_REQUEST -> "[Feature]"
        Intent.APPEND_LAST -> "[追加]"
        Intent.CREATE_ISSUE -> "[語音任務]"
    }
    val first = task.correctedTranscript.split(Regex("[。！？\\n]")).firstOrNull()?.trim().orEmpty()
    return if (first.isEmpty()) "$prefix（逐字稿待確認）" else "$prefix ${first.take(60)}"
}

fun buildIssueRequestPayload(task: VoiceTask): GitHubIssueRequest {
    val title = issueTitle(task)
    val bodyLines = mutableListOf(
        "指派：${task.assignees.joinToString("、")}",
        "意圖：${task.intent.name.lowercase()}",
        "時間：${task.createdAt}（Asia/Taipei）",
        "client-uuid: ${task.clientUuid}",
        "",
        "## 任務內容（校正版）",
        if (task.correctedTranscript.isNotBlank()) task.correctedTranscript else "（空）",
        "",
        "## 原始逐字稿（未校正，推估意圖時對照）",
        if (task.rawTranscript.isNotBlank()) task.rawTranscript else "（空）",
        "",
        "## 自動校正清單"
    )
    if (task.corrections.isEmpty()) {
        bodyLines += "- （無）"
    } else {
        task.corrections.forEach { bodyLines += "- $it" }
    }
    bodyLines += ""
    bodyLines += "接收端請在 ack 複述你理解的任務；理解有誤使用者會在此 issue 更正。"
    if (task.needsReview) {
        bodyLines += "本筆校正較多，請特別確認。"
    }

    return GitHubIssueRequest(
        title = title,
        body = bodyLines.joinToString("\n"),
        labels = if (task.labels.isNotEmpty()) task.labels else null
    )
}

fun buildCommentRequestPayload(task: VoiceTask): GitHubCommentRequest {
    val bodyLines = listOf(
        "## 語音追加（校正版）",
        if (task.correctedTranscript.isNotBlank()) task.correctedTranscript else "（空）",
        "",
        "## 原始逐字稿",
        if (task.rawTranscript.isNotBlank()) task.rawTranscript else "（空）",
        "",
        "時間：${task.createdAt}（Asia/Taipei）",
        "client-uuid: ${task.clientUuid}"
    )
    return GitHubCommentRequest(body = bodyLines.joinToString("\n"))
}
