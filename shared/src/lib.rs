//! Voice2Issue Rust Desktop UI（egui/eframe）：單螢幕流程對齊 Compose 版——
//! 模型下載進度在上、逐字稿中、大按鈕下、意圖/指派/設定用 dialog 面板。
pub mod asr;
pub mod github;
pub mod store;
pub mod task;

use asr::{AsrCmd, AsrEvent};
use eframe::egui;
use std::sync::mpsc::{Receiver, Sender};
use store::{QueuedTask, Settings};
use task::{Intent, VoiceTask};

/// 載入系統 CJK 字型（egui 預設字型無中文）。找不到就維持預設（中文會變方塊）。
pub fn install_cjk_font(ctx: &egui::Context) {
    let candidates = [
        "C:\\Windows\\Fonts\\msjh.ttc",
        "C:\\Windows\\Fonts\\msyh.ttc",
        "/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc",
        "/usr/share/fonts/truetype/noto/NotoSansTC-Regular.otf",
        "/System/Library/Fonts/PingFang.ttc",
    ];
    for path in candidates {
        if let Ok(bytes) = std::fs::read(path) {
            let mut fonts = egui::FontDefinitions::default();
            fonts.font_data.insert("cjk".into(), egui::FontData::from_owned(bytes).into());
            fonts.families.entry(egui::FontFamily::Proportional).or_default().insert(0, "cjk".into());
            fonts.families.entry(egui::FontFamily::Monospace).or_default().insert(0, "cjk".into());
            ctx.set_fonts(fonts);
            return;
        }
    }
}

#[derive(PartialEq)]
enum Phase { Preparing, Ready, Listening, Done }

pub struct Voice2IssueApp {
    settings: Settings,
    repo: String,
    token_input: String,
    assignee: String,
    muse_ids: Vec<String>,
    intent_override: Option<Intent>,
    transcript: String,
    status: String,
    progress: Option<f32>,
    phase: Phase,
    show_settings: bool,
    show_intent: bool,
    show_assignee: bool,
    qr_paste: String,
    queue: Vec<QueuedTask>,
    asr_cmd: Sender<AsrCmd>,
    asr_ev: Receiver<AsrEvent>,
    send_rx: Option<Receiver<Result<String, String>>>,
}

impl Voice2IssueApp {
    pub fn new() -> Self {
        let settings = Settings::load();
        let repo = settings.get("repo").unwrap_or(task::DEFAULT_REPO).to_string();
        let assignee = settings.get("selectedAssignee").unwrap_or(task::DEFAULT_ASSIGNEE).to_string();
        let muse_ids = settings.get("cachedMuseIds")
            .map(|s| s.split(',').filter(|x| !x.is_empty()).map(|x| x.to_string()).collect())
            .unwrap_or_else(|| vec!["333e931".into(), "954d02e".into(), "23b536b".into(), "24e1240".into(), "770463f".into()]);
        let (asr_cmd, asr_ev) = asr::spawn_asr();
        Self {
            token_input: settings.token(),
            settings,
            repo,
            assignee,
            muse_ids,
            intent_override: None,
            transcript: String::new(),
            status: "準備模型…".into(),
            progress: Some(0.0),
            phase: Phase::Preparing,
            show_settings: false,
            show_intent: false,
            show_assignee: false,
            qr_paste: String::new(),
            queue: store::load_queue(),
            asr_cmd,
            asr_ev,
            send_rx: None,
        }
    }

    fn poll_events(&mut self, ctx: &egui::Context) {
        while let Ok(ev) = self.asr_ev.try_recv() {
            match ev {
                AsrEvent::Progress(msg, p) => { self.status = msg; self.progress = Some(p); }
                AsrEvent::Ready => {
                    self.phase = Phase::Ready;
                    self.progress = None;
                    self.status = "模型就緒，按大按鈕講話派任務".into();
                }
                AsrEvent::Partial(t) => { self.transcript = t; }
                AsrEvent::Final(t) => {
                    if !t.is_empty() { self.transcript = t; }
                    self.phase = Phase::Done;
                    self.status = "聽寫完成，確認後按「送出 GitHub」，或繼續講".into();
                }
                AsrEvent::Error(e) => {
                    self.status = format!("⚠️ {e}");
                    self.progress = None;
                    if self.phase == Phase::Preparing { self.phase = Phase::Ready; }
                    if self.phase == Phase::Listening { self.phase = Phase::Done; }
                }
            }
        }
        if let Some(rx) = &self.send_rx {
            if let Ok(result) = rx.try_recv() {
                self.send_rx = None;
                match result {
                    Ok(msg) => self.status = msg,
                    Err(e) => self.status = format!("⚠️ {e}（已進離線佇列）"),
                }
            }
        }
        if self.phase == Phase::Preparing || self.phase == Phase::Listening || self.send_rx.is_some() {
            ctx.request_repaint_after(std::time::Duration::from_millis(120));
        }
    }

    fn current_task(&self) -> VoiceTask {
        task::parse_task(&self.transcript, &self.assignee, self.intent_override)
    }

    fn send(&mut self) {
        let task = self.current_task();
        let repo = self.repo.clone();
        let token = self.settings.token();
        if token.is_empty() {
            self.status = "⚠️ 尚未設定 GitHub token（設定裡填）".into();
            self.show_settings = true;
            return;
        }
        let last_issue = self.settings.get("lastIssueNumber").and_then(|s| s.parse::<i64>().ok());
        let (tx, rx) = std::sync::mpsc::channel();
        self.send_rx = Some(rx);
        self.status = "送出中…".into();
        std::thread::spawn(move || {
            let result = send_task(&repo, &token, &task, last_issue);
            let _ = tx.send(result);
        });
    }

    fn retry_queue(&mut self) {
        let token = self.settings.token();
        if token.is_empty() || self.queue.is_empty() { return; }
        let queue = std::mem::take(&mut self.queue);
        let (tx, rx) = std::sync::mpsc::channel();
        self.send_rx = Some(rx);
        self.status = format!("重送佇列 {} 筆…", queue.len());
        std::thread::spawn(move || {
            let mut remaining = Vec::new();
            let mut sent = 0;
            for mut q in queue {
                match send_task(&q.repo, &token, &q.task, q.target_issue_number) {
                    Ok(_) => sent += 1,
                    Err(e) => { q.retry_count += 1; q.last_error = Some(e); remaining.push(q); }
                }
            }
            store::save_queue(&remaining);
            let _ = tx.send(Ok(format!("佇列重送：成功 {sent}，剩 {}（重開 App 後佇列顯示更新）", remaining.len())));
        });
    }
}

fn send_task(repo: &str, token: &str, task: &VoiceTask, last_issue: Option<i64>) -> Result<String, String> {
    // client-uuid 防重複：已存在就回報既有 issue，不重開
    if let Ok(Some(existing)) = github::search_existing(repo, token, &task.client_uuid) {
        return Ok(format!("已送過（防重複）：#{} {}", existing.number, existing.html_url));
    }
    let result = if task.intent == Intent::AppendLast {
        match last_issue {
            Some(n) => github::append_comment(repo, n, token, task),
            None => github::create_issue(repo, token, task),
        }
    } else {
        github::create_issue(repo, token, task)
    };
    match result {
        Ok(resp) => {
            let mut settings = Settings::load();
            settings.set("lastIssueNumber", &resp.number.to_string());
            settings.set("lastIssueUrl", &resp.html_url);
            Ok(format!("✅ 已送出 #{} {}", resp.number, resp.html_url))
        }
        Err(e) => {
            let mut queue = store::load_queue();
            if !queue.iter().any(|q| q.task.client_uuid == task.client_uuid) {
                queue.push(QueuedTask {
                    task: task.clone(),
                    repo: repo.to_string(),
                    target_issue_number: if task.intent == Intent::AppendLast { last_issue } else { None },
                    retry_count: 0,
                    last_error: Some(e.clone()),
                });
                store::save_queue(&queue);
            }
            Err(e)
        }
    }
}

impl eframe::App for Voice2IssueApp {
    fn update(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.poll_events(ctx);
        egui::TopBottomPanel::top("status").show(ctx, |ui| {
            ui.horizontal(|ui| {
                ui.heading("Voice2Issue");
                ui.label("(Rust)");
                ui.with_layout(egui::Layout::right_to_left(egui::Align::Center), |ui| {
                    if ui.button("⚙ 設定").clicked() { self.show_settings = true; }
                    if ui.button(format!("指派 {}", self.assignee)).clicked() { self.show_assignee = true; }
                    let intent_label = self.intent_override.map(|i| i.label_zh()).unwrap_or("意圖：自動");
                    if ui.button(intent_label).clicked() { self.show_intent = true; }
                });
            });
            ui.label(&self.status);
            if let Some(p) = self.progress {
                ui.add(egui::ProgressBar::new(p).show_percentage());
            }
            if !self.queue.is_empty() {
                ui.horizontal(|ui| {
                    ui.label(format!("離線佇列 {} 筆", self.queue.len()));
                    if ui.button("重送").clicked() { self.retry_queue(); }
                });
            }
        });

        egui::TopBottomPanel::bottom("actions").show(ctx, |ui| {
            ui.add_space(6.0);
            let big = |ui: &mut egui::Ui, text: &str| {
                ui.add_sized([ui.available_width(), 64.0], egui::Button::new(egui::RichText::new(text).size(22.0)))
            };
            match self.phase {
                Phase::Preparing => { ui.add_enabled(false, egui::Button::new("模型準備中…")); }
                Phase::Ready => {
                    if big(ui, "🎤 講話派任務").clicked() {
                        self.transcript.clear();
                        self.phase = Phase::Listening;
                        self.status = "聆聽中…".into();
                        let _ = self.asr_cmd.send(AsrCmd::Start);
                    }
                }
                Phase::Listening => {
                    if big(ui, "⏹ 講完了，停止").clicked() {
                        let _ = self.asr_cmd.send(AsrCmd::Stop);
                    }
                }
                Phase::Done => {
                    ui.horizontal(|ui| {
                        let w = (ui.available_width() - 8.0) / 2.0;
                        if ui.add_sized([w, 64.0], egui::Button::new(egui::RichText::new("🎤 繼續講").size(20.0))).clicked() {
                            self.phase = Phase::Listening;
                            self.status = "聆聽中…".into();
                            let _ = self.asr_cmd.send(AsrCmd::Start);
                        }
                        let can_send = self.send_rx.is_none() && !self.transcript.trim().is_empty();
                        if ui.add_enabled(can_send, egui::Button::new(egui::RichText::new("🚀 送出 GitHub").size(20.0))).clicked() {
                            self.send();
                        }
                    });
                    if ui.button("清除重講").clicked() {
                        self.transcript.clear();
                        self.phase = Phase::Ready;
                    }
                }
            }
            ui.add_space(6.0);
        });

        egui::CentralPanel::default().show(ctx, |ui| {
            let hint = if self.transcript.is_empty() { "逐字稿會顯示在這裡，也可以直接打字修改" } else { "" };
            egui::ScrollArea::vertical().show(ui, |ui| {
                ui.add_sized(
                    [ui.available_width(), ui.available_height() - 60.0],
                    egui::TextEdit::multiline(&mut self.transcript).hint_text(hint).font(egui::TextStyle::Heading),
                );
            });
            if !self.transcript.trim().is_empty() {
                let t = self.current_task();
                ui.separator();
                ui.label(format!("預覽標題：{}", task::issue_title(&t)));
                if !t.corrections.is_empty() {
                    ui.label(format!("校正：{}", t.corrections.join("；")));
                }
            }
        });

        if self.show_intent {
            egui::Window::new("意圖").collapsible(false).show(ctx, |ui| {
                if ui.radio(self.intent_override.is_none(), "自動偵測").clicked() { self.intent_override = None; }
                for intent in [Intent::CreateIssue, Intent::AppendLast, Intent::Bug, Intent::FeatureRequest] {
                    if ui.radio(self.intent_override == Some(intent), intent.label_zh()).clicked() {
                        self.intent_override = Some(intent);
                    }
                }
                if ui.button("關閉").clicked() { self.show_intent = false; }
            });
        }
        if self.show_assignee {
            egui::Window::new("指派 Muse ID").collapsible(false).show(ctx, |ui| {
                for id in self.muse_ids.clone() {
                    if ui.radio(self.assignee == id, &id).clicked() {
                        self.assignee = id.clone();
                        self.settings.set("selectedAssignee", &id);
                    }
                }
                if ui.button("從 muse-signin-book 更新名冊").clicked() {
                    let token = self.settings.token();
                    match github::fetch_muse_ids(&token) {
                        Ok(ids) if !ids.is_empty() => {
                            self.settings.set("cachedMuseIds", &ids.join(","));
                            self.muse_ids = ids;
                            self.status = "名冊已更新".into();
                        }
                        Ok(_) => self.status = "名冊是空的".into(),
                        Err(e) => self.status = format!("⚠️ 名冊更新失敗：{e}"),
                    }
                }
                if ui.button("關閉").clicked() { self.show_assignee = false; }
            });
        }
        if self.show_settings {
            egui::Window::new("設定").collapsible(false).show(ctx, |ui| {
                ui.label("目標 repo（owner/name）");
                ui.text_edit_singleline(&mut self.repo);
                ui.label("GitHub token（fine-grained PAT，Issues 權限）");
                ui.add(egui::TextEdit::singleline(&mut self.token_input).password(true));
                if ui.button("儲存").clicked() {
                    self.settings.set("repo", self.repo.trim());
                    self.settings.save_token(&self.token_input);
                    self.status = "設定已儲存".into();
                }
                ui.separator();
                ui.label("QR profile 貼上匯入（voice2issue://profile/v1?d=…）");
                ui.text_edit_singleline(&mut self.qr_paste);
                if ui.button("匯入").clicked() {
                    match store::decode_profile(&self.qr_paste) {
                        Ok(p) => {
                            self.repo = p.repo.clone();
                            self.settings.set("repo", &p.repo);
                            if let Some(a) = &p.assignee {
                                self.assignee = a.clone();
                                self.settings.set("selectedAssignee", a);
                            }
                            if let Some(t) = &p.token {
                                self.token_input = t.clone();
                                self.settings.save_token(t);
                            }
                            self.qr_paste.clear();
                            self.status = "✅ profile 已匯入".into();
                        }
                        Err(e) => self.status = format!("⚠️ {e}"),
                    }
                }
                ui.label("注意：QR 內容等同 token 本人，勿截圖分享。");
                if ui.button("關閉").clicked() { self.show_settings = false; }
            });
        }
    }
}
