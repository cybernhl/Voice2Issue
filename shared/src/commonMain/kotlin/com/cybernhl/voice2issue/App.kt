package com.cybernhl.voice2issue

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * 主畫面只做一件事：講話 → 確認 → 送出。
 * 頂欄固定（標題＋設定），底部固定操作列（講話／送出），中間只捲逐字稿與預覽；
 * GitHub 設定收進對話框，平常派任務不佔畫面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(
    viewModel: AppViewModel = viewModel { AppViewModel() },
    onToggleListening: () -> Unit = { viewModel.toggleListening() }
) {
    val state by viewModel.uiState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    val listening = state.asrState is AsrState.Listening
    val loading = state.asrState is AsrState.Loading
    val task = remember(state.transcript, state.selectedAssignee, state.selectedIntentOverride) {
        parseTask(
            raw = state.transcript,
            defaultAssignee = state.selectedAssignee,
            overrideIntent = state.selectedIntentOverride
        )
    }

    MaterialTheme {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Voice2Issue", fontWeight = FontWeight.Bold)
                            Text(
                                "講話 → 確認 → 開 Issue 派任務",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = { showSettings = true }) {
                            Text("⚙ 設定", fontSize = 15.sp)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    )
                )
            },
            bottomBar = {
                Surface(shadowElevation = 8.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = onToggleListening,
                            enabled = !loading,
                            modifier = Modifier.weight(1.2f).height(56.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (listening)
                                    MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Text(
                                text = when {
                                    listening -> "⏹ 停止聽寫"
                                    loading -> "載入模型中…"
                                    else -> "🎤 講話派任務"
                                },
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = { viewModel.sendTask() },
                            enabled = state.transcript.isNotBlank() && !state.isSending && !listening,
                            modifier = Modifier.weight(1f).height(56.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (state.isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Text("🚀 送出", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 狀態列：依 ASR 即時狀態顯示，不留過期訊息
                val statusText = when (val s = state.asrState) {
                    is AsrState.Listening -> "🎙️ 正在聽寫，講完按「停止聽寫」"
                    is AsrState.Loading -> "⏳ ${s.message}"
                    is AsrState.Error -> "⚠️ 語音辨識錯誤：${s.message}"
                    else -> state.statusMessage
                }
                Surface(
                    color = if (listening) MaterialTheme.colorScheme.errorContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        statusText,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                if (state.queuedTasks.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "離線佇列待處理：${state.queuedTasks.size} 筆",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )
                        Button(onClick = { viewModel.retryQueuedTasks() }, enabled = !state.isSending) {
                            Text("重試佇列")
                        }
                    }
                }

                state.lastCreatedIssueNumber?.let { number ->
                    Text(
                        "🎉 最近建立的 Issue: #$number" +
                            (state.lastCreatedIssueUrl?.let { "\n$it" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = state.transcript,
                    onValueChange = { viewModel.onTranscriptChange(it) },
                    label = { Text("逐字稿（講話自動填入，也可手改）") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 5,
                    maxLines = 10
                )

                if (state.transcript.isNotBlank()) {
                    Text(
                        "意圖（自動判讀：${intentLabel(task.intent)}）",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = state.selectedIntentOverride == null,
                            onClick = { viewModel.onIntentSelect(null) },
                            label = { Text("自動") }
                        )
                        Intent.entries.forEach { intent ->
                            FilterChip(
                                selected = state.selectedIntentOverride == intent,
                                onClick = { viewModel.onIntentSelect(intent) },
                                label = { Text(intentLabel(intent)) }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("指派 Muse ID", style = MaterialTheme.typography.labelLarge)
                        TextButton(
                            onClick = { viewModel.refreshMuseIds() },
                            enabled = !state.isLoadingMuseIds
                        ) {
                            Text(if (state.isLoadingMuseIds) "更新名冊中…" else "↻ 更新名冊")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        state.museIds.forEach { museId ->
                            FilterChip(
                                selected = state.selectedAssignee == museId,
                                onClick = { viewModel.onAssigneeSelect(museId) },
                                label = { Text(museId) }
                            )
                        }
                    }

                    // 預覽：只顯示標題與校正差異，不重複整份內文
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("📌 預覽標題", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                            Text(
                                issueTitle(task),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            if (task.correctedTranscript != state.transcript.trim()) {
                                Text("📝 校正後內文", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                Text(task.correctedTranscript, style = MaterialTheme.typography.bodyMedium)
                            }
                            if (task.corrections.isNotEmpty()) {
                                Text(
                                    "🔧 自動校正 ${task.corrections.size} 項：" + task.corrections.joinToString("；"),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (task.needsReview) {
                                Text(
                                    "⚠️ 本筆校正較多或長度較短，送出前請特別確認。",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
            }
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("GitHub 設定（加密儲存）") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = state.repo,
                            onValueChange = { viewModel.onRepoChange(it) },
                            label = { Text("目標 Repository") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = state.token,
                            onValueChange = { viewModel.onTokenChange(it) },
                            label = { Text("GitHub Fine-grained PAT Token") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation()
                        )
                        TextButton(onClick = {
                            viewModel.simulateSampleSpeech(
                                "你在Evento那一串跟一下，跟他說我在交付你這個任務，你在開發中，" +
                                "就是用issue發配任務，然後成果寫到另外新的report去，" +
                                "你只有SH key，token我這邊是Report擁有人我會填，" +
                                "建置要用Get Action，不要一直問我權限，tinyASR可以用最新版"
                            )
                            showSettings = false
                        }) {
                            Text("試帶入典型測試語音（含誤辨校正樣態）")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSettings = false }) { Text("完成") }
                }
            )
        }
    }
}

private fun intentLabel(intent: Intent): String = when (intent) {
    Intent.CREATE_ISSUE -> "開新 Issue"
    Intent.APPEND_LAST -> "追加 Issue"
    Intent.BUG -> "記個 Bug"
    Intent.FEATURE_REQUEST -> "Feature Req"
}
