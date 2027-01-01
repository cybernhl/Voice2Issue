package com.cybernhl.voice2issue

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * 真 TinyASR 引擎：AudioRecord 16 kHz mono -> JNI session_push -> 事件 JSON。
 * 模型不在 APK 裡：第一次用時依 models.json 版本規則下載 zh-Hant + silero-vad，
 * 解壓到 filesDir/tinyasr/，之後離線可用。語言固定 zh-Hant（一次一種語言）。
 */
class TinyAsrEngine(private val context: Context) : AsrEngine {
    private val _state = MutableStateFlow<AsrState>(AsrState.Idle)
    override val state: StateFlow<AsrState> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var contextVocab: List<String> = CONTEXT_VOCAB
    private var models: Long = 0
    private var session: Long = 0
    private var recordJob: Job? = null
    @Volatile private var recording = false

    // 事件累積：commit 是定稿，partial 是未定稿（open + tail），replace 換全部
    private var committed = StringBuilder()
    private var partial = ""

    override fun setContextVocab(vocab: List<String>) {
        contextVocab = vocab
    }

    override fun startListening() {
        if (recording) return
        if (!TinyAsrNative.loaded) {
            _state.value = AsrState.Error("native library 未載入（libtinyasr_jni.so 缺失）")
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = AsrState.Error("需要麥克風權限，請授權後再按一次")
            return
        }
        recording = true
        recordJob = scope.launch(Dispatchers.IO) {
            try {
                ensureModelsLoaded()
                val err = arrayOf("")
                session = TinyAsrNative.nativeSessionNew(
                    models, LANG, contextVocab.joinToString(" "), err
                )
                if (session == 0L) throw IllegalStateException(err[0].ifBlank { "session 建立失敗" })
                committed = StringBuilder()
                partial = ""
                _state.value = AsrState.Listening("")
                recordLoop()
                // stopListening 把 recording=false 後走到這裡，做 finish 定稿
                val events = TinyAsrNative.nativeSessionFinish(session)
                applyEvents(events)
                _state.value = AsrState.Finished((committed.toString() + partial).trim())
            } catch (e: Exception) {
                _state.value = AsrState.Error(e.message ?: e.javaClass.simpleName)
            } finally {
                recording = false
                if (session != 0L) {
                    TinyAsrNative.nativeSessionFree(session)
                    session = 0
                }
            }
        }
    }

    override fun stopListening() {
        recording = false // recordLoop 結束後在同一 coroutine 做 finish
    }

    override fun simulateSpeech(fullText: String) {
        // 保留 UI 測試按鈕：不收音，逐段吐字
        recordJob?.cancel()
        recordJob = scope.launch {
            var current = ""
            for (chunk in fullText.chunked(4)) {
                if (!isActive) return@launch
                current += chunk
                _state.value = AsrState.Listening(current)
                delay(300)
            }
            delay(500)
            _state.value = AsrState.Finished(fullText)
        }
    }

    override fun release() {
        recording = false
        recordJob?.cancel()
        scope.launch(Dispatchers.IO) {
            if (session != 0L) { TinyAsrNative.nativeSessionFree(session); session = 0 }
            if (models != 0L) { TinyAsrNative.nativeFree(models); models = 0 }
        }
    }

    private suspend fun recordLoop() {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val recorder = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, SAMPLE_RATE)) // 至少 0.5 秒
            .build()
        val shorts = ShortArray(CHUNK_SAMPLES)
        val floats = FloatArray(CHUNK_SAMPLES)
        try {
            recorder.startRecording()
            while (recording) {
                val read = recorder.read(shorts, 0, shorts.size)
                if (read <= 0) continue
                for (i in 0 until read) floats[i] = shorts[i] / 32768f
                val events = TinyAsrNative.nativeSessionPush(
                    session, if (read == floats.size) floats else floats.copyOf(read)
                )
                applyEvents(events)
                _state.value = AsrState.Listening(committed.toString() + partial)
            }
        } finally {
            try { recorder.stop() } catch (e: Exception) { }
            recorder.release()
        }
    }

    /** 解析 tinyasr 事件 JSON 陣列，更新 committed / partial。 */
    private fun applyEvents(eventsJson: String) {
        if (eventsJson.isBlank()) return
        val events = JSONArray(eventsJson)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.optString("type")) {
                "commit" -> {
                    committed.append(wordsText(event.optJSONArray("words")))
                    partial = ""
                }
                "partial" -> {
                    partial = wordsText(event.optJSONArray("open")) +
                        wordsText(event.optJSONArray("tail"))
                }
                "replace" -> {
                    committed = StringBuilder(wordsText(event.optJSONArray("words")))
                    partial = ""
                }
                // "eou"：句子結束機率，UI 不需要處理
            }
        }
    }

    private fun wordsText(words: JSONArray?): String {
        if (words == null) return ""
        val sb = StringBuilder()
        for (i in 0 until words.length()) {
            val word: JSONObject = words.getJSONObject(i)
            val text = word.optString("text")
            if (sb.isNotEmpty() && !word.optBoolean("join", false) && needsSpace(sb.last(), text)) {
                sb.append(' ')
            }
            sb.append(text)
        }
        return sb.toString()
    }

    // 中文字之間不加空格；英文詞之間加
    private fun needsSpace(prev: Char, next: String): Boolean {
        if (next.isEmpty()) return false
        val first = next.first()
        return prev.code < 128 && first.code < 128 && prev.isLetterOrDigit() && first.isLetterOrDigit()
    }

    private suspend fun ensureModelsLoaded() {
        if (models != 0L) return
        val dir = File(context.filesDir, "tinyasr").apply { mkdirs() }
        val asrFile = File(dir, "zh.tzf")
        val vadFile = File(dir, "silero_vad.onnx")
        if (!asrFile.exists() || !vadFile.exists()) {
            _state.value = AsrState.Loading("第一次使用：下載 TinyASR 中文模型（約 35 MB）…")
            downloadModels(asrFile, vadFile)
        }
        _state.value = AsrState.Loading("載入 TinyASR 模型…")
        val err = arrayOf("")
        models = TinyAsrNative.nativeLoad(asrFile.absolutePath, vadFile.absolutePath, err)
        if (models == 0L) {
            // 模型檔損壞/版本不合：刪掉，下次重新下載
            asrFile.delete(); vadFile.delete()
            throw IllegalStateException("模型載入失敗：${err[0]}")
        }
        TinyAsrNative.nativeSetThreads(models, 2)
    }

    /** 依 INTEGRATION.md 版本規則：每個 code 取 version <= nativeVersion 的最高版。 */
    private suspend fun downloadModels(asrFile: File, vadFile: File) = withContext(Dispatchers.IO) {
        val libVersion = TinyAsrNative.nativeVersion()
        val entries = JSONArray(fetchText(MODELS_JSON_URL))
        fun resolve(code: String): String {
            var bestVersion = -1
            var bestUrl: String? = null
            for (i in 0 until entries.length()) {
                val entry = entries.getJSONObject(i)
                val version = entry.optInt("version", Int.MAX_VALUE)
                if (version > libVersion || version <= bestVersion) continue
                val languages = entry.getJSONArray("languages")
                for (j in 0 until languages.length()) {
                    if (languages.getString(j).equals(code, ignoreCase = true)) {
                        bestVersion = version
                        bestUrl = entry.getString("model")
                    }
                }
            }
            return bestUrl ?: throw IllegalStateException("models.json 找不到 $code（lib v$libVersion）")
        }
        if (!asrFile.exists()) downloadGzip(resolve(LANG), asrFile, "下載 TinyASR 中文模型")
        if (!vadFile.exists()) downloadGzip(resolve("silero-vad"), vadFile, "下載語音活動偵測模型")
    }

    private fun fetchText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 30_000
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun downloadGzip(url: String, target: File, label: String) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 120_000
        val total = conn.contentLengthLong
        val tmp = File(target.parentFile, target.name + ".tmp")
        var downloaded = 0L
        var lastPercent = -1
        // 邊下載邊解壓，同時以壓縮檔位元組數回報進度給 UI 進度條
        val counting = object : java.io.FilterInputStream(conn.inputStream) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) {
                    downloaded += n
                    if (total > 0) {
                        val percent = (downloaded * 100 / total).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            _state.value = AsrState.Loading(
                                "$label… $percent%（${downloaded / 1_000_000} / ${total / 1_000_000} MB）",
                                progress = downloaded.toFloat() / total
                            )
                        }
                    }
                }
                return n
            }
        }
        GZIPInputStream(counting).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output) }
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private companion object {
        const val LANG = "zh-Hant"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms
        const val MODELS_JSON_URL =
            "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models.json"
    }
}
