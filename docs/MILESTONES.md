# Voice2Issue 里程碑（跨平台 / 模組化）

模組切分原則：UI 歸 UI、Logic 歸 Logic、平台實作歸平台。

| 模組 | 內容 | 平台 |
|---|---|---|
| `:common` | 邏輯：任務解析/誤辨校正、意圖、GitHub API、離線佇列、token 儲存介面、ASR 引擎介面與狀態（含下載進度）、AppViewModel。**無 Compose** | KMP：Android / JVM / iOS |
| `:shared` | UI：Compose 畫面（一個螢幕、dialog 選意圖/指派/設定），只依賴 `:common` | Compose Multiplatform |
| `:androidApp` | Android 入口 + 權限（平台實作在 `:common` androidMain：TinyASR JNI、AudioRecord、Keystore、持久佇列） | Android |
| `:desktopApp` | Desktop 入口（真引擎在 `:common` jvmMain） | JVM |

## 里程碑

- [x] **M0 骨架與 POC**：Python POC、意圖路由、Actions 建置 APK。
- [x] **M1 Android 端到端**：TinyASR JNI 聽寫、模型下載、Keystore token、離線佇列、名冊 ID。
- [x] **M2 UI 一個螢幕**：下載進度在上方、逐字稿中間、大按鈕在下方拇指區
      （下載 → 講話 → 停止 → 繼續講/送出），意圖/指派/設定用 dialog。
- [x] **M3 Logic 抽出 `:common`**：邏輯與 ASR 介面離開 UI 模組，測試跟著邏輯走（`:common:jvmTest`）。
- [x] **M4 ASR 平台實作歸位**：TinyASR 引擎、JNI/CMake、Keystore token、持久佇列移到 `:common` androidMain，
      androidApp 只剩入口與權限。desktop JVM 版 TinyASR 併入 M5。
- [x] **M5 Desktop 真聽寫**：`:common` jvmMain 真 TinyASR 引擎（javax.sound 收音、模型下載進度、
      SHA256 sidecar）、檔案版 token/佇列（~/.voice2issue，AES-GCM 非 OS keychain）。
      **Windows runtime 已由使用者實機驗證聽寫成功（2027-01-02 截圖證據）**：本機 Cargo+g++(MinGW)
      建 tinyasr_jni.dll（5.95MB，`tools/build-tinyasr-desktop.ps1`，commit 9837f14）放 native/ 後
      真聽寫出字、意圖/指派/送出 UI 正常。Linux/macOS runtime 尚未實機驗證（CI 編譯＋native 建置）。
- [~] **M6 iOS**：SwiftUI 入口＋shared MainViewController（Compose）已接，ASR 維持 stub（明確 Error，
      不假裝可用）；CI macos compileKotlinIosArm64 驗證共用程式可編。真 ASR 接法：Rust 建
      aarch64-apple-ios staticlib → cinterop .def 宣告 C API → IosTinyAsrEngine 用 AVAudioEngine
      16kHz 收音餵 session（比照 Desktop 引擎）；或改用 Speech framework（需權限與網路/離線模型評估）。
      尚未實作與實機驗證，iOS 尚不可用。
- [~] **M7 發佈**：版本 0.2.0；模型下載 SHA256 sidecar 校驗（models.json 無 hash，TOFU：下載時記錄、之後比對）。
      正式簽名 keystore 需 repo 擁有人本人產生/保管，未做；錯誤回報未做。

## 決策紀錄

- ASR 介面（`AsrEngine`/`AsrState`，含下載進度）放 `:common` commonMain；
  各平台引擎是 actual 實作，UI 只看狀態流，不碰平台 API。
- ViewModel 放 `:common`（lifecycle-viewmodel 是 multiplatform），UI 只 collect state。
- token/佇列以介面放 `:common`，加密與持久化是平台實作（Android Keystore 先行）。

## QR profile 匯入（2027-01-02 原型）

- 格式 `voice2issue://profile/v1?d=<base64url(JSON)>`：v、repo、assignee、token（可選）、
  exp（預設 10 分鐘）、nonce。編解碼在 `:common` ProfileCodec，附單元測試。
- exp 驗證容忍 ±5 分鐘時鐘偏差（裝置時間不準不誤殺；有效窗最多多 5 分鐘）。
- token 只在使用者主動勾選產生 QR 時放入；QR 等同 token 本人，UI 明確警告勿截圖分享，
  產生後不落盤、不進 log。匯入寫入既有 TokenStorage（Android Keystore / Desktop AES-GCM 檔案）。
- 顯示 QR：Android/Desktop 用 zxing core 產生；iOS 先不顯示。匯入目前貼上字串；
  相機掃描（ML Kit/CameraX）待做，避免先引入重依賴。
- nonce 目前只記錄、未做防重放驗證（原型限制）。

## tinyasr-kmp（:common 即將來獨立 repo，2027-01-02 定案）

- **`:common` 就是 tinyasr-kmp 單位**：邏輯層＋TinyASR ASR（Android/Desktop/iOS）整包，
  將來搬進新 repo `tinyasr-kmp` 以 JitPack 發佈，座標 `com.github.cybernhl:tinyasr-kmp:<tag>`
  （不用 tinyasr-jni 名，因為 iOS 不是 JNI）。`:shared` 是 UI library，共用 :common，
  之後也可抽成 library 分享；業務邏輯不塞回 UI。
- TinyASR 上游以 **git submodule** 掛在 `libs/tinyasr-kmp/tinyasr`，釘 commit
  `82df8aaa266baacd80f54f80459028dd24e55b31`（官方 code repo dkaraush/tinyasr；
  TelegramMessenger/TinyASR 是 Hugging Face 模型庫）。不複製 header，CMake/CI/ps1
  直接指 submodule 的 include/ 與 Cargo.toml。
- submodule 更新：`git submodule update --remote libs/tinyasr-kmp/tinyasr` 後檢查 diff、CI 綠才 commit
  新釘版；平常 clone 用 `git clone --recurse-submodules` 或 `git submodule update --init`。
- maven-publish 已在 :common 設定；`common/jitpack.yml`＋`common/README.md` 就緒
  （JitPack Linux 環境建 Android AAR 需 SDK/NDK＋Rust staticlib，限制已註明；
  新 repo 內同樣以 submodule 掛 TinyASR，jitpack 建置先 init submodule）。
- iOS：ASR stub＋compile CI 綠；真接需 Rust aarch64-apple-ios staticlib＋cinterop＋
  AVAudioEngine，尚未做，不宣稱可用。
- 已搬遷（2027-01-02）：`cybernhl/tinyasr-kmp` repo 已建、:common 整包搬入並打 tag 0.1.0；
  Voice2Issue 移除 :common，:shared 依賴座標 `com.github.cybernhl:tinyasr-kmp:0.1.0`，
  JitPack 首次建置前以 `libs/tinyasr-kmp` submodule + composite build 過渡（座標不變，
  JitPack 可取後移除 submodule/includeBuild）。JitPack 首次建置可能需在 jitpack.io 觸發/授權。

## 2027-01-03：JitPack 切換、單層打包、Rust Desktop

- tinyasr-kmp JitPack 0.1.0 的 AAR 是 stub（jitpack.yml 未建 Rust staticlib）；
  已修正 jitpack.yml（submodule init、Rust+NDK 建 staticlib、非 stub 斷言；
  注意 set -u 會漏進 JitPack buildit.sh 造成 AFTER_INSTALL_CMD unbound，勿用）。
  0.1.1 tag 已打（使用者批准），但 JitPack 把該 tag 建置快取為 Error；
  修正後以 commit `0.0.a` 建置驗證成功
  （AAR 內 libtinyasr_jni.so 2,167,936 bytes、無 stub 字串）。
  之後依使用者指示改測試版本 scheme（0.0.a / 0.0.b / … / 0.a.a …），
  刪除 0.1.0/0.1.1 tag，tinyasr-kmp 打 0.0.a，JitPack 建置 ok、
  AAR .so 2,167,936 bytes 非 stub；Voice2Issue 依賴 0.0.a
  （KMP root artifact group 為 com.github.cybernhl.tinyasr-kmp）。Desktop native CI 改 checkout
  tinyasr-kmp 釘版 commit 到 libs/tinyasr-kmp（僅供 native 建置，非 submodule）。
- Desktop artifact 單層打包：upload-artifact 直接上傳 dist/**，
  解開即 Voice2Issue/{exe,app,runtime,native}（macOS 為 Voice2Issue.app），
  不再 zip 包 zip / tar.gz。
- **Rust Desktop（純 Rust UI）**：根目錄 Cargo workspace（members: app, shared），
  與 Gradle 雙建置並存於同 app/、shared/ 目錄（參考 OmniRustAdbCommander 結構）。
  app/src/main.rs 為 eframe 入口，shared crate 為 egui UI＋邏輯：
  TinyASR 直接依賴上游 crate 釘 commit 82df8aaa、cpal 麥克風 16kHz、
  模型下載進度、詞彙偏置、校正、reqwest 送 GitHub issue、
  ~/.voice2issue/ token（AES-GCM，同 Kotlin Desktop 格式）與離線佇列、
  QR 貼上匯入。CI rust-desktop job 三平台 cargo build。
  驗證等級以 CI compile 為準；runtime（真麥克風聽寫）待實機驗證。
