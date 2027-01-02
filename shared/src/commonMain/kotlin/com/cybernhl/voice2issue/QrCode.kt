package com.cybernhl.voice2issue

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 顯示 QR code；iOS 先不支援（顯示說明文字）。內容可能含 token，呼叫端負責警告。 */
@Composable
expect fun QrCodeImage(text: String, modifier: Modifier = Modifier)
