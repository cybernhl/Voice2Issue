package com.cybernhl.voice2issue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun App(viewModel: AppViewModel = viewModel { AppViewModel() }) {
    val state by viewModel.uiState.collectAsState()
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
            containerColor = MaterialTheme.colorScheme.background
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                Column {
                    Text(
                        text = "Voice2Issue",
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Voice-driven GitHub Workflow：手機講話 ➔ 預覽校正 ➔ 自動開/追加 Issue",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // 講話派任務 / 聽寫控制大按鈕 Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (state.asrState is AsrState.Listening)
                            MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { viewModel.toggleListening() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.asrState is AsrState.Listening)
                                    MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (state.asrState is AsrState.Listening) "🎙️ 正在聽寫中（點擊停止）..." else "🎤 講話派任務 (TinyASR 聽寫)",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                viewModel.simulateSampleSpeech(
                                    "你在Evento那一串跟一下，跟他說我在交付你這個任務，你在開發中，" +
                                    "就是用issue發配任務，然後成果寫到另外新的report去，" +
                                    "你只有SH key，token我這邊是Report擁有人我會填，" +
                                    "建置要用Get Action，不要一直問我權限，tinyASR可以用最新版"
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("試帶入典型測試語音 (含誤辨校正樣態)")
                        }
                    }
                }

                // 逐字稿與預覽 Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "逐字稿與任務設定",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )

                        OutlinedTextField(
                            value = state.transcript,
                            onValueChange = { viewModel.onTranscriptChange(it) },
                            label = { Text("逐字稿（可語音輸入或貼上文字）") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 4,
                            maxLines = 8
                        )

                        if (state.transcript.isNotBlank()) {
                            // 意圖切換器
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "選擇語音意圖（自動判讀: ${task.intent.name}）：",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val isAutoSelected = state.selectedIntentOverride == null
                                    FilterChip(
                                        selected = isAutoSelected,
                                        onClick = { viewModel.onIntentSelect(null) },
                                        label = { Text("自動") }
                                    )
                                    Intent.entries.forEach { intent ->
                                        val isSelected = state.selectedIntentOverride == intent
                                        val labelText = when (intent) {
                                            Intent.CREATE_ISSUE -> "開新 Issue"
                                            Intent.APPEND_LAST -> "追加 Issue"
                                            Intent.BUG -> "記個 Bug"
                                            Intent.FEATURE_REQUEST -> "Feature Req"
                                        }
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = { viewModel.onIntentSelect(intent) },
                                            label = { Text(labelText) }
                                        )
                                    }
                                }
                            }

                            // 指派對象選擇
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "指派 Muse ID：",
                                    style = MaterialTheme.typography.labelLarge
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val museList = listOf("333e931", "954d02e", "23b536b", "24e1240", "770463f")
                                    museList.forEach { museId ->
                                        val isSelected = state.selectedAssignee == museId
                                        FilterChip(
                                            selected = isSelected,
                                            onClick = { viewModel.onAssigneeSelect(museId) },
                                            label = { Text(museId) }
                                        )
                                    }
                                }
                            }

                            // 標題預覽與自動校正資訊
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("📌 預覽 Issue 標題：", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                    Text(issueTitle(task), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)

                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text("📝 校正後內文：", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                    Text(task.correctedTranscript, style = MaterialTheme.typography.bodyMedium)

                                    if (task.corrections.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("🔧 套用自動校正 (${task.corrections.size} 項)：", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                                        task.corrections.forEach { corr ->
                                            Text("• $corr", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }

                                    if (task.needsReview) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text("⚠️ 本筆校正較多或長度較短，送出前請特別確認理解意圖。", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                // GitHub 設定 Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "GitHub 設定 (加密儲存)",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                        )

                        OutlinedTextField(
                            value = state.repo,
                            onValueChange = { viewModel.onRepoChange(it) },
                            label = { Text("目標 Repository (預設: cybernhl/event-doorbell)") },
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
                    }
                }

                // 上次建立的 Issue 資訊（若有）
                if (state.lastCreatedIssueNumber != null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("🎉 最近建立的 Issue: #${state.lastCreatedIssueNumber}", fontWeight = FontWeight.Bold)
                            state.lastCreatedIssueUrl?.let { url ->
                                Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }

                // 狀態提示與離線佇列訊息
                Surface(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(state.statusMessage, style = MaterialTheme.typography.bodyMedium)

                        if (state.queuedTasks.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("離線佇列待處理：${state.queuedTasks.size} 筆任務", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                                Button(
                                    onClick = { viewModel.retryQueuedTasks() },
                                    enabled = !state.isSending
                                ) {
                                    Text("一鍵重試佇列")
                                }
                            }
                        }
                    }
                }

                // 送出按鈕
                Button(
                    onClick = { viewModel.sendTask() },
                    enabled = state.transcript.isNotBlank() && !state.isSending,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (state.isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Text("🚀 送出至 GitHub", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
