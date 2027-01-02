package com.cybernhl.voice2issue

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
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
import java.io.File
import java.security.MessageDigest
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
    private var contextVocab: List<String> = emptyList() // 由呼叫端 setContextVocab 注入，模組不綁業務詞彙
    private var models: Long = 0
    private var session: Long = 0
    private var recordJob: Job? = null
    @Volatile private var recording = false

    private val events = TinyAsrEventAccumulator()

    override fun setContextVocab(vocab: List<String>) {
        contextVocab = vocab
    }

    override fun startListening() {
        if (recording) return
        if (!TinyAsrNative.loaded) {
            _state.value = AsrState.Error("native library 未載入（libtinyasr_jni.so 缺失）")
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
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
                events.reset()
                _state.value = AsrState.Listening("")
                recordLoop()
                // stopListening 把 recording=false 後走到這裡，做 finish 定稿
                val eventsJson = TinyAsrNative.nativeSessionFinish(session)
                events.apply(eventsJson)
                _state.value = AsrState.Finished(events.text.trim())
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
                val eventsJson = TinyAsrNative.nativeSessionPush(
                    session, if (read == floats.size) floats else floats.copyOf(read)
                )
                events.apply(eventsJson)
                _state.value = AsrState.Listening(events.text)
            }
        } finally {
            try { recorder.stop() } catch (e: Exception) { }
            recorder.release()
        }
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
        verifySha256(asrFile)
        verifySha256(vadFile)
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

    private suspend fun downloadModels(asrFile: File, vadFile: File) = withContext(Dispatchers.IO) {
        val libVersion = TinyAsrNative.nativeVersion()
        val modelsJson = fetchText(TinyAsrModels.MODELS_JSON_URL)
        if (!asrFile.exists()) {
            downloadGzip(TinyAsrModels.resolveModelUrl(modelsJson, LANG, libVersion), asrFile, "下載 TinyASR 中文模型")
        }
        if (!vadFile.exists()) {
            downloadGzip(TinyAsrModels.resolveModelUrl(modelsJson, "silero-vad", libVersion), vadFile, "下載語音活動偵測模型")
        }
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
        // 記錄解壓後檔案的 SHA256，之後每次載入比對（models.json 無 hash，屬 TOFU）
        File(target.path + ".sha256").writeText(sha256Hex(target))
    }

    private fun verifySha256(file: File) {
        val sidecar = File(file.path + ".sha256")
        if (!sidecar.exists()) return
        val expected = sidecar.readText().trim()
        if (!expected.equals(sha256Hex(file), ignoreCase = true)) {
            file.delete(); sidecar.delete()
            throw IllegalStateException("模型檔 SHA256 不符（${file.name}），已刪除，請再按一次重新下載")
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val LANG = "zh-Hant"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms
    }
}
