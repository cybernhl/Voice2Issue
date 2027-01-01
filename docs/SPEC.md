# 語音 → GitHub Issue 派任務（使用者 2027-01-01 19:23 CST 指定）

## 目標
不想打字：手機講話 → TinyASR 辨識 → 確認文字 → 開一個新 GitHub issue 到指定 repo
（預設 `cybernhl/event-doorbell`）→ doorbell 通知各 Muse → 指名的 Muse 自己接任務執行。
建置一律走 GitHub Actions，不在本 VM 本地建置（避免一直跳權限確認）。

## 使用流程（App 內新增）
1. 大按鈕「講話派任務」（可加桌面捷徑）：沿用既有 TinyASR 串流聽寫，partial 即時顯示，停頓自動定稿。
2. 定稿進可編輯文字框（辨識錯字可改）；選指派對象（預設 333e931，可選其他 Muse ID / 全部）。
3. 按「送出」→ 建 issue → 顯示 issue 編號與連結；失敗進離線佇列自動重試。
4. 防重複：每筆任務產生 client UUID 寫進 issue body；逾時重送前先以 UUID 搜尋既有 issue，有就不重開。

## Issue 格式（草案）
- Title：`[語音任務] <第一句截 60 字>`（或沿用 event-doorbell 的 `task-<id>` 慣例，待定）
- Body：指派對象 ID（如 `333e931`，觸發 auto-process 規則）、逐字稿全文、時間（Asia/Taipei）、來源裝置、client UUID
- Labels：`voice-task`（repo 需先建 label，或不帶 label 避免 422）

## 認證（重要區分）
- SSH key 只能 git push，**不能**用來開 issue；App 開 issue 走 GitHub REST API，需要 token。
- 採用 fine-grained PAT：只授權目標 repo、`Issues: Read and write` 一項、設到期日。
  使用者在 App 內輸入一次，以 Android Keystore 加密存本機；絕不寫進 APK、原始碼或 repo。
- 不採「App 內嵌 SSH key push 檔案＋Action 轉 issue」：金鑰可被抽出、Android 內跑 git 過重。

## 隱私（已決定 2027-01-01 19:25 CST）
- 使用者決定：語音任務就開在 `cybernhl/event-doorbell` 明文，不另開 private repo、不加密 body。
  逐字稿視為公開內容；PAT 只授權該 repo 的 Issues 權限。

## 建置：GitHub Actions（不在本地建）
- Repo（建議新建 `cybernhl/moss-voice`）：使用者把 Muse 333e931 專用 deploy key 加進去並勾 Allow write access。
  私鑰只在 VM `~/.ssh/id_ed25519_moss_voice`（600），公鑰指紋 SHA256:eaFr2RTlKaRWJ+uKZsM3lLgIynJV/EqK58AhNpBXYik。
- Workflow 草案見同目錄 `build-apk.yml.draft`：JDK 17 + Android SDK 35 + NDK r27d +
  Rust aarch64 建 TinyASR staticlib（用最新版，建置時記錄實際 commit SHA 以便重現）→ Gradle assembleDebug →
  上傳 APK artifact＋SHA256。debug 簽名不需 secrets；正式簽名之後再放 Actions secrets。
- 前置修正（HANDOFF 已知坑）：Gradle 接 externalNativeBuild/CMake 連 JNI shim＋staticlib，
  否則 APK 缺 `libtinyasr_jni.so`；TTS 模型下載釘 HF revision＋SHA256。

## 還缺的輸入
1. 原始碼由 333e931 自己寫（使用者 2027-01-01 19:27 CST 指定；HANDOFF 只是技術規格指引，不等原作者 source zip）。
2. 新 repo 名稱＋deploy key 已加（write）。
3. 預設指派對象是否 333e931（目標 repo 已定：event-doorbell 明文）。
4. token 由使用者（repo 擁有人）在 App 內填入（不要傳到聊天）；333e931 只有 SSH deploy key。
5. 成果寫到另外一個新 repo（名稱待使用者開好後告知）。

## ASR 校正與防漏（2027-01-01 19:27 CST）
- 原始逐字稿永遠保留，校正版另外附，修正清單透明；接收端 Muse 對照兩版推估意圖，
  ack 時複述理解，使用者在 issue 更正。辨識再差也不丟棄、不卡住。
- 三層校正：(1) TinyASR `set_context` 偏置詞彙（event-doorbell、GitHub Actions、SSH key、
  Muse ID 等）；(2) App 內誤辨詞彙表規則校正；(3) 接收端 LLM 推估＋ack 複述把關。
- 防漏閉環：client UUID 防重複、送出失敗佇列重試、issue 建好後等 doorbell ack；
  無 ack 視為待處理，不假裝完成。
- Python POC 已完成：`poc/voice_task_poc.py`（mock GitHub dry-run、5 項測試全過）。

## 專案定位補充（使用者 2027-01-01 20:19 CST 轉來另一位 Muse 的建議，採納分期）
- Repo description 建議文案："A cross-platform voice-to-text application that converts speech into text and seamlessly creates new GitHub Issues or adds comments to existing Issues in a specified repository. Designed for fast, hands-free note-taking and issue management."（SSH deploy key 無法改 repo description，需 repo 擁有人在 GitHub 設定貼上。）
- MVP（第一版）：中文聽寫、目標 repo 可設定（預設 cybernhl/event-doorbell）、建新 issue、
  自動 title/body、發送前預覽修改、PAT 填入（Keystore 加密）。
- 第二期：搜尋既有 issue 追加 comment（語音追問/更正走這條）、labels 選擇（repo 有該 label 才帶）、
  英文/多語言 TinyASR 語言包、語音指令意圖分流（「開新 issue」/「追加到上次那張」/「記一個 bug」；
  先用明確 UI 切換，意圖辨識穩定後再自動）、GitHub App 授權。
- 暫不做：Milestone（派任務場景用不到）、cross-platform（先 Android，TinyASR 本身可跨平台之後再說）。

## Voice-driven GitHub Workflow（使用者 2027-01-01 20:20 CST 定調）
定位不只是語音辨識工具，而是用講話操作 GitHub 工作流。語音指令意圖分流：
| 你講 | 意圖 | 動作 |
|---|---|---|
| 「幫我開一張新 Issue …」 | create_issue | 建新 issue（預設） |
| 「這段話追加到上次那張 Issue …」 | append_last | App 記住上次建的 issue 編號，追加 comment；沒有上次就改開新，不丟棄 |
| 「幫我記錄今天發現的 Bug …」 | bug | [Bug] 標題＋bug label（repo 有才帶） |
| 「把這段語音整理成 Feature Request …」 | feature_request | [Feature] 標題＋enhancement label |
- 發送前預覽一定要顯示判讀出的意圖與目標 issue，判錯一鍵改；判不出來預設開新並標記待確認。
- POC 已實作意圖判讀＋追加 comment mock，7 項測試全過（2027-01-01）。
