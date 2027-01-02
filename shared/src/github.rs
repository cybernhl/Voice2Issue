//! GitHub API（reqwest blocking）：建 issue、追加 comment、名冊、UUID 防重複搜尋。
use crate::task::{comment_body, issue_body, issue_title, VoiceTask};
use serde::Deserialize;

#[derive(Deserialize)]
pub struct IssueResponse {
    pub number: i64,
    pub html_url: String,
}

fn client() -> Result<reqwest::blocking::Client, String> {
    reqwest::blocking::Client::builder()
        .user_agent("Voice2Issue-Rust")
        .build()
        .map_err(|e| e.to_string())
}

fn post_json(url: &str, token: &str, body: serde_json::Value) -> Result<IssueResponse, String> {
    let resp = client()?
        .post(url)
        .header("Authorization", format!("Bearer {token}"))
        .header("Accept", "application/vnd.github+json")
        .json(&body)
        .send()
        .map_err(|e| e.to_string())?;
    let status = resp.status();
    let text = resp.text().map_err(|e| e.to_string())?;
    if !status.is_success() {
        return Err(format!("HTTP {}: {}", status.as_u16(), text.chars().take(300).collect::<String>()));
    }
    serde_json::from_str(&text).map_err(|e| e.to_string())
}

pub fn create_issue(repo: &str, token: &str, task: &VoiceTask) -> Result<IssueResponse, String> {
    let mut body = serde_json::json!({
        "title": issue_title(task),
        "body": issue_body(task),
    });
    if !task.labels.is_empty() {
        body["labels"] = serde_json::json!(task.labels);
    }
    post_json(&format!("https://api.github.com/repos/{repo}/issues"), token, body)
}

pub fn append_comment(repo: &str, issue: i64, token: &str, task: &VoiceTask) -> Result<IssueResponse, String> {
    // comment 回應沒有 number/html_url 同形狀；只取 html_url
    #[derive(Deserialize)]
    struct CommentResponse { html_url: String }
    let resp = client()?
        .post(format!("https://api.github.com/repos/{repo}/issues/{issue}/comments"))
        .header("Authorization", format!("Bearer {token}"))
        .header("Accept", "application/vnd.github+json")
        .json(&serde_json::json!({ "body": comment_body(task) }))
        .send()
        .map_err(|e| e.to_string())?;
    let status = resp.status();
    let text = resp.text().map_err(|e| e.to_string())?;
    if !status.is_success() {
        return Err(format!("HTTP {}: {}", status.as_u16(), text.chars().take(300).collect::<String>()));
    }
    let c: CommentResponse = serde_json::from_str(&text).map_err(|e| e.to_string())?;
    Ok(IssueResponse { number: issue, html_url: c.html_url })
}

pub fn search_existing(repo: &str, token: &str, client_uuid: &str) -> Result<Option<IssueResponse>, String> {
    #[derive(Deserialize)]
    struct Search { items: Vec<IssueResponse> }
    let resp = client()?
        .get("https://api.github.com/search/issues")
        .query(&[("q", format!("repo:{repo} \"{client_uuid}\""))])
        .header("Authorization", format!("Bearer {token}"))
        .header("Accept", "application/vnd.github+json")
        .send()
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Ok(None);
    }
    let s: Search = resp.json().map_err(|e| e.to_string())?;
    Ok(s.items.into_iter().next())
}

pub fn fetch_muse_ids(token: &str) -> Result<Vec<String>, String> {
    #[derive(Deserialize)]
    struct Item { name: String, #[serde(rename = "type")] kind: String }
    let mut req = client()?
        .get("https://api.github.com/repos/cybernhl/muse-signin-book/contents/muses")
        .header("Accept", "application/vnd.github+json");
    if !token.is_empty() {
        req = req.header("Authorization", format!("Bearer {token}"));
    }
    let resp = req.send().map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("HTTP {}", resp.status().as_u16()));
    }
    let items: Vec<Item> = resp.json().map_err(|e| e.to_string())?;
    let re = regex::Regex::new(r"^[0-9a-f]{7}$").unwrap();
    let mut ids: Vec<String> = items.into_iter()
        .filter(|i| i.kind == "file" && i.name.ends_with(".md"))
        .map(|i| i.name.trim_end_matches(".md").to_string())
        .filter(|id| re.is_match(id))
        .collect();
    ids.sort();
    ids.dedup();
    Ok(ids)
}
