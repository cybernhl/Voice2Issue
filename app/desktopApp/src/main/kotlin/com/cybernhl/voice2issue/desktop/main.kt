package com.cybernhl.voice2issue.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.cybernhl.voice2issue.App
import com.cybernhl.voice2issue.AppViewModel
import com.cybernhl.voice2issue.DesktopTinyAsrEngine
import com.cybernhl.voice2issue.FileTokenStorage
import com.cybernhl.voice2issue.createFileOfflineQueue

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Voice2Issue"
    ) {
        val viewModel = remember {
            AppViewModel(
                tokenStorage = FileTokenStorage(),
                asrEngine = DesktopTinyAsrEngine(),
                queueManager = createFileOfflineQueue()
            )
        }
        App(viewModel)
    }
}
