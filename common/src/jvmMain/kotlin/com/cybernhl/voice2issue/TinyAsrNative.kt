package com.cybernhl.voice2issue

import java.io.File

/**
 * TinyASR C API 的 JNI 橋（Desktop 版，cpp/tinyasr_jni.cpp 與 Android 共用）。
 * 載入順序：環境變數 VOICE2ISSUE_NATIVE_LIB 指定路徑 → java.library.path →
 * 工作目錄 native/ → ~/.voice2issue/native/。找不到時 loaded=false，引擎回 Error 不 crash。
 */
object TinyAsrNative {
    val loaded: Boolean = tryLoad()

    private fun tryLoad(): Boolean {
        val candidates = mutableListOf<File>()
        System.getenv("VOICE2ISSUE_NATIVE_LIB")?.let { candidates += File(it) }
        val libName = System.mapLibraryName("tinyasr_jni")
        candidates += File("native", libName)
        candidates += File(System.getProperty("user.home"), ".voice2issue/native/$libName")
        for (candidate in candidates) {
            try {
                if (candidate.isFile) {
                    System.load(candidate.absolutePath)
                    return true
                }
            } catch (e: UnsatisfiedLinkError) {
                // 繼續試下一個候選
            }
        }
        return try {
            System.loadLibrary("tinyasr_jni")
            true
        } catch (e: UnsatisfiedLinkError) {
            false
        }
    }

    external fun nativeVersion(): Int
    external fun nativeLoad(asrPath: String, vadPath: String, err: Array<String>): Long
    external fun nativeSetThreads(models: Long, threads: Int)
    external fun nativeSessionNew(models: Long, lang: String, context: String, err: Array<String>): Long
    external fun nativeSessionPush(session: Long, pcm: FloatArray): String
    external fun nativeSessionFinish(session: Long): String
    external fun nativeSessionFree(session: Long)
    external fun nativeFree(models: Long)
}
