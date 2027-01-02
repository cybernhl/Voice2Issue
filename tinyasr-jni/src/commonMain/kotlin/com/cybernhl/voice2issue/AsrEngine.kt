package com.cybernhl.voice2issue

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

sealed class AsrState {
    object Idle : AsrState()
    /** 模型下載 / 載入中（真 TinyASR 第一次啟動）。 */
    data class Loading(val message: String, val progress: Float? = null) : AsrState()
    data class Listening(val partialText: String) : AsrState()
    data class Finished(val finalText: String) : AsrState()
    data class Error(val message: String) : AsrState()
}

interface AsrEngine {
    val state: StateFlow<AsrState>
    fun setContextVocab(vocab: List<String>)
    fun startListening()
    fun stopListening()
    fun simulateSpeech(fullText: String)
    /** 釋放 native 模型等資源；預設不做事。 */
    fun release() {}
}

/**
 * 模擬引擎：只給 UI 測試 / desktop 用，不收音。
 * Android 真引擎見 app/androidApp 的 TinyAsrEngine（JNI + AudioRecord）。
 */
class SimulatedTinyAsrEngine(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default)
) : AsrEngine {
    private val _state = MutableStateFlow<AsrState>(AsrState.Idle)
    override val state: StateFlow<AsrState> = _state

    private var contextVocab: List<String> = emptyList() // 由呼叫端 setContextVocab 注入，模組不綁業務詞彙
    private var listeningJob: Job? = null

    override fun setContextVocab(vocab: List<String>) {
        this.contextVocab = vocab
    }

    override fun startListening() {
        simulateSpeech(
            "你在Evento那一串跟一下，跟他說我在交付你這個任務，你在開發中，" +
            "就是用issue發配任務，然後成果寫到另外新的report去，" +
            "你只有SH key，token我這邊是Report擁有人我會填，" +
            "建置要用Get Action，不要一直問我權限，tinyASR可以用最新版"
        )
    }

    override fun stopListening() {
        listeningJob?.cancel()
        val current = _state.value
        if (current is AsrState.Listening) {
            _state.value = AsrState.Finished(current.partialText)
        } else {
            _state.value = AsrState.Idle
        }
    }

    override fun simulateSpeech(fullText: String) {
        listeningJob?.cancel()
        listeningJob = scope.launch {
            val words = fullText.chunked(4)
            var currentText = ""
            for (chunk in words) {
                currentText += chunk
                _state.value = AsrState.Listening(currentText)
                delay(300)
            }
            delay(500)
            _state.value = AsrState.Finished(fullText)
        }
    }
}
