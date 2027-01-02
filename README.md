# Voice2Issue

A cross-platform voice-to-text application that converts speech into text and seamlessly creates new GitHub Issues or adds comments to existing Issues in a specified repository. Designed for fast, hands-free note-taking and issue management.

定位：Voice-driven GitHub Workflow——用講話操作 GitHub：開新 Issue、追加到上次那張、記錄 Bug、整理成 Feature Request。

手機講話 → 語音辨識（TinyASR，離線）→ 校正逐字稿 → 在
`cybernhl/event-doorbell` 開一個明文 GitHub issue 派任務 → 各 Muse 自己接任務。
目的是不用打字就能派任務。

## 現況（2027-01-02，版本 0.2.0）

- [x] 規格：`docs/SPEC.md`
- [x] Python POC：`poc/voice_task_poc.py`（逐字稿校正、原始版保留、
      client UUID 防重複、mock 建 issue、四種語音指令意圖判讀；7 項測試）
- [x] 模組化：邏輯＋ASR 已搬到獨立 repo `cybernhl/tinyasr-kmp`（JitPack 座標 `com.github.cybernhl:tinyasr-kmp`，過渡期 submodule+composite build）、`:shared` Compose UI、
      `:androidApp` 入口、`:desktopApp` 入口；里程碑見 `docs/MILESTONES.md`
- [x] UI 一個螢幕：模型下載進度在上方、逐字稿中間、大按鈕下方拇指區、意圖/指派/設定用 dialog
- [x] Desktop 真 TinyASR 引擎（`:common` jvmMain，javax.sound 收音；**Windows 實機聽寫已驗證**
      2027-01-02 使用者截圖；本機建 dll：`tools/build-tinyasr-desktop.ps1`，需 libs/tinyasr-kmp/tinyasr＋Cargo＋g++，
      產物放 `native/` 與 `~/.voice2issue/native/`；Linux/macOS 僅 CI 編譯驗證）
- [~] iOS：ASR stub＋CI 編譯驗證，尚不可用
- [x] GitHub Actions 建置：`.github/workflows/build-apk.yml` 四平台 job
      （Android APK artifact `Voice2Issue-debug-apk` 含 libtinyasr_jni.so、desktop-linux/windows/macos
      native＋打包產物、ios-compile）；Gradle 9.4.1、JDK 17
- [x] TinyASR 聽寫接上：JNI bridge（`libs/tinyasr-kmp/src/androidMain/cpp`，TinyASR 上游以 git submodule 掛在 `libs/tinyasr-kmp/tinyasr` 釘版）＋ AudioRecord 16kHz 串流、
      `zh-Hant` 模型與 Silero VAD 依 models.json 版本規則下載解壓快取、`set_context` 專有名詞偏置。
      staticlib 本機用 `tools/build-tinyasr-android.ps1` 建（來源 `libs/tinyasr-kmp/tinyasr`，不進 git），CI 自動建並記錄 commit SHA
- [x] GitHub API 真實送出：Ktor 建 issue / 追加 comment、client UUID 防重複搜尋、
      token Android Keystore AES-GCM 加密儲存、離線佇列落盤重試、上次 issue 編號持久化

## 設計原則

- 辨識錯了也不能漏掉：原始逐字稿永遠保留，校正版另外附，修正清單透明；
  接收端 Muse 對照兩版推估意圖，ack 時複述理解，使用者在 issue 更正。
- 三層校正：TinyASR `set_context` 專有名詞偏置 → App 誤辨詞彙表 →
  接收端推估＋ack 複述把關。
- 防漏閉環：client UUID 防重複、送出失敗佇列重試、無 ack 視為待處理。
- 建置一律走 GitHub Actions，不在本地 VM 建置。
- TinyASR 用最新版，建置時記錄實際 commit SHA。

## 認證

- 開發 push：SSH deploy key（Muse 333e931）。
- App 開 issue：GitHub token 由 repo 擁有人在 App 內填入一次，不寫進 APK 或本 repo。
  Android 以 Keystore AES-GCM 加密；Desktop 存 ~/.voice2issue（AES-GCM＋金鑰檔 0600，
  非 OS keychain，只能防明文外流）。SSH key 不能開 issue，兩者分開。
- 模型完整性：models.json 無 hash 欄位，下載後記錄 SHA256 sidecar、之後載入比對（TOFU）。

## POC 執行

```bash
cd poc
python3 -m unittest -v
python3 voice_task_poc.py            # dry-run mock，不連網
GITHUB_TOKEN=... python3 voice_task_poc.py --send "任務內容"   # 真實開 issue
```

## Rust Desktop（雙建置）

同一個 `app/`、`shared/` 目錄雙建置系統並存：Kotlin 走 Gradle，Rust 走 Cargo
（根目錄 `Cargo.toml` workspace，members: `app`, `shared`）。
`cargo run --release -p voice2issue` 啟動純 Rust 版（egui UI、TinyASR crate 直連、
cpal 收音）；設定/佇列與 Kotlin Desktop 共用 `~/.voice2issue/`。
