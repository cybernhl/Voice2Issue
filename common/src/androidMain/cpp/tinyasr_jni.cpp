// TinyASR C API -> JNI bridge. 對應 Kotlin: com.cybernhl.voice2issue.TinyAsrNative
// 真 staticlib 由 tools/build-tinyasr-android.ps1 建好放進 cpp/prebuilt/arm64-v8a/；
// 沒有 prebuilt 時 CMake 定義 TINYASR_STUB，這裡提供回錯誤的 stub，App 仍可編譯執行。
#include <jni.h>
#include <cstring>
#include <string>
#include "tinyasr.h" // from ref/tinyasr submodule

#ifdef TINYASR_STUB
extern "C" {
uint32_t tinyasr_version(void) { return 0; }
tinyasr_models *tinyasr_load_file(const char *, const char *, char *err, size_t err_len) {
    if (err && err_len) std::snprintf(err, err_len, "libtinyasr.a not built; run tools/build-tinyasr-android.ps1");
    return nullptr;
}
void tinyasr_set_threads(tinyasr_models *, uint32_t) {}
void tinyasr_free(tinyasr_models *) {}
tinyasr_session *tinyasr_session_new(const tinyasr_models *, const char *, double (*)(void),
                                     uint32_t, int, char *err, size_t err_len) {
    if (err && err_len) std::snprintf(err, err_len, "libtinyasr.a not built");
    return nullptr;
}
void tinyasr_session_set_context(tinyasr_session *, const char *, const char *, const char *, float) {}
const char *tinyasr_session_push(tinyasr_session *, const float *, size_t) { return "[]"; }
const char *tinyasr_session_finish(tinyasr_session *) { return "[]"; }
void tinyasr_session_free(tinyasr_session *) {}
}
#endif

namespace {
std::string jstringToUtf8(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

void setErr(JNIEnv *env, jobjectArray err, const char *message) {
    if (!err || env->GetArrayLength(err) < 1) return;
    env->SetObjectArrayElement(err, 0, env->NewStringUTF(message ? message : ""));
}
}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeVersion(JNIEnv *, jobject) {
    return static_cast<jint>(tinyasr_version());
}

JNIEXPORT jlong JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeLoad(
        JNIEnv *env, jobject, jstring asr_path, jstring vad_path, jobjectArray err) {
    char err_buf[512] = {0};
    tinyasr_models *models = tinyasr_load_file(
            jstringToUtf8(env, asr_path).c_str(),
            jstringToUtf8(env, vad_path).c_str(),
            err_buf, sizeof(err_buf));
    if (!models) setErr(env, err, err_buf);
    return reinterpret_cast<jlong>(models);
}

JNIEXPORT void JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeSetThreads(
        JNIEnv *, jobject, jlong models, jint threads) {
    tinyasr_set_threads(reinterpret_cast<tinyasr_models *>(models),
                        static_cast<uint32_t>(threads));
}

JNIEXPORT jlong JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeSessionNew(
        JNIEnv *env, jobject, jlong models, jstring lang, jstring context, jobjectArray err) {
    char err_buf[512] = {0};
    tinyasr_session *session = tinyasr_session_new(
            reinterpret_cast<tinyasr_models *>(models),
            jstringToUtf8(env, lang).c_str(), nullptr, 0, 0, err_buf, sizeof(err_buf));
    if (!session) {
        setErr(env, err, err_buf);
        return 0;
    }
    std::string ctx = jstringToUtf8(env, context);
    if (!ctx.empty()) {
        // 專有名詞偏置：title 優先級最高，score 0 = 預設 1.5
        tinyasr_session_set_context(session, ctx.c_str(), nullptr, nullptr, 0.0f);
    }
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jstring JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeSessionPush(
        JNIEnv *env, jobject, jlong session, jfloatArray pcm) {
    jsize n = env->GetArrayLength(pcm);
    jfloat *data = env->GetFloatArrayElements(pcm, nullptr);
    const char *events = tinyasr_session_push(
            reinterpret_cast<tinyasr_session *>(session), data, static_cast<size_t>(n));
    std::string copy = events ? events : "[]";
    env->ReleaseFloatArrayElements(pcm, data, JNI_ABORT);
    return env->NewStringUTF(copy.c_str());
}

JNIEXPORT jstring JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeSessionFinish(
        JNIEnv *env, jobject, jlong session) {
    const char *events = tinyasr_session_finish(reinterpret_cast<tinyasr_session *>(session));
    return env->NewStringUTF(events ? events : "[]");
}

JNIEXPORT void JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeSessionFree(
        JNIEnv *, jobject, jlong session) {
    tinyasr_session_free(reinterpret_cast<tinyasr_session *>(session));
}

JNIEXPORT void JNICALL
Java_com_cybernhl_voice2issue_TinyAsrNative_nativeFree(
        JNIEnv *, jobject, jlong models) {
    tinyasr_free(reinterpret_cast<tinyasr_models *>(models));
}

}  // extern "C"
