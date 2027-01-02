//! ~/.voice2issue/ 檔案儲存，與 Kotlin Desktop 版同格式：
//! settings.properties（token AES-GCM，key 檔 32 bytes）、offline-queue.json。
//! 取捨同 Kotlin 版：不是 OS keychain，只防明文外流。
use crate::task::VoiceTask;
use aes_gcm::{aead::{Aead, KeyInit}, Aes256Gcm, Nonce};
use base64::{engine::general_purpose::STANDARD, Engine};
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::PathBuf;

pub fn data_dir() -> PathBuf {
    let home = std::env::var("HOME")
        .or_else(|_| std::env::var("USERPROFILE"))
        .unwrap_or_else(|_| ".".into());
    PathBuf::from(home).join(".voice2issue")
}

#[derive(Default)]
pub struct Settings {
    pub props: HashMap<String, String>,
}

impl Settings {
    pub fn load() -> Self {
        let mut props = HashMap::new();
        if let Ok(text) = std::fs::read_to_string(data_dir().join("settings.properties")) {
            for line in text.lines() {
                let line = line.trim();
                if line.is_empty() || line.starts_with('#') || line.starts_with('!') { continue; }
                if let Some((k, v)) = line.split_once('=') {
                    props.insert(k.trim().to_string(), unescape_prop(v.trim()));
                }
            }
        }
        Self { props }
    }
    pub fn save(&self) {
        let dir = data_dir();
        let _ = std::fs::create_dir_all(&dir);
        let mut out = String::from("#Voice2Issue\n");
        for (k, v) in &self.props {
            out.push_str(&format!("{}={}\n", k, escape_prop(v)));
        }
        let tmp = dir.join("settings.properties.tmp");
        if std::fs::write(&tmp, out).is_ok() {
            let _ = std::fs::rename(&tmp, dir.join("settings.properties"));
        }
    }
    pub fn get(&self, k: &str) -> Option<&str> { self.props.get(k).map(|s| s.as_str()) }
    pub fn set(&mut self, k: &str, v: &str) {
        if v.is_empty() { self.props.remove(k); } else { self.props.insert(k.into(), v.into()); }
        self.save();
    }
    fn key(&self) -> [u8; 32] {
        let dir = data_dir();
        let _ = std::fs::create_dir_all(&dir);
        let key_file = dir.join("key");
        if let Ok(bytes) = std::fs::read(&key_file) {
            if bytes.len() == 32 {
                let mut k = [0u8; 32];
                k.copy_from_slice(&bytes);
                return k;
            }
        }
        use rand::RngCore;
        let mut k = [0u8; 32];
        rand::thread_rng().fill_bytes(&mut k);
        let _ = std::fs::write(&key_file, k);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = std::fs::set_permissions(&key_file, std::fs::Permissions::from_mode(0o600));
        }
        k
    }
    pub fn token(&self) -> String {
        let Some(encoded) = self.get("token") else { return String::new() };
        let Ok(raw) = STANDARD.decode(encoded) else { return String::new() };
        if raw.len() < 13 { return String::new() }
        let cipher = Aes256Gcm::new(&self.key().into());
        match cipher.decrypt(Nonce::from_slice(&raw[..12]), &raw[12..]) {
            Ok(bytes) => String::from_utf8(bytes).unwrap_or_default(),
            Err(_) => String::new(),
        }
    }
    pub fn save_token(&mut self, token: &str) {
        let token = token.trim();
        if token.is_empty() {
            self.set("token", "");
            return;
        }
        use rand::RngCore;
        let mut iv = [0u8; 12];
        rand::thread_rng().fill_bytes(&mut iv);
        let cipher = Aes256Gcm::new(&self.key().into());
        if let Ok(ct) = cipher.encrypt(Nonce::from_slice(&iv), token.as_bytes()) {
            let mut raw = iv.to_vec();
            raw.extend(ct);
            self.set("token", &STANDARD.encode(raw));
        }
    }
}

fn escape_prop(v: &str) -> String {
    v.replace('\\', "\\\\").replace('\n', "\\n").replace('=', "\\=").replace(':', "\\:")
}
fn unescape_prop(v: &str) -> String {
    let mut out = String::new();
    let mut chars = v.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            match chars.next() {
                Some('n') => out.push('\n'),
                Some(other) => out.push(other),
                None => {}
            }
        } else {
            out.push(c);
        }
    }
    out
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QueuedTask {
    pub task: VoiceTask,
    pub repo: String,
    #[serde(default)] pub target_issue_number: Option<i64>,
    #[serde(default)] pub retry_count: i64,
    #[serde(default)] pub last_error: Option<String>,
}

pub fn load_queue() -> Vec<QueuedTask> {
    std::fs::read_to_string(data_dir().join("offline-queue.json"))
        .ok()
        .and_then(|t| serde_json::from_str(&t).ok())
        .unwrap_or_default()
}

pub fn save_queue(queue: &[QueuedTask]) {
    let dir = data_dir();
    let _ = std::fs::create_dir_all(&dir);
    if let Ok(text) = serde_json::to_string(queue) {
        let tmp = dir.join("offline-queue.json.tmp");
        if std::fs::write(&tmp, text).is_ok() {
            let _ = std::fs::rename(&tmp, dir.join("offline-queue.json"));
        }
    }
}

/// QR profile v1 貼上匯入（對齊 ProfilePayload.kt）。
#[derive(Deserialize)]
pub struct ProfilePayload {
    pub v: i64,
    pub repo: String,
    #[serde(default)] pub assignee: Option<String>,
    #[serde(default)] pub token: Option<String>,
    pub exp: i64,
    #[allow(dead_code)]
    pub nonce: String,
}

pub fn decode_profile(text: &str) -> Result<ProfilePayload, String> {
    let trimmed = text.trim();
    let data = trimmed.strip_prefix("voice2issue://profile/v1?d=")
        .ok_or("不是 Voice2Issue profile QR（前綴不符）")?;
    use base64::engine::general_purpose::URL_SAFE_NO_PAD;
    let bytes = URL_SAFE_NO_PAD.decode(data.trim_end_matches('='))
        .map_err(|_| "profile 編碼損壞".to_string())?;
    let payload: ProfilePayload = serde_json::from_slice(&bytes)
        .map_err(|_| "profile 內容損壞".to_string())?;
    if payload.v != 1 { return Err(format!("profile 版本不支援：v{}", payload.v)); }
    if payload.repo.trim().is_empty() { return Err("profile 缺少 repo".into()); }
    let now = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0);
    if now > payload.exp + 300 { return Err("profile QR 已過期，請在原裝置重新產生".into()); }
    if payload.exp > now + 600 + 300 { return Err("profile QR 有效期異常（exp 太遠），拒絕匯入".into()); }
    Ok(payload)
}
