package com.cybernhl.voice2issue

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun QrCodeImage(text: String, modifier: Modifier) {
    Text("iOS 版尚未支援顯示 QR，請改用貼上匯入。", modifier = modifier)
}
