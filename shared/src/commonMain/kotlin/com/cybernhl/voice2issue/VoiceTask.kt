package com.cybernhl.voice2issue

enum class Intent(val labels: List<String>) {
    CREATE_ISSUE(emptyList()),
    APPEND_LAST(emptyList()),
    BUG(listOf("bug")),
    FEATURE_REQUEST(listOf("enhancement")),
}

data class VoiceTask(
    val rawTranscript: String,
    val correctedTranscript: String,
    val corrections: List<String>,
    val intent: Intent,
    val assignees: List<String>,
    val needsReview: Boolean,
)

// 已知誤辨詞彙表（與 poc/voice_task_poc.py 同步）：原始逐字稿永遠保留，校正另外附。
private val CORRECTIONS: List<Pair<Regex, String>> = listOf(
    Regex("Evento|Event\\s*到|event\\s*到", RegexOption.IGNORE_CASE) to "event-doorbell",
    Regex("Get\\s*Action|Git\\s*Action(?!s)", RegexOption.IGNORE_CASE) to "GitHub Actions",
    Regex("SS\\s*key|SH\\s*key", RegexOption.IGNORE_CASE) to "SSH key",
    Regex("Report\\s*擁有人", RegexOption.IGNORE_CASE) to "repo 擁有人",
    Regex("(新的|另外一個|另外的)\\s*report", RegexOption.IGNORE_CASE) to "$1repo",
    Regex("hand\\s*off", RegexOption.IGNORE_CASE) to "HANDOFF",
    Regex("tiny\\s*ASR", RegexOption.IGNORE_CASE) to "TinyASR",
)

private val INTENT_PATTERNS: List<Pair<Intent, Regex>> = listOf(
    Intent.APPEND_LAST to Regex("追加到(上次|上一張|剛才那張|前一張)|補充到(上次|上一張)"),
    Intent.BUG to Regex("(記錄|記下|記一個|發現).{0,6}(bug|錯誤)", RegexOption.IGNORE_CASE),
    Intent.FEATURE_REQUEST to Regex("feature\\s*request|功能需求", RegexOption.IGNORE_CASE),
    Intent.CREATE_ISSUE to Regex("開一張新|開個新|幫我開"),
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

fun detectIntent(corrected: String): Intent =
    INTENT_PATTERNS.firstOrNull { it.second.containsMatchIn(corrected) }?.first
        ?: Intent.CREATE_ISSUE

fun parseTask(raw: String, defaultAssignee: String = DEFAULT_ASSIGNEE): VoiceTask {
    val (corrected, applied) = correctTranscript(raw.trim())
    val assignees = MUSE_ID.findAll(corrected).map { it.value }.distinct().sorted().toList()
        .ifEmpty { listOf(defaultAssignee) }
    return VoiceTask(
        rawTranscript = raw.trim(),
        correctedTranscript = corrected,
        corrections = applied,
        intent = detectIntent(corrected),
        assignees = assignees,
        needsReview = corrected.length < 8 || applied.size >= 5,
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
