# tinyasr-jni

Kotlin Multiplatform wrapper around [Telegram TinyASR](https://github.com/dkaraush/tinyasr)
(Rust, C API): JNI bridge + streaming dictation engines for Android and Desktop (JVM),
iOS stub. Extracted from Voice2Issue; contains ASR only, no app/business logic.

## Usage (JitPack, after standalone repo is created)

```kotlin
repositories { maven("https://jitpack.io") }
dependencies {
    implementation("com.github.cybernhl:tinyasr-jni:0.1.0")
}
```

```kotlin
val engine: AsrEngine = TinyAsrEngine(context)        // Android
val engine: AsrEngine = DesktopTinyAsrEngine()        // Desktop JVM
engine.setContextVocab(listOf("GitHub", "issue"))
engine.startListening()                                // state: StateFlow<AsrState>
```

First use downloads the zh-Hant model + Silero VAD (~35 MB, progress in
`AsrState.Loading`), then works offline. Model integrity: SHA256 sidecar (TOFU),
upstream models.json has no hash field.

## Platform matrix

| Platform | Engine | Native | Status |
|---|---|---|---|
| Android arm64 | AudioRecord 16 kHz | CMake JNI + Rust staticlib in AAR | verified on device |
| Windows x64 | javax.sound | tinyasr_jni.dll (MSVC/MinGW) | verified on device 2027-01-02 |
| Linux x64 | javax.sound | libtinyasr_jni.so | CI build only |
| macOS arm64 | javax.sound | libtinyasr_jni.dylib | CI build only |
| iOS | stub (explicit Error) | — | not usable yet |

Desktop native loading order: `VOICE2ISSUE_NATIVE_LIB` env → packaged app
`native/` → `./native/` → `~/.voice2issue/native/` → java.library.path.

## Building native libs

Rust staticlib per platform (`cargo build --release --features c-api`), then
compile `src/androidMain/cpp/tinyasr_jni.cpp` against it (CMake on Android,
g++/cl/clang++ on Desktop). See Voice2Issue CI workflow and
`tools/build-tinyasr-desktop.ps1` for reference commands.
