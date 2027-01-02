//! 語音任務解析：校正、意圖、標題/內文（對齊 tinyasr-kmp VoiceTask.kt）。
use serde::{Deserialize, Serialize};

pub const DEFAULT_ASSIGNEE: &str = "333e931";
pub const DEFAULT_REPO: &str = "cybernhl/event-doorbell";
pub const CONTEXT_VOCAB: &[&str] = &[
    "event-doorbell", "GitHub Actions", "SSH key", "TinyASR", "MOSS", "HANDOFF",
    "repo", "issue", "Muse", "333e931", "954d02e", "23b536b", "24e1240",
    "770463f", "token", "deploy key",
];

#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
#[serde(rename_all = "SCREAMING_SNAKE_CASE")]
pub enum Intent { CreateIssue, AppendLast, Bug, FeatureRequest }

impl Intent {
    pub fn labels(&self) -> Vec<String> {
        match self {
            Intent::Bug => vec!["bug".into()],
            Intent::FeatureRequest => vec!["enhancement".into()],
            _ => vec![],
        }
    }
    pub fn name(&self) -> &'static str {
        match self {
            Intent::CreateIssue => "create_issue",
            Intent::AppendLast => "append_last",
            Intent::Bug => "bug",
            Intent::FeatureRequest => "feature_request",
        }
    }
    pub fn label_zh(&self) -> &'static str {
        match self {
            Intent::CreateIssue => "開新 Issue",
            Intent::AppendLast => "追加到上次",
            Intent::Bug => "記錄 Bug",
            Intent::FeatureRequest => "Feature Request",
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VoiceTask {
    pub raw_transcript: String,
    pub corrected_transcript: String,
    pub corrections: Vec<String>,
    pub intent: Intent,
    pub assignees: Vec<String>,
    pub client_uuid: String,
    pub created_at: String,
    pub needs_review: bool,
    pub labels: Vec<String>,
}

pub fn generate_uuid() -> String {
    use rand::Rng;
    let mut rng = rand::thread_rng();
    let hex = |n: usize, rng: &mut rand::rngs::ThreadRng| -> String {
        (0..n).map(|_| format!("{:x}", rng.gen_range(0..16))).collect()
    };
    format!("{}-{}-4{}-a{}-{}", hex(8, &mut rng), hex(4, &mut rng), hex(3, &mut rng), hex(3, &mut rng), hex(12, &mut rng))
}

/// Asia/Taipei (UTC+8) ISO 時間，不引 chrono。
pub fn now_taipei_iso() -> String {
    let secs = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0) + 8 * 3600;
    let (days, rem) = (secs.div_euclid(86400), secs.rem_euclid(86400));
    let (h, m, s) = (rem / 3600, (rem % 3600) / 60, rem % 60);
    // civil-from-days (Howard Hinnant)
    let z = days + 719468;
    let era = z.div_euclid(146097);
    let doe = z.rem_euclid(146097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let mo = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if mo <= 2 { y + 1 } else { y };
    format!("{y:04}-{mo:02}-{d:02}T{h:02}:{m:02}:{s:02}+08:00")
}

fn corrections_table() -> Vec<(regex::Regex, &'static str)> {
    let ci = |p: &str| regex::RegexBuilder::new(p).case_insensitive(true).build().unwrap();
    vec![
        (ci(r"Evento|Event\s*到|event\s*到"), "event-doorbell"),
        (ci(r"Get\s*Action|Git\s*Action(?!s)"), "GitHub Actions"),
        (ci(r"SS\s*key|SH\s*key"), "SSH key"),
        (ci(r"Report\s*擁有人"), "repo 擁有人"),
        (ci(r"(新的|另外一個|另外的)\s*report"), "$1repo"),
        (ci(r"hand\s*off"), "HANDOFF"),
        (ci(r"tiny\s*ASR|T那個"), "TinyASR"),
        (ci(r"監制|建制"), "建置"),
        (ci(r"鬼鬼頭|鬼頭"), "（權限確認）"),
    ]
}

pub fn correct_transcript(raw: &str) -> (String, Vec<String>) {
    let mut text = raw.to_string();
    let mut applied = Vec::new();
    for (re, rep) in corrections_table() {
        let next = re.replace_all(&text, rep).into_owned();
        if next != text {
            applied.push(format!("{} -> {}", re.as_str(), rep));
            text = next;
        }
    }
    (text, applied)
}

pub fn detect_intent(corrected: &str) -> Intent {
    let ci = |p: &str| regex::RegexBuilder::new(p).case_insensitive(true).build().unwrap();
    if ci(r"追加到(上次|上一張|剛才那張|前一張)|補充到(上次|上一張)").is_match(corrected) {
        Intent::AppendLast
    } else if ci(r"(記錄|記下|記一個|發現).{0,6}(bug|錯誤)|這是.{0,4}bug").is_match(corrected) {
        Intent::Bug
    } else if ci(r"feature\s*request|功能需求|整理成.{0,6}(需求|feature)").is_match(corrected) {
        Intent::FeatureRequest
    } else {
        Intent::CreateIssue
    }
}

pub fn parse_task(raw: &str, default_assignee: &str, override_intent: Option<Intent>) -> VoiceTask {
    let raw = raw.trim();
    let (corrected, applied) = correct_transcript(raw);
    let id_re = regex::Regex::new(r"\b[0-9a-f]{7}\b").unwrap();
    let mut assignees: Vec<String> = id_re.find_iter(&corrected).map(|m| m.as_str().to_string()).collect();
    assignees.sort();
    assignees.dedup();
    if assignees.is_empty() { assignees.push(default_assignee.to_string()); }
    let intent = override_intent.unwrap_or_else(|| detect_intent(&corrected));
    VoiceTask {
        needs_review: corrected.chars().count() < 8 || applied.len() >= 5,
        labels: intent.labels(),
        raw_transcript: raw.to_string(),
        corrected_transcript: corrected,
        corrections: applied,
        intent,
        assignees,
        client_uuid: generate_uuid(),
        created_at: now_taipei_iso(),
    }
}

pub fn issue_title(task: &VoiceTask) -> String {
    let prefix = match task.intent {
        Intent::Bug => "[Bug]",
        Intent::FeatureRequest => "[Feature]",
        Intent::AppendLast => "[追加]",
        Intent::CreateIssue => "[語音任務]",
    };
    let first = task.corrected_transcript
        .split(|c| "。！？\n".contains(c)).next().unwrap_or("").trim();
    if first.is_empty() {
        format!("{prefix}（逐字稿待確認）")
    } else {
        format!("{prefix} {}", first.chars().take(60).collect::<String>())
    }
}

pub fn issue_body(task: &VoiceTask) -> String {
    let mut lines = vec![
        format!("指派：{}", task.assignees.join("、")),
        format!("意圖：{}", task.intent.name()),
        format!("時間：{}（Asia/Taipei）", task.created_at),
        format!("client-uuid: {}", task.client_uuid),
        String::new(),
        "## 任務內容（校正版）".into(),
        if task.corrected_transcript.is_empty() { "（空）".into() } else { task.corrected_transcript.clone() },
        String::new(),
        "## 原始逐字稿（未校正，推估意圖時對照）".into(),
        if task.raw_transcript.is_empty() { "（空）".into() } else { task.raw_transcript.clone() },
        String::new(),
        "## 自動校正清單".into(),
    ];
    if task.corrections.is_empty() {
        lines.push("- （無）".into());
    } else {
        lines.extend(task.corrections.iter().map(|c| format!("- {c}")));
    }
    lines.push(String::new());
    lines.push("接收端請在 ack 複述你理解的任務；理解有誤使用者會在此 issue 更正。".into());
    if task.needs_review { lines.push("本筆校正較多，請特別確認。".into()); }
    lines.join("\n")
}

pub fn comment_body(task: &VoiceTask) -> String {
    [
        "## 語音追加（校正版）".to_string(),
        if task.corrected_transcript.is_empty() { "（空）".into() } else { task.corrected_transcript.clone() },
        String::new(),
        "## 原始逐字稿".into(),
        if task.raw_transcript.is_empty() { "（空）".into() } else { task.raw_transcript.clone() },
        String::new(),
        format!("時間：{}（Asia/Taipei）", task.created_at),
        format!("client-uuid: {}", task.client_uuid),
    ].join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn correction_and_intent() {
        let t = parse_task("幫我記錄今天發現的 Bug，Get Action 又紅了", DEFAULT_ASSIGNEE, None);
        assert_eq!(t.intent, Intent::Bug);
        assert!(t.corrected_transcript.contains("GitHub Actions"));
        assert_eq!(t.assignees, vec![DEFAULT_ASSIGNEE]);
    }
    #[test]
    fn append_intent() {
        assert_eq!(detect_intent("這段話追加到上次那張"), Intent::AppendLast);
    }
}
