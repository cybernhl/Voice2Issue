import unittest

from voice_task_poc import MockGitHub, build_issue_payload, parse_task


class TestVoiceTaskPoc(unittest.TestCase):
    def test_corrects_known_misrecognitions_and_keeps_raw(self):
        raw = "你在Evento那邊用Get Action建置，我給你SH key"
        task = parse_task(raw)
        self.assertIn("event-doorbell", task.corrected_transcript)
        self.assertIn("GitHub Actions", task.corrected_transcript)
        self.assertIn("SSH key", task.corrected_transcript)
        self.assertEqual(task.raw_transcript, raw)  # 原始版永遠保留
        self.assertTrue(task.corrections)

    def test_default_assignee_and_named_assignee(self):
        self.assertEqual(parse_task("幫我研究一下").assignees, ["333e931"])
        self.assertEqual(parse_task("954d02e 請你裁示").assignees, ["954d02e"])

    def test_payload_contains_both_versions_and_uuid(self):
        task = parse_task("Evento 開一個 issue")
        payload = build_issue_payload(task)
        self.assertTrue(payload["title"].startswith("[語音任務]"))
        self.assertIn(task.client_uuid, payload["body"])
        self.assertIn("原始逐字稿", payload["body"])
        self.assertIn("ack 複述", payload["body"])

    def test_dedupe_on_resend(self):
        mock = MockGitHub()
        payload = build_issue_payload(parse_task("測試任務內容夠長"))
        first = mock.create_issue("cybernhl/event-doorbell", payload)
        again = mock.create_issue("cybernhl/event-doorbell", payload)
        self.assertFalse(first["deduplicated"])
        self.assertTrue(again["deduplicated"])
        self.assertEqual(len(mock.issues), 1)

    def test_short_transcript_flagged_but_not_dropped(self):
        task = parse_task("嗯")
        self.assertTrue(task.needs_review)
        self.assertTrue(build_issue_payload(task)["body"])  # 仍產生 payload，不漏掉


if __name__ == "__main__":
    unittest.main()


class TestIntents(unittest.TestCase):
    def test_four_voice_commands(self):
        from voice_task_poc import build_comment_payload
        self.assertEqual(parse_task("幫我開一張新 Issue，研究穿隧").intent, "create_issue")
        self.assertEqual(parse_task("這段話追加到上次那張 Issue，補充說明").intent, "append_last")
        bug = parse_task("幫我記錄今天發現的 Bug，按鈕按了沒反應")
        self.assertEqual((bug.intent, bug.labels), ("bug", ["bug"]))
        feat = parse_task("把這段語音整理成 Feature Request，想要桌面小工具")
        self.assertEqual((feat.intent, feat.labels), ("feature_request", ["enhancement"]))
        self.assertIn("語音追加", build_comment_payload(
            parse_task("追加到上次那張 Issue，補一句"))["body"])

    def test_append_to_last_mock(self):
        from voice_task_poc import build_comment_payload
        mock = MockGitHub()
        mock.create_issue("cybernhl/event-doorbell",
                          build_issue_payload(parse_task("第一張任務內容")))
        c = mock.append_to_last("cybernhl/event-doorbell",
                                build_comment_payload(parse_task("追加到上次那張 Issue")))
        self.assertEqual(c["issue_number"], 1)
