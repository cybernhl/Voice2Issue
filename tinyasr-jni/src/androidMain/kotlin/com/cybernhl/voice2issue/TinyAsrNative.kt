package com.cybernhl.voice2issue

/**
 * TinyASR C API 的 JNI 橋（cpp/tinyasr_jni.cpp）。
 * handle 是 native 指標（0 = 失敗，原因寫在 err[0]）。
 * native 呼叫會阻塞，只能在背景執行緒呼叫。
 */
object TinyAsrNative {
    val loaded: Boolean = try {
        System.loadLibrary("tinyasr_jni")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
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
