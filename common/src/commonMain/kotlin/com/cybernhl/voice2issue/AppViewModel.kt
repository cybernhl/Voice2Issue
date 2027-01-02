package com.cybernhl.voice2issue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 名冊還沒抓到 / 離線時的保底清單；正常情況以 muse-signin-book 為準。 */
val FALLBACK_MUSE_IDS = listOf("333e931", "954d02e", "23b536b", "24e1240", "770463f")

data class UiState(
    val transcript: String = "",
    val rawTranscript: String = "",
    val repo: String = DEFAULT_REPO,
    val token: String = "",
    val selectedIntentOverride: Intent? = null,
    val selectedAssignee: String = DEFAULT_ASSIGNEE,
    val lastCreatedIssueNumber: Int? = null,
    val lastCreatedIssueUrl: String? = null,
    val statusMessage: String = "請點擊「講話派任務」或貼上逐字稿，確認預覽後送出。",
    val isSending: Boolean = false,
    val asrState: AsrState = AsrState.Idle,
    val queuedTasks: List<QueuedTask> = emptyList(),
    val museIds: List<String> = FALLBACK_MUSE_IDS,
    val isLoadingMuseIds: Boolean = false
)

class AppViewModel(
    private val gitHubApiClient: GitHubApiClient = GitHubApiClient(),
    private val tokenStorage: TokenStorage = InMemoryTokenStorage(),
    private val asrEngine: AsrEngine = SimulatedTinyAsrEngine(),
    private val queueManager: OfflineQueueManager = OfflineQueueManager()
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        UiState(
            token = tokenStorage.getToken(),
            repo = tokenStorage.getRepo(),
            selectedAssignee = tokenStorage.getSelectedAssignee() ?: DEFAULT_ASSIGNEE,
            lastCreatedIssueNumber = tokenStorage.getLastIssueNumber(),
            lastCreatedIssueUrl = tokenStorage.getLastIssueUrl(),
            queuedTasks = queueManager.getPendingTasks(),
            museIds = tokenStorage.getCachedMuseIds().ifEmpty { FALLBACK_MUSE_IDS }
        )
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    // 「繼續講」時保留既有逐字稿，新聽寫接在後面
    private var appendBase: String = ""

    init {
        refreshMuseIds()
        viewModelScope.launch {
            asrEngine.state.collect { asrState ->
                _uiState.update { current ->
                    when (asrState) {
                        is AsrState.Listening -> current.copy(
                            transcript = appendBase + asrState.partialText,
                            rawTranscript = appendBase + asrState.partialText,
                            asrState = asrState,
                            statusMessage = "正在聽寫，講完按「停止聽寫」。"
                        )
                        is AsrState.Finished -> current.copy(
                            transcript = (appendBase + asrState.finalText).trim(),
                            rawTranscript = (appendBase + asrState.finalText).trim(),
                            asrState = asrState,
                            statusMessage = "聽寫完成，確認預覽後按「送出」。"
                        )
                        is AsrState.Loading -> current.copy(
                            asrState = asrState,
                            statusMessage = asrState.message
                        )
                        is AsrState.Error -> current.copy(
                            asrState = asrState,
                            statusMessage = "語音辨識錯誤：${asrState.message}"
                        )
                        else -> current.copy(asrState = asrState)
                    }
                }
            }
        }
    }

    fun onTranscriptChange(newTranscript: String) {
        _uiState.update { it.copy(transcript = newTranscript, rawTranscript = newTranscript) }
    }

    fun clearTranscript() {
        appendBase = ""
        _uiState.update {
            it.copy(transcript = "", rawTranscript = "", selectedIntentOverride = null,
                statusMessage = "請點擊下方「講話派任務」，或直接打字/貼上。")
        }
    }

    fun onIntentSelect(intent: Intent?) {
        _uiState.update { it.copy(selectedIntentOverride = intent) }
    }

    fun onAssigneeSelect(assignee: String) {
        tokenStorage.saveSelectedAssignee(assignee)
        _uiState.update { it.copy(selectedAssignee = assignee) }
    }

    /** 從 muse-signin-book 更新指派 ID 清單；失敗保留快取/保底清單，不擋派任務。 */
    fun refreshMuseIds() {
        if (_uiState.value.isLoadingMuseIds) return
        _uiState.update { it.copy(isLoadingMuseIds = true) }
        viewModelScope.launch {
            gitHubApiClient.fetchMuseIds(_uiState.value.token)
                .onSuccess { ids ->
                    if (ids.isNotEmpty()) {
                        tokenStorage.saveCachedMuseIds(ids)
                        _uiState.update { current ->
                            current.copy(
                                museIds = ids,
                                isLoadingMuseIds = false,
                                selectedAssignee = if (current.selectedAssignee in ids) {
                                    current.selectedAssignee
                                } else {
                                    ids.firstOrNull { it == DEFAULT_ASSIGNEE } ?: ids.first()
                                }
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isLoadingMuseIds = false) }
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoadingMuseIds = false) }
                }
        }
    }

    /** 產生 QR 匯入字串；includeToken 時 QR 等同 token 本人，UI 必須警告。 */
    fun exportProfileText(includeToken: Boolean): String {
        val current = _uiState.value
        return ProfileCodec.encode(
            repo = current.repo,
            assignee = current.selectedAssignee,
            token = if (includeToken) current.token else null,
            nowEpochSeconds = epochMillis() / 1000
        )
    }

    /** 匯入 QR/貼上字串：驗證通過才寫入儲存；失敗只更新狀態訊息。 */
    fun importProfileText(text: String): Boolean {
        val result = ProfileCodec.decode(text, epochMillis() / 1000)
        return result.fold(
            onSuccess = { payload ->
                onRepoChange(payload.repo)
                payload.assignee?.let { onAssigneeSelect(it) }
                payload.token?.let { onTokenChange(it) }
                _uiState.update {
                    it.copy(statusMessage = "已匯入 profile：repo=${payload.repo}" +
                        (payload.assignee?.let { a -> "，指派 $a" } ?: "") +
                        if (payload.token != null) "，token 已更新（加密儲存）" else "（未含 token）")
                }
                true
            },
            onFailure = { e ->
                _uiState.update { it.copy(statusMessage = "匯入失敗：${e.message}") }
                false
            }
        )
    }

    fun onRepoChange(newRepo: String) {
        tokenStorage.saveRepo(newRepo)
        _uiState.update { it.copy(repo = newRepo) }
    }

    fun onTokenChange(newToken: String) {
        tokenStorage.saveToken(newToken)
        _uiState.update { it.copy(token = newToken) }
    }

    fun toggleListening(append: Boolean = false) {
        when (_uiState.value.asrState) {
            is AsrState.Listening -> asrEngine.stopListening()
            is AsrState.Loading -> Unit // 模型下載/載入中，忽略連點
            else -> {
                appendBase = if (append && _uiState.value.transcript.isNotBlank())
                    _uiState.value.transcript.trim() + " " else ""
                asrEngine.setContextVocab(CONTEXT_VOCAB + _uiState.value.museIds)
                asrEngine.startListening()
            }
        }
    }

    override fun onCleared() {
        asrEngine.release()
        super.onCleared()
    }

    fun simulateSampleSpeech(sampleText: String) {
        asrEngine.simulateSpeech(sampleText)
    }

    fun sendTask() {
        val currentState = _uiState.value
        val transcriptText = currentState.transcript.trim()
        if (transcriptText.isBlank()) {
            _uiState.update { it.copy(statusMessage = "請先輸入或點擊語音輸入逐字稿。") }
            return
        }

        val task = parseTask(
            raw = transcriptText,
            defaultAssignee = currentState.selectedAssignee,
            overrideIntent = currentState.selectedIntentOverride
        )

        if (currentState.token.isBlank()) {
            queueManager.enqueue(task, currentState.repo, currentState.lastCreatedIssueNumber, "Token 未輸入")
            _uiState.update {
                it.copy(
                    statusMessage = "尚未填寫 GitHub Token！任務已存入離線佇列，請輸入 Token 後點擊重試。",
                    queuedTasks = queueManager.getPendingTasks()
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSending = true, statusMessage = "正在查詢防重複 Client UUID 與發送中...") }

            // 防重複搜尋
            val searchResult = gitHubApiClient.searchExistingIssue(
                repo = currentState.repo,
                token = currentState.token,
                clientUuid = task.clientUuid
            )

            val existingIssue = searchResult.getOrNull()
            if (existingIssue != null) {
                tokenStorage.saveLastIssue(existingIssue.number, existingIssue.htmlUrl)
                _uiState.update {
                    it.copy(
                        isSending = false,
                        lastCreatedIssueNumber = existingIssue.number,
                        lastCreatedIssueUrl = existingIssue.htmlUrl,
                        statusMessage = "偵測到重複 Client UUID (Issue #${existingIssue.number})，避免重複建置！連結：${existingIssue.htmlUrl}"
                    )
                }
                return@launch
            }

            if (task.intent == Intent.APPEND_LAST && currentState.lastCreatedIssueNumber != null) {
                // 追加 Comment 到上次建的 Issue
                val commentRequest = buildCommentRequestPayload(task)
                val result = gitHubApiClient.appendComment(
                    repo = currentState.repo,
                    issueNumber = currentState.lastCreatedIssueNumber,
                    token = currentState.token,
                    request = commentRequest
                )

                result.onSuccess { response ->
                    queueManager.remove(task.clientUuid)
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            statusMessage = "成功追加 Comment 到 Issue #${currentState.lastCreatedIssueNumber}！",
                            queuedTasks = queueManager.getPendingTasks()
                        )
                    }
                }.onFailure { error ->
                    queueManager.enqueue(task, currentState.repo, currentState.lastCreatedIssueNumber, error.message)
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            statusMessage = "追加 Comment 失敗 (已排入離線佇列)：${error.message}",
                            queuedTasks = queueManager.getPendingTasks()
                        )
                    }
                }
            } else {
                // 建立新 Issue
                val issueRequest = buildIssueRequestPayload(task)
                val result = gitHubApiClient.createIssue(
                    repo = currentState.repo,
                    token = currentState.token,
                    request = issueRequest
                )

                result.onSuccess { response ->
                    queueManager.remove(task.clientUuid)
                    tokenStorage.saveLastIssue(response.number, response.htmlUrl)
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            lastCreatedIssueNumber = response.number,
                            lastCreatedIssueUrl = response.htmlUrl,
                            statusMessage = "成功建立 Issue #${response.number}！ 網址：${response.htmlUrl}",
                            queuedTasks = queueManager.getPendingTasks()
                        )
                    }
                }.onFailure { error ->
                    queueManager.enqueue(task, currentState.repo, null, error.message)
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            statusMessage = "建立 Issue 失敗 (已排入離線佇列)：${error.message}",
                            queuedTasks = queueManager.getPendingTasks()
                        )
                    }
                }
            }
        }
    }

    fun retryQueuedTasks() {
        val pending = queueManager.getPendingTasks()
        if (pending.isEmpty()) return
        val currentState = _uiState.value
        if (currentState.token.isBlank()) {
            _uiState.update { it.copy(statusMessage = "請先填寫 GitHub Token 才能重送離線佇列！") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isSending = true, statusMessage = "正在重試發送離線佇列任務 (${pending.size} 筆)...") }
            var successCount = 0
            for (queued in pending) {
                // 重送前先以 client UUID 查既有 issue，避免逾時重送開兩張
                val existing = gitHubApiClient.searchExistingIssue(
                    queued.repo, currentState.token, queued.task.clientUuid
                ).getOrNull()
                if (existing != null) {
                    queueManager.remove(queued.task.clientUuid)
                    tokenStorage.saveLastIssue(existing.number, existing.htmlUrl)
                    successCount++
                    continue
                }
                val target = queued.targetIssueNumber
                val ok = if (queued.task.intent == Intent.APPEND_LAST && target != null) {
                    gitHubApiClient.appendComment(
                        queued.repo, target, currentState.token,
                        buildCommentRequestPayload(queued.task)
                    ).isSuccess
                } else {
                    val res = gitHubApiClient.createIssue(
                        queued.repo, currentState.token,
                        buildIssueRequestPayload(queued.task)
                    )
                    res.onSuccess { tokenStorage.saveLastIssue(it.number, it.htmlUrl) }
                    res.isSuccess
                }
                if (ok) {
                    queueManager.remove(queued.task.clientUuid)
                    successCount++
                } else {
                    queueManager.enqueue(queued.task, queued.repo, target, "重試失敗")
                }
            }
            _uiState.update {
                it.copy(
                    isSending = false,
                    statusMessage = "離線佇列處理完成：成功重試 $successCount / ${pending.size} 筆任務。",
                    queuedTasks = queueManager.getPendingTasks()
                )
            }
        }
    }
}
