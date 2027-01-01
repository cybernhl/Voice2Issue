package com.cybernhl.voice2issue.desktop

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.cybernhl.voice2issue.App

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Voice2Issue"
    ) {
        App()
    }
}
