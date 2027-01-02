package com.cybernhl.voice2issue

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * 一個螢幕完成派任務，不捲頁：
 * 上方固定狀態/模型下載進度，中間逐字稿，下方拇指區大按鈕。
 * 按鈕依狀態切換：下載模型 → 講話 → 停止 → 繼續講/送出 GitHub。
 * 意圖、指派 ID、GitHub 設定都用 dialog 選，不塞主畫面。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(
    viewModel: AppViewModel = viewModel { AppViewModel() },
    onToggleListening: (append: Boolean) -> Unit = { append -> viewModel.toggleListening(append) }
) {
    val state by viewModel.uiState.collectAsState()
    var showSettings by remember { mutableStateOf(false) }
    var qrText by remember { mutableStateOf<String?>(null) }
    var qrIncludeToken by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var showIntentPicker by remember { mutableStateOf(false) }
    var showAssigneePicker by remember { mutableStateOf(false) }
    val listening = state.asrState is AsrState.Listening
    val loading = state.asrState as? AsrState.Loading
    val hasText = state.transcript.isNotBlank()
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
                    title = { Text("Voice2Issue", fontWeight = FontWeight.Bold) },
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
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        when {
                            loading != null -> Button(
                                onClick = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth().height(64.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("⏳ 模型準備中，請稍候…", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                            listening -> Button(
                                onClick = { onToggleListening(false) },
                                modifier = Modifier.fillMaxWidth().height(72.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Text("⏹ 講完了，停止", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            }
                            hasText -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedButton(
                                    onClick = { onToggleListening(true) },
                                    modifier = Modifier.weight(1f).height(64.dp),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("🎤 繼續講", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { viewModel.sendTask() },
                                    enabled = !state.isSending,
                                    modifier = Modifier.weight(1.4f).height(64.dp),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    if (state.isSending) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(24.dp),
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Text("🚀 送出 GitHub", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            else -> Button(
                                onClick = { onToggleListening(false) },
                                modifier = Modifier.fillMaxWidth().height(72.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("🎤 講話派任務", fontSize = 19.sp, fontWeight = FontWeight.Bold)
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 狀態/下載進度固定在上方，按下去馬上看得到在等什麼
                Surface(
                    color = when {
                        listening -> MaterialTheme.colorScheme.errorContainer
                        loading != null -> MaterialTheme.colorScheme.primaryContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = when {
                                listening -> "🎙️ 正在聽寫…講完按下方「講完了，停止」"
                                loading != null -> loading.message
                                state.asrState is AsrState.Error ->
                                    "⚠️ 語音辨識錯誤：${(state.asrState as AsrState.Error).message}"
                                else -> state.statusMessage
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (loading != null) {
                            val progress = loading.progress
                            if (progress != null) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(8.dp)
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(8.dp)
                                )
                            }
                        }
                    }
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
                        TextButton(
                            onClick = { viewModel.retryQueuedTasks() },
                            enabled = !state.isSending
                        ) { Text("重試佇列") }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("逐字稿", style = MaterialTheme.typography.labelLarge)
                    if (hasText && !listening) {
                        TextButton(onClick = { viewModel.clearTranscript() }) { Text("清除重講") }
                    }
                }
                OutlinedTextField(
                    value = state.transcript,
                    onValueChange = { viewModel.onTranscriptChange(it) },
                    placeholder = { Text("按下方大按鈕講話，文字會出現在這裡；也可直接打字或貼上。") },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    enabled = !listening
                )

                if (hasText) {
                    // 意圖/指派只顯示目前選擇，點開用 dialog 換
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { showIntentPicker = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "意圖：${intentLabel(task.intent)} ▾",
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { showAssigneePicker = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "指派：${state.selectedAssignee} ▾",
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Text(
                        "📌 ${issueTitle(task)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (task.corrections.isNotEmpty() || task.needsReview) {
                        Text(
                            buildString {
                                if (task.corrections.isNotEmpty()) {
                                    append("🔧 校正 ${task.corrections.size} 項：")
                                    append(task.corrections.joinToString("；"))
                                }
                                if (task.needsReview) append(" ⚠️ 校正較多，送出前請確認。")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (task.needsReview) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                state.lastCreatedIssueNumber?.let { number ->
                    Text(
                        "🎉 最近建立的 Issue: #$number",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                }
            }
        }

        if (showIntentPicker) {
            AlertDialog(
                onDismissRequest = { showIntentPicker = false },
                title = { Text("選擇意圖") },
                text = {
                    Column {
                        PickerRow(
                            label = "自動判讀（目前：${intentLabel(task.intent)}）",
                            selected = state.selectedIntentOverride == null
                        ) {
                            viewModel.onIntentSelect(null); showIntentPicker = false
                        }
                        Intent.entries.forEach { intent ->
                            PickerRow(
                                label = intentLabel(intent),
                                selected = state.selectedIntentOverride == intent
                            ) {
                                viewModel.onIntentSelect(intent); showIntentPicker = false
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showIntentPicker = false }) { Text("取消") }
                }
            )
        }

        if (showAssigneePicker) {
            AlertDialog(
                onDismissRequest = { showAssigneePicker = false },
                title = { Text("指派 Muse ID") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState())
                    ) {
                        state.museIds.forEach { museId ->
                            PickerRow(
                                label = museId,
                                selected = state.selectedAssignee == museId
                            ) {
                                viewModel.onAssigneeSelect(museId); showAssigneePicker = false
                            }
                        }
                        TextButton(
                            onClick = { viewModel.refreshMuseIds() },
                            enabled = !state.isLoadingMuseIds
                        ) {
                            Text(if (state.isLoadingMuseIds) "更新名冊中…" else "↻ 從 muse-signin-book 更新名冊")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showAssigneePicker = false }) { Text("取消") }
                }
            )
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("GitHub 設定（加密儲存）") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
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
                        // QR 匯入/匯出 profile（repo/指派/可選 token，10 分鐘有效）
                        Text("裝置間匯入（QR）", fontWeight = FontWeight.Bold)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = qrIncludeToken,
                                onCheckedChange = { qrIncludeToken = it; qrText = null }
                            )
                            Text("QR 包含 token（等同 token 本人，勿截圖分享）")
                        }
                        TextButton(onClick = { qrText = viewModel.exportProfileText(qrIncludeToken) }) {
                            Text("產生匯入 QR（10 分鐘有效）")
                        }
                        qrText?.let { text ->
                            QrCodeImage(text, modifier = Modifier.size(240.dp).align(Alignment.CenterHorizontally))
                            Text(
                                if (qrIncludeToken) "⚠️ 此 QR 含 token，掃到的人就能用；用完請關閉，勿截圖傳送。"
                                else "此 QR 不含 token，只有 repo 與指派 ID。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        OutlinedTextField(
                            value = importText,
                            onValueChange = { importText = it },
                            label = { Text("貼上 profile 字串匯入（相機掃描待做）") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2, maxLines = 4
                        )
                        TextButton(
                            onClick = {
                                if (viewModel.importProfileText(importText)) {
                                    importText = ""; showSettings = false
                                }
                            },
                            enabled = importText.isNotBlank()
                        ) { Text("匯入 profile") }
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

@Composable
private fun PickerRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

private fun intentLabel(intent: Intent): String = when (intent) {
    Intent.CREATE_ISSUE -> "開新 Issue"
    Intent.APPEND_LAST -> "追加 Issue"
    Intent.BUG -> "記個 Bug"
    Intent.FEATURE_REQUEST -> "Feature Req"
}
