package com.cybernhl.voice2issue

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun App() {
    MaterialTheme {
        var transcript by remember { mutableStateOf("") }
        var repo by remember { mutableStateOf(DEFAULT_REPO) }
        var token by remember { mutableStateOf("") }
        var status by remember { mutableStateOf("先貼上或講一段話，預覽確認後再送出。") }
        val task = remember(transcript) { parseTask(transcript) }

        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Voice2Issue", style = MaterialTheme.typography.headlineMedium)
            Text("Voice-driven GitHub Workflow：講話開 Issue、追加、記 Bug、整理 Feature Request。")

            OutlinedTextField(
                value = transcript,
                onValueChange = { transcript = it },
                label = { Text("逐字稿（TinyASR 聽寫下一步接上，現在可先貼文字測試）") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 4,
            )
            if (transcript.isNotBlank()) {
                Text("判讀意圖：${task.intent}　指派：${task.assignees.joinToString("、")}")
                Text("標題預覽：${issueTitle(task)}")
                Text("校正後：${task.correctedTranscript}")
                if (task.corrections.isNotEmpty()) {
                    Text("自動校正：${task.corrections.joinToString("；")}")
                }
                if (task.needsReview) Text("這筆校正較多，送出前請特別確認。")
            }

            OutlinedTextField(
                value = repo,
                onValueChange = { repo = it },
                label = { Text("目標 Repository") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("GitHub Token（repo 擁有人填入，加密存本機）") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
            )
            Button(
                onClick = { status = "GitHub API 送出下一步接上；目前是預覽版，還沒真的開 issue。" },
                enabled = transcript.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("送出") }
            Text(status)
        }
    }
}
