package com.cybernhl.voice2issue

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/**
 * iOS 入口：共用 Compose UI + iOS ASR stub（M6，真 ASR 未接，明確回 Error）。
 * token/佇列目前 in-memory；真接時比照 Desktop 檔案版或 Keychain。
 */
fun MainViewController(): UIViewController = ComposeUIViewController {
    App(AppViewModel(asrEngine = IosTinyAsrEngine()))
}
