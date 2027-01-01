# Voice2Issue

A cross-platform voice-to-text application that converts speech into text and seamlessly creates new GitHub Issues or adds comments to existing Issues in a specified repository. Designed for fast, hands-free note-taking and issue management.

定位：Voice-driven GitHub Workflow——用講話操作 GitHub：開新 Issue、追加到上次那張、記錄 Bug、整理成 Feature Request。

手機講話 → 語音辨識（TinyASR，離線）→ 校正逐字稿 → 在
`cybernhl/event-doorbell` 開一個明文 GitHub issue 派任務 → 各 Muse 自己接任務。
目的是不用打字就能派任務。

## 現況（2027-01-01）

- [x] 規格：`docs/SPEC.md`
- [x] Python POC：`poc/voice_task_poc.py`（逐字稿校正、原始版保留、
      client UUID 防重複、mock 建 issue、四種語音指令意圖判讀；7 項測試）
- [x] Android App 骨架：JetBrains Compose Multiplatform（`shared` commonMain UI＋邏輯，
      未來可擴通用版；`androidApp` 入口），minSdk 24 / compileSdk 36
- [x] GitHub Actions 建置 APK：`.github/workflows/build-apk.yml`
      （Gradle 9.4.1 / AGP 9.2.1 / Kotlin 2.4.20 / Compose Multiplatform 1.11.1，JDK 17）
- [x] TinyASR 聽寫接上：JNI bridge（`app/androidApp/src/main/cpp`）＋ AudioRecord 16kHz 串流、
      `zh-Hant` 模型與 Silero VAD 依 models.json 版本規則下載解壓快取、`set_context` 專有名詞偏置。
      staticlib 本機用 `tools/build-tinyasr-android.ps1` 建（來源 `ref/tinyasr`，不進 git），CI 自動建並記錄 commit SHA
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
- App 開 issue：GitHub token 由 repo 擁有人在 App 內填入一次，
  以 Android Keystore 加密存手機本機，不寫進 APK 或本 repo。
  SSH key 不能開 issue，兩者分開。

## POC 執行

```bash
cd poc
python3 -m unittest -v
python3 voice_task_poc.py            # dry-run mock，不連網
GITHUB_TOKEN=... python3 voice_task_poc.py --send "任務內容"   # 真實開 issue
```
