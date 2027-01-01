# Voice2Issue 里程碑（跨平台 / 模組化）

模組切分原則：UI 歸 UI、Logic 歸 Logic、平台實作歸平台。

| 模組 | 內容 | 平台 |
|---|---|---|
| `:common` | 邏輯：任務解析/誤辨校正、意圖、GitHub API、離線佇列、token 儲存介面、ASR 引擎介面與狀態（含下載進度）、AppViewModel。**無 Compose** | KMP：Android / JVM / iOS |
| `:shared` | UI：Compose 畫面（一個螢幕、dialog 選意圖/指派/設定），只依賴 `:common` | Compose Multiplatform |
| `:androidApp` | Android 入口 + 平台實作：TinyASR JNI 引擎、AudioRecord、Keystore token、持久佇列、CMake native build | Android |
| `:desktopApp` | Desktop 入口（目前模擬 ASR） | JVM |

## 里程碑

- [x] **M0 骨架與 POC**：Python POC、意圖路由、Actions 建置 APK。
- [x] **M1 Android 端到端**：TinyASR JNI 聽寫、模型下載、Keystore token、離線佇列、名冊 ID。
- [x] **M2 UI 一個螢幕**：下載進度在上方、逐字稿中間、大按鈕在下方拇指區
      （下載 → 講話 → 停止 → 繼續講/送出），意圖/指派/設定用 dialog。
- [x] **M3 Logic 抽出 `:common`**：邏輯與 ASR 介面離開 UI 模組，測試跟著邏輯走（`:common:jvmTest`）。
- [ ] **M4 ASR 平台實作歸位**：TinyASR 引擎移到 `:common` 的 androidMain（expect/actual 工廠），
      native CMake/JNI 隨模組走，androidApp 只剩入口與權限；desktop 接 JVM 版 TinyASR（JNI .dll/.so）或先接系統辨識。
- [ ] **M5 Desktop 可用**：desktopApp 真聽寫 + 真送出，與 Android 共用同一套 UI/Logic。
- [ ] **M6 iOS**：iOS 入口 + ASR actual（TinyASR iOS staticlib 或 Speech framework），驗證共用 UI。
- [ ] **M7 發佈**：簽名、版本、模型下載校驗（SHA256）、錯誤回報。

## 決策紀錄

- ASR 介面（`AsrEngine`/`AsrState`，含下載進度）放 `:common` commonMain；
  各平台引擎是 actual 實作，UI 只看狀態流，不碰平台 API。
- ViewModel 放 `:common`（lifecycle-viewmodel 是 multiplatform），UI 只 collect state。
- token/佇列以介面放 `:common`，加密與持久化是平台實作（Android Keystore 先行）。
