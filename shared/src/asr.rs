//! TinyASR 直接依賴上游 crate：模型下載（models.json 版本規則 + SHA256 TOFU）、
//! cpal 麥克風擷取 16kHz mono、session 詞彙偏置、partial/commit 事件。
use crate::store::data_dir;
use crate::task::CONTEXT_VOCAB;
use sha2::{Digest, Sha256};
use std::io::Read;
use std::path::PathBuf;
use std::sync::mpsc::{Receiver, Sender};
use std::sync::Arc;

pub enum AsrEvent {
    Progress(String, f32),
    Ready,
    Partial(String),
    Final(String),
    Error(String),
}

pub enum AsrCmd {
    Start,
    Stop,
}

const MODELS_JSON_URL: &str = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models.json";
const LANG: &str = "zh-Hant";

fn resolve_model_url(models_json: &str, code: &str, lib_version: u32) -> Result<String, String> {
    let entries: Vec<serde_json::Value> = serde_json::from_str(models_json).map_err(|e| e.to_string())?;
    let mut best: Option<(u32, String)> = None;
    for e in &entries {
        let version = e["version"].as_u64().unwrap_or(u32::MAX as u64) as u32;
        if version > lib_version { continue; }
        let langs = e["languages"].as_array().cloned().unwrap_or_default();
        if !langs.iter().any(|l| l.as_str().map(|s| s.eq_ignore_ascii_case(code)).unwrap_or(false)) {
            continue;
        }
        if best.as_ref().map(|(v, _)| version > *v).unwrap_or(true) {
            if let Some(url) = e["model"].as_str() {
                best = Some((version, url.to_string()));
            }
        }
    }
    best.map(|(_, u)| u).ok_or_else(|| format!("models.json 找不到 {code}（lib v{lib_version}）"))
}

fn sha256_hex(bytes: &[u8]) -> String {
    format!("{:x}", Sha256::digest(bytes))
}

fn download_gzip(url: &str, target: &PathBuf, label: &str, tx: &Sender<AsrEvent>) -> Result<(), String> {
    // TOFU：已有檔案且 sidecar 相符就沿用；不符刪掉重下（models.json 無 hash）
    let sidecar = target.with_extension("sha256");
    if target.exists() {
        if let (Ok(bytes), Ok(expected)) = (std::fs::read(target), std::fs::read_to_string(&sidecar)) {
            if sha256_hex(&bytes) == expected.trim() {
                return Ok(());
            }
        }
        let _ = std::fs::remove_file(target);
    }
    let mut resp = reqwest::blocking::get(url).map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("{label} 下載失敗 HTTP {}", resp.status().as_u16()));
    }
    let total = resp.content_length().unwrap_or(0);
    let mut gz = Vec::new();
    let mut buf = [0u8; 65536];
    let mut done = 0u64;
    loop {
        let n = resp.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 { break; }
        gz.extend_from_slice(&buf[..n]);
        done += n as u64;
        if total > 0 {
            let _ = tx.send(AsrEvent::Progress(
                format!("{label}… {}%（{} / {} MB）", done * 100 / total, done / 1_000_000, total / 1_000_000),
                done as f32 / total as f32,
            ));
        }
    }
    let mut decoder = flate2::read::GzDecoder::new(&gz[..]);
    let mut raw = Vec::new();
    decoder.read_to_end(&mut raw).map_err(|e| format!("{label} 解壓失敗：{e}"))?;
    if let Some(parent) = target.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    std::fs::write(target, &raw).map_err(|e| e.to_string())?;
    let _ = std::fs::write(&sidecar, sha256_hex(&raw));
    Ok(())
}

fn ensure_models(tx: &Sender<AsrEvent>) -> Result<Arc<tinyasr::Models>, String> {
    let dir = data_dir().join("models");
    let asr_file = dir.join("zh-Hant.tzf");
    let vad_file = dir.join("silero-vad.onnx");
    let need = !asr_file.exists() || !vad_file.exists();
    if need {
        let _ = tx.send(AsrEvent::Progress("取得模型清單…".into(), 0.0));
        let models_json = reqwest::blocking::get(MODELS_JSON_URL)
            .map_err(|e| e.to_string())?
            .text().map_err(|e| e.to_string())?;
        let lib_version = tinyasr::version();
        download_gzip(&resolve_model_url(&models_json, LANG, lib_version)?, &asr_file, "下載 TinyASR 中文模型", tx)?;
        download_gzip(&resolve_model_url(&models_json, "silero-vad", lib_version)?, &vad_file, "下載語音活動偵測模型", tx)?;
    } else {
        // 已有檔案仍走 TOFU 檢查（sidecar 不符會重下，需要 models.json）
        let _ = tx.send(AsrEvent::Progress("檢查模型…".into(), 0.5));
        let models_json = reqwest::blocking::get(MODELS_JSON_URL)
            .map_err(|e| e.to_string())?
            .text().map_err(|e| e.to_string())?;
        let lib_version = tinyasr::version();
        download_gzip(&resolve_model_url(&models_json, LANG, lib_version)?, &asr_file, "下載 TinyASR 中文模型", tx)?;
        download_gzip(&resolve_model_url(&models_json, "silero-vad", lib_version)?, &vad_file, "下載語音活動偵測模型", tx)?;
    }
    let _ = tx.send(AsrEvent::Progress("載入模型…".into(), 0.95));
    let mut models = tinyasr::Models::load_file(&asr_file, &vad_file)
        .map_err(|e| format!("模型載入失敗：{e}"))?;
    let threads = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(4).min(8);
    models.set_threads(threads);
    Ok(Arc::new(models))
}

fn words_text(words: &[tinyasr::Word]) -> String {
    let mut out = String::new();
    for w in words {
        if !out.is_empty() && !w.join {
            out.push(' ');
        }
        out.push_str(&w.text);
    }
    out
}

/// ASR 工作執行緒：先下載/載入模型，之後 Start 開麥、Stop 定稿。
pub fn spawn_asr() -> (Sender<AsrCmd>, Receiver<AsrEvent>) {
    let (cmd_tx, cmd_rx) = std::sync::mpsc::channel::<AsrCmd>();
    let (ev_tx, ev_rx) = std::sync::mpsc::channel::<AsrEvent>();
    std::thread::spawn(move || {
        let models = match ensure_models(&ev_tx) {
            Ok(m) => m,
            Err(e) => {
                let _ = ev_tx.send(AsrEvent::Error(e));
                return;
            }
        };
        let _ = ev_tx.send(AsrEvent::Ready);
        while let Ok(cmd) = cmd_rx.recv() {
            if let AsrCmd::Start = cmd {
                match record_once(&models, &cmd_rx, &ev_tx) {
                    Ok(text) => { let _ = ev_tx.send(AsrEvent::Final(text)); }
                    Err(e) => { let _ = ev_tx.send(AsrEvent::Error(e)); }
                }
            }
        }
    });
    (cmd_tx, ev_rx)
}

fn record_once(models: &Arc<tinyasr::Models>, cmd_rx: &Receiver<AsrCmd>, ev_tx: &Sender<AsrEvent>) -> Result<String, String> {
    use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
    let host = cpal::default_host();
    let device = host.default_input_device().ok_or("找不到麥克風裝置")?;
    let config = device.default_input_config().map_err(|e| e.to_string())?;
    let sample_rate = config.sample_rate().0;
    let channels = config.channels() as usize;
    let (sample_tx, sample_rx) = std::sync::mpsc::channel::<Vec<f32>>();
    let err_fn = |e| eprintln!("cpal stream error: {e}");
    let stream = match config.sample_format() {
        cpal::SampleFormat::F32 => device.build_input_stream(
            &config.into(),
            move |data: &[f32], _| {
                let mono: Vec<f32> = data.chunks(channels).map(|c| c.iter().sum::<f32>() / channels as f32).collect();
                let _ = sample_tx.send(mono);
            },
            err_fn, None,
        ),
        cpal::SampleFormat::I16 => device.build_input_stream(
            &config.into(),
            move |data: &[i16], _| {
                let mono: Vec<f32> = data.chunks(channels)
                    .map(|c| c.iter().map(|s| *s as f32 / 32768.0).sum::<f32>() / channels as f32).collect();
                let _ = sample_tx.send(mono);
            },
            err_fn, None,
        ),
        other => return Err(format!("不支援的麥克風格式：{other:?}")),
    }.map_err(|e| e.to_string())?;
    stream.play().map_err(|e| e.to_string())?;

    let mut session = tinyasr::Session::new(models, LANG, Default::default())
        .map_err(|e| format!("session 建立失敗：{e}"))?;
    session.set_context_phrases(CONTEXT_VOCAB, tinyasr::DEFAULT_CONTEXT_SCORE);

    let mut committed = String::new();
    let mut resample_buf: Vec<f32> = Vec::new();
    let ratio = sample_rate as f64 / 16000.0;
    loop {
        // Stop 檢查（非阻塞）
        match cmd_rx.try_recv() {
            Ok(AsrCmd::Stop) => break,
            Ok(AsrCmd::Start) => {}
            Err(std::sync::mpsc::TryRecvError::Disconnected) => break,
            Err(std::sync::mpsc::TryRecvError::Empty) => {}
        }
        match sample_rx.recv_timeout(std::time::Duration::from_millis(100)) {
            Ok(chunk) => {
                // 線性重採樣到 16kHz
                resample_buf.extend(chunk);
                let out_len = (resample_buf.len() as f64 / ratio) as usize;
                if out_len == 0 { continue; }
                let mut out = Vec::with_capacity(out_len);
                for i in 0..out_len {
                    let pos = i as f64 * ratio;
                    let idx = pos as usize;
                    let frac = (pos - idx as f64) as f32;
                    let a = resample_buf[idx];
                    let b = resample_buf.get(idx + 1).copied().unwrap_or(a);
                    out.push(a + (b - a) * frac);
                }
                let consumed = (out_len as f64 * ratio) as usize;
                resample_buf.drain(..consumed.min(resample_buf.len()));
                for event in session.push(&out) {
                    match event {
                        tinyasr::Event::Commit(words) => {
                            let t = words_text(&words);
                            if !committed.is_empty() && !t.is_empty() { committed.push(' '); }
                            committed.push_str(&t);
                            let _ = ev_tx.send(AsrEvent::Partial(committed.clone()));
                        }
                        tinyasr::Event::Partial { open, tail } => {
                            let mut t = committed.clone();
                            let o = words_text(&open);
                            let tl = words_text(&tail);
                            if !o.is_empty() { if !t.is_empty() { t.push(' '); } t.push_str(&o); }
                            if !tl.is_empty() { if !t.is_empty() { t.push(' '); } t.push_str(&tl); }
                            let _ = ev_tx.send(AsrEvent::Partial(t));
                        }
                        tinyasr::Event::Replace(words) => {
                            committed = words_text(&words);
                            let _ = ev_tx.send(AsrEvent::Partial(committed.clone()));
                        }
                        tinyasr::Event::Eou { .. } => {}
                    }
                }
            }
            Err(std::sync::mpsc::RecvTimeoutError::Timeout) => continue,
            Err(_) => break,
        }
    }
    drop(stream);
    for event in session.finish() {
        if let tinyasr::Event::Commit(words) = event {
            let t = words_text(&words);
            if !committed.is_empty() && !t.is_empty() { committed.push(' '); }
            committed.push_str(&t);
        } else if let tinyasr::Event::Replace(words) = event {
            committed = words_text(&words);
        }
    }
    Ok(committed.trim().to_string())
}
