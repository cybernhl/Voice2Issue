package com.cybernhl.voice2issue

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
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine

/**
 * Desktop 真 TinyASR 引擎：javax.sound 收音 16 kHz mono -> JNI session。
 * 模型第一次用時下載到 ~/.voice2issue/tinyasr/（含進度），之後離線可用。
 * 下載後記錄 SHA256 sidecar，之後載入前比對（models.json 無 hash，屬 TOFU 校驗）。
 */
class DesktopTinyAsrEngine(
    private val dataDir: File = File(System.getProperty("user.home"), ".voice2issue")
) : AsrEngine {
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
            _state.value = AsrState.Error(
                "找不到 native library（libtinyasr_jni）。請把建置產物放到 native/ 或設定 VOICE2ISSUE_NATIVE_LIB。"
            )
            return
        }
        recording = true
        recordJob = scope.launch(Dispatchers.IO) {
            try {
                ensureModelsLoaded()
                val err = arrayOf("")
                session = TinyAsrNative.nativeSessionNew(
                    models, TinyAsrModels.LANG, contextVocab.joinToString(" "), err
                )
                if (session == 0L) throw IllegalStateException(err[0].ifBlank { "session 建立失敗" })
                events.reset()
                _state.value = AsrState.Listening("")
                recordLoop()
                events.apply(TinyAsrNative.nativeSessionFinish(session))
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
        recording = false
    }

    override fun simulateSpeech(fullText: String) {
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

    private fun recordLoop() {
        val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)
        val info = DataLine.Info(TargetDataLine::class.java, format)
        if (!AudioSystem.isLineSupported(info)) {
            throw IllegalStateException("找不到可用的麥克風輸入（16 kHz mono）")
        }
        val line = AudioSystem.getLine(info) as TargetDataLine
        val buffer = ByteArray(CHUNK_SAMPLES * 2)
        val floats = FloatArray(CHUNK_SAMPLES)
        try {
            line.open(format)
            line.start()
            while (recording) {
                val read = line.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val samples = read / 2
                for (i in 0 until samples) {
                    val value = (buffer[i * 2].toInt() and 0xFF) or (buffer[i * 2 + 1].toInt() shl 8)
                    floats[i] = value / 32768f
                }
                events.apply(
                    TinyAsrNative.nativeSessionPush(
                        session, if (samples == floats.size) floats else floats.copyOf(samples)
                    )
                )
                _state.value = AsrState.Listening(events.text)
            }
        } finally {
            try { line.stop() } catch (e: Exception) { }
            line.close()
        }
    }

    private suspend fun ensureModelsLoaded() {
        if (models != 0L) return
        val dir = File(dataDir, "tinyasr").apply { mkdirs() }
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
            asrFile.delete(); vadFile.delete()
            File(asrFile.path + ".sha256").delete(); File(vadFile.path + ".sha256").delete()
            throw IllegalStateException("模型載入失敗：${err[0]}（已刪除，下次重新下載）")
        }
        TinyAsrNative.nativeSetThreads(models, 2)
    }

    private suspend fun downloadModels(asrFile: File, vadFile: File) = withContext(Dispatchers.IO) {
        val libVersion = TinyAsrNative.nativeVersion()
        val modelsJson = fetchText(TinyAsrModels.MODELS_JSON_URL)
        if (!asrFile.exists()) {
            downloadGzip(TinyAsrModels.resolveModelUrl(modelsJson, TinyAsrModels.LANG, libVersion), asrFile, "下載 TinyASR 中文模型")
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
        // 記錄解壓後檔案的 SHA256，之後每次載入比對（TOFU）
        File(target.path + ".sha256").writeText(sha256Hex(target))
    }

    private fun verifySha256(file: File) {
        val sidecar = File(file.path + ".sha256")
        if (!sidecar.exists()) return // 舊下載沒有 sidecar，下次下載才記錄
        val expected = sidecar.readText().trim()
        val actual = sha256Hex(file)
        if (!expected.equals(actual, ignoreCase = true)) {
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
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600
    }
}
