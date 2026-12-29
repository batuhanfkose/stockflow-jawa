import copy
import pathlib
import tempfile
import unittest
from unittest.mock import patch
import nova

class BatchTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = pathlib.Path(self.temp.name)
        nova.git(self.root, "init", "-q")
        nova.git(self.root, "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "--allow-empty", "-m", "initial")
        self.bundle = {
            "base": nova.git(self.root, "rev-parse", "HEAD"),
            "branch": "nova/test",
            "pr": 0,
            "summary": "feat: batch changes",
            "commits": [
                {"message": f"feat: change class {i}", "files": [
                    {"path": f"src/{'test' if i == 4 else 'main'}/java/com/stockflow/C{i}.java",
                     "content": f"package com.stockflow; class C{i} {{}}\n"}
                ]} for i in range(5)
            ],
        }

    def test_batch_creates_five_distinct_commits(self):
        with patch("nova.subprocess.run", wraps=nova.subprocess.run) as run:
            nova.apply(self.root, nova.validate(self.bundle))
            self.assertFalse(any(c.args[0][0] == "mvn" for c in run.call_args_list))
        self.assertEqual(nova.git(self.root, "rev-list", "--count", self.bundle["base"]+"..HEAD"), "5")

    def test_over_limit_batch_rejected(self):
        self.bundle["commits"] *= 3
        with self.assertRaises(ValueError):
            nova.validate(self.bundle)

    def test_short_batch_accepted_with_implementation_and_test(self):
        self.bundle["commits"] = [self.bundle["commits"][0], self.bundle["commits"][-1]]
        nova.apply(self.root, nova.validate(self.bundle))
        self.assertEqual(nova.git(self.root, "rev-list", "--count", self.bundle["base"]+"..HEAD"), "2")

    def test_single_commit_accepted_with_implementation_and_test(self):
        self.bundle["commits"] = [{"message": "fix: verified behavior", "files": [
            self.bundle["commits"][0]["files"][0], self.bundle["commits"][-1]["files"][0]]}]
        nova.apply(self.root, nova.validate(self.bundle))
        self.assertEqual(nova.git(self.root, "rev-list", "--count", self.bundle["base"]+"..HEAD"), "1")

    def test_empty_batch_rejected(self):
        self.bundle["commits"] = []
        with self.assertRaisesRegex(ValueError, "0 commits"):
            nova.validate(self.bundle)

    def test_implementation_only_batch_accepted_for_maven_verification(self):
        self.bundle["commits"] = self.bundle["commits"][:1]
        nova.apply(self.root, nova.validate(self.bundle))
        self.assertEqual(nova.git(self.root, "rev-list", "--count", self.bundle["base"]+"..HEAD"), "1")

    def test_test_only_batch_accepted(self):
        self.bundle["commits"] = self.bundle["commits"][-1:]
        nova.apply(self.root, nova.validate(self.bundle))
        self.assertEqual(nova.git(self.root, "rev-list", "--count", self.bundle["base"]+"..HEAD"), "1")

    def test_unchanged_file_rejected(self):
        self.bundle["commits"][1]["files"] = copy.deepcopy(self.bundle["commits"][0]["files"])
        with self.assertRaisesRegex(ValueError, "unchanged"):
            nova.apply(self.root, nova.validate(self.bundle))

    def test_path_outside_java_rejected(self):
        self.bundle["commits"][0]["files"][0]["path"] = ".github/workflows/ci.yml"
        with self.assertRaises(ValueError):
            nova.validate(self.bundle)

class EmptyProposalTests(unittest.TestCase):
    PATH = "src/main/java/com/stockflow/A.java"

    def run_plan(self, commits):
        with tempfile.TemporaryDirectory() as temp:
            root = pathlib.Path(temp) / "work"
            root.mkdir()
            nova.git(root, "init", "-q")
            target = root / self.PATH
            target.parent.mkdir(parents=True)
            target.write_text("class A {}\n")
            nova.git(root, "add", ".")
            nova.git(root, "-c", "user.name=Test", "-c", "user.email=test@example.invalid", "commit", "-qm", "initial")
            out, output = pathlib.Path(temp) / "proposal.json", pathlib.Path(temp) / "output"
            answer = {"candidates": [{"finishReason": "STOP", "content": {"parts": [{"text": nova.json.dumps({"summary": "feat: x", "commits": commits})}]}}]}
            real = nova.subprocess.check_output
            env = {"GEMINI_FREE_TIER_CONFIRMED": "yes", "GEMINI_API_KEY": "k", "GITHUB_RUN_ATTEMPT": "1", "GITHUB_OUTPUT": str(output)}
            with patch.dict("os.environ", env), patch("nova.daily_allowed", return_value=True), patch("nova.generate_json", return_value=answer) as call, \
                    patch("nova.subprocess.check_output", side_effect=lambda cmd, **kw: "[]" if cmd[0] == "gh" else real(cmd, **kw)):
                nova.plan(str(root), str(out))
            self.assertEqual(call.call_count, 1)
            return output.read_text().strip(), nova.read_bundle(out)["commits"] if out.exists() else None

    def commit(self, content, path=PATH):
        return {"message": "fix: real change", "files": [{"path": path, "content": content}]}

    def test_empty_proposal_is_a_clean_outcome(self):
        self.assertEqual(self.run_plan([]), ("result=none", None))

    def test_only_noop_commits_is_a_clean_outcome(self):
        self.assertEqual(self.run_plan([self.commit("class A {}\n"), self.commit("class A  { }\n")]), ("result=none", None))

    def test_noop_commit_does_not_discard_real_work(self):
        result, commits = self.run_plan([self.commit("class A {}\n"), self.commit("class A { int x; }\n"), self.commit("class A { int x; }\n")])
        self.assertEqual((result, len(commits)), ("result=change", 1))

    def test_malformed_proposal_still_fails(self):
        for bad in ("text", [{"message": "fix: x"}], [self.commit("x", "pom.xml")]):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                self.run_plan(bad)

class GeminiFailureTests(unittest.TestCase):
    def http_error(self, code):
        return nova.urllib.error.HTTPError("https://example.invalid", code, "SECRET-DATA", {}, None)

    def test_access_quota_and_invalid_request_do_not_retry(self):
        for code, reason in ((400, "invalid_request"), (401, "access"), (403, "access"), (404, "model_unavailable"), (429, "quota"), (500, "http_error")):
            with self.subTest(code=code), patch("nova.urllib.request.build_opener") as opener, patch("nova.time.sleep") as delay:
                opener.return_value.open.side_effect = self.http_error(code)
                with self.assertRaisesRegex(RuntimeError, f"nova_gemini_{reason} \\(HTTP {code}\\)") as raised:
                    nova.generate_json(object())
                self.assertNotIn("SECRET-DATA", str(raised.exception))
                self.assertEqual(opener.return_value.open.call_count, 1)
                delay.assert_not_called()

    def test_explicit_503_retries_once(self):
        with patch.dict("os.environ", {"GITHUB_EVENT_NAME": "schedule"}), patch("nova.urllib.request.build_opener") as opener, patch("nova.time.sleep") as delay:
            opener.return_value.open.side_effect = [self.http_error(503), self.http_error(503)]
            with self.assertRaisesRegex(RuntimeError, "nova_gemini_transient"):
                nova.generate_json(object())
            self.assertEqual(opener.return_value.open.call_count, 2)
            delay.assert_called_once_with(20)

    def test_uncertain_network_failure_does_not_retry(self):
        with patch("nova.urllib.request.build_opener") as opener, patch("nova.time.sleep") as delay:
            opener.return_value.open.side_effect = nova.urllib.error.URLError("SECRET-DATA")
            with self.assertRaisesRegex(RuntimeError, "nova_gemini_network_uncertain") as raised:
                nova.generate_json(object())
            self.assertNotIn("SECRET-DATA", str(raised.exception))
            self.assertEqual(opener.return_value.open.call_count, 1)
            delay.assert_not_called()

if __name__ == "__main__":
    unittest.main()
