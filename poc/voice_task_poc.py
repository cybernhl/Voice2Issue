#!/usr/bin/env python3
"""語音派任務 POC：模擬 TinyASR 逐字稿 -> 校正 -> GitHub issue payload。

設計原則（使用者 2027-01-01 指定）：
- 辨識錯了也不能漏掉/卡住：原始逐字稿永遠保留，校正版另外附，修正清單透明列出。
- 接收端 Muse 以「校正版 + 原始版」推估意圖，ack 時複述理解，使用者可在 issue 更正。
- 建 issue 前以 client UUID 防重複；送出失敗進佇列重試，不丟棄。
本 POC 預設 dry-run（mock GitHub），不連網、不需要 token。
真實送出：設 GITHUB_TOKEN 環境變數並加 --send（token 由 repo 擁有人填入 App/環境，不寫進程式碼）。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import sys
import urllib.request
import uuid
from dataclasses import asdict, dataclass, field
from datetime import datetime
from zoneinfo import ZoneInfo

# 已知誤辨詞彙表：來自使用者實際語音訊息的誤辨樣態。
# 之後同一份詞彙也餵 TinyASR set_context 做辨識前偏置，雙層校正。
CORRECTIONS: list[tuple[str, str]] = [
    (r"Evento|Event\s*到|event\s*到", "event-doorbell"),
    (r"Get\s*Action|Git\s*Action(?!s)", "GitHub Actions"),
    (r"SS\s*key|SH\s*key", "SSH key"),
    (r"Report\s*擁有人", "repo 擁有人"),
    (r"(新的|另外一個|另外的)\s*report", r"\1repo"),
    (r"hand\s*off|handle(?=是寫錯)", "HANDOFF"),
    (r"(?<![A-Za-z])VN(?![A-Za-z])", "VM"),
    (r"tiny\s*ASR|T那個", "TinyASR"),
    (r"監制|建制(?=的時候)", "建置"),
    (r"鬼鬼頭|鬼頭", "（權限確認）"),
    (r"水晶洞", "水晶洞"),  # 專有名詞，保留
]

# TinyASR set_context 偏置詞彙（辨識前）
CONTEXT_VOCAB = [
    "event-doorbell", "GitHub Actions", "SSH key", "TinyASR", "MOSS",
    "HANDOFF", "repo", "issue", "Muse", "333e931", "954d02e",
    "23b536b", "24e1240", "770463f", "token", "deploy key",
]

MUSE_ID_RE = re.compile(r"\b[0-9a-f]{7}\b")
DEFAULT_ASSIGNEE = "333e931"
TARGET_REPO = "cybernhl/event-doorbell"


@dataclass
class VoiceTask:
    raw_transcript: str
    corrected_transcript: str
    corrections: list[str] = field(default_factory=list)
    assignees: list[str] = field(default_factory=list)
    client_uuid: str = field(default_factory=lambda: str(uuid.uuid4()))
    created_at: str = field(
        default_factory=lambda: datetime.now(ZoneInfo("Asia/Taipei")).isoformat(timespec="seconds")
    )
    needs_review: bool = False


def correct_transcript(raw: str) -> tuple[str, list[str]]:
    text, applied = raw, []
    for pattern, replacement in CORRECTIONS:
        new = re.sub(pattern, replacement, text, flags=re.IGNORECASE)
        if new != text:
            applied.append(f"{pattern} -> {replacement}")
            text = new
    return text, applied


def parse_task(raw: str, default_assignee: str = DEFAULT_ASSIGNEE) -> VoiceTask:
    corrected, applied = correct_transcript(raw.strip())
    assignees = sorted(set(MUSE_ID_RE.findall(corrected))) or [default_assignee]
    # 逐字稿太短或校正比例過高時標記待確認，但仍送出（不漏掉），由 ack 複述把關。
    needs_review = len(corrected) < 8 or len(applied) >= 5
    return VoiceTask(raw.strip(), corrected, applied, assignees,
                     needs_review=needs_review)


def build_issue_payload(task: VoiceTask) -> dict:
    first = re.split(r"[。！？\n]", task.corrected_transcript)[0].strip()
    title = f"[語音任務] {first[:60]}" if first else "[語音任務]（逐字稿待確認）"
    body = "\n".join([
        f"指派：{'、'.join(task.assignees)}",
        f"時間：{task.created_at}（Asia/Taipei）",
        f"client-uuid: {task.client_uuid}",
        "",
        "## 任務內容（校正版）",
        task.corrected_transcript or "（空）",
        "",
        "## 原始逐字稿（未校正，推估意圖時對照）",
        task.raw_transcript or "（空）",
        "",
        "## 自動校正清單",
        *([f"- {c}" for c in task.corrections] or ["- （無）"]),
        "",
        "接收端請在 ack 複述你理解的任務；理解有誤使用者會在此 issue 更正。"
        + ("本筆校正較多，請特別確認。" if task.needs_review else ""),
    ])
    return {"title": title, "body": body}


class MockGitHub:
    """模擬 GitHub API：記錄已建 issue，以 client-uuid 防重複。"""

    def __init__(self) -> None:
        self.issues: list[dict] = []

    def create_issue(self, repo: str, payload: dict) -> dict:
        m = re.search(r"client-uuid: ([0-9a-f-]{36})", payload["body"])
        if m:
            for issue in self.issues:
                if m.group(1) in issue["body"]:
                    return {**issue, "deduplicated": True}
        issue = {"number": len(self.issues) + 1, "repo": repo, **payload,
                 "html_url": f"https://github.com/{repo}/issues/{len(self.issues) + 1}",
                 "deduplicated": False}
        self.issues.append(issue)
        return issue


def send_real(repo: str, payload: dict, token: str) -> dict:
    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}/issues",
        data=json.dumps(payload).encode(),
        headers={"Authorization": f"Bearer {token}",
                 "Accept": "application/vnd.github+json",
                 "Content-Type": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read())


DEMO_RAW = (
    "你在Evento那一串跟一下，跟他說我在交付你這個任務，你在開發中，"
    "就是用issue發配任務，然後成果寫到另外新的report去，"
    "你只有SH key，token我這邊是Report擁有人我會填，"
    "建置要用Get Action，不要一直問我權限，tinyASR可以用最新版"
)


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("transcript", nargs="?", default=DEMO_RAW,
                    help="模擬 ASR 逐字稿（預設用一段含典型誤辨的示範）")
    ap.add_argument("--repo", default=TARGET_REPO)
    ap.add_argument("--send", action="store_true",
                    help="真實送出（需 GITHUB_TOKEN 環境變數）；預設 dry-run mock")
    args = ap.parse_args()

    task = parse_task(args.transcript)
    payload = build_issue_payload(task)
    print("=== 校正後逐字稿 ===")
    print(task.corrected_transcript)
    print("\n=== 校正清單 ===")
    print("\n".join(task.corrections) or "（無）")
    print("\n=== Issue payload ===")
    print(json.dumps(payload, ensure_ascii=False, indent=2))

    if args.send:
        token = os.environ.get("GITHUB_TOKEN", "")
        if not token:
            print("\n--send 需要 GITHUB_TOKEN 環境變數（由 repo 擁有人填入）", file=sys.stderr)
            return 2
        result = send_real(args.repo, payload, token)
        print("\n已建立：", result.get("html_url"))
    else:
        mock = MockGitHub()
        first = mock.create_issue(args.repo, payload)
        again = mock.create_issue(args.repo, payload)  # 模擬逾時重送
        print(f"\n[dry-run] mock issue #{first['number']} {first['html_url']}")
        print(f"[dry-run] 重送同 UUID -> deduplicated={again['deduplicated']}（不重開）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
