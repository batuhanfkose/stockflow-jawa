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
