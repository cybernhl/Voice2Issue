package com.cybernhl.voice2issue

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * iOS ASR 尚未接（M6 stub）：介面先就位，按聽寫明確回 Error，不假裝可用。
 * 之後接 TinyASR iOS staticlib 或 Speech framework 時實作這裡。
 */
class IosTinyAsrEngine : AsrEngine {
    private val _state = MutableStateFlow<AsrState>(AsrState.Idle)
    override val state: StateFlow<AsrState> = _state

    override fun setContextVocab(vocab: List<String>) {}

    override fun startListening() {
        _state.value = AsrState.Error("iOS 語音辨識尚未接上（M6 stub），請先用 Android / Desktop 版")
    }

    override fun stopListening() {
        _state.value = AsrState.Idle
    }

    override fun simulateSpeech(fullText: String) {
        _state.value = AsrState.Finished(fullText)
    }
}
