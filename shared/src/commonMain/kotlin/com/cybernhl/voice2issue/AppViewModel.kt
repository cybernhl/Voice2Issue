package com.cybernhl.voice2issue

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
    val queuedTasks: List<QueuedTask> = emptyList()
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
            repo = tokenStorage.getRepo()
        )
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            asrEngine.state.collect { asrState ->
                _uiState.update { current ->
                    when (asrState) {
                        is AsrState.Listening -> current.copy(
                            transcript = asrState.partialText,
                            rawTranscript = asrState.partialText,
                            asrState = asrState
                        )
                        is AsrState.Finished -> current.copy(
                            transcript = asrState.finalText,
                            rawTranscript = asrState.finalText,
                            asrState = asrState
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

    fun onIntentSelect(intent: Intent?) {
        _uiState.update { it.copy(selectedIntentOverride = intent) }
    }

    fun onAssigneeSelect(assignee: String) {
        _uiState.update { it.copy(selectedAssignee = assignee) }
    }

    fun onRepoChange(newRepo: String) {
        tokenStorage.saveRepo(newRepo)
        _uiState.update { it.copy(repo = newRepo) }
    }

    fun onTokenChange(newToken: String) {
        tokenStorage.saveToken(newToken)
        _uiState.update { it.copy(token = newToken) }
    }

    fun toggleListening() {
        when (_uiState.value.asrState) {
            is AsrState.Listening -> asrEngine.stopListening()
            else -> asrEngine.startListening()
        }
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
                val issueRequest = buildIssueRequestPayload(queued.task)
                val res = gitHubApiClient.createIssue(queued.repo, currentState.token, issueRequest)
                if (res.isSuccess) {
                    queueManager.remove(queued.task.clientUuid)
                    successCount++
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
