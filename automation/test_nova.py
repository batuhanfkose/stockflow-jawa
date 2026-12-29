import copy
import json
import os
import pathlib
import time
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

class CopilotTests(unittest.TestCase):
    """A stub `copilot` executable stands in for the CLI; it edits the checkout it is started in."""
    def setUp(self):
        temp = tempfile.TemporaryDirectory(); self.addCleanup(temp.cleanup)
        self.temp = pathlib.Path(temp.name); self.root = self.temp / "repo"; (self.temp / "bin").mkdir()
        source = self.root / "src/main/java/com/stockflow"; source.mkdir(parents=True)
        (source / "A.java").write_text("class A {}\n"); (self.root / "pom.xml").write_text("<project/>\n")
        nova.git(self.root, "init", "-q"); nova.git(self.root, "add", ".")
        nova.git(self.root, "-c", "user.name=T", "-c", "user.email=t@example.invalid", "commit", "-qm", "initial")
        self.base = nova.git(self.root, "rev-parse", "HEAD")
        env = patch.dict(os.environ, {"PATH": f"{self.temp / 'bin'}:{os.environ['PATH']}", "COPILOT_GITHUB_TOKEN": "tok-value",
                                      "GH_TOKEN": "repo-token", "GEMINI_API_KEY": "gem-key"}); env.start(); self.addCleanup(env.stop)

    def stub(self, body, **quota):
        quota = {"isUnlimitedEntitlement": False, "remainingPercentage": 80, "overage": 0, "overageAllowedWithExhaustedQuota": False, **quota}
        answer = json.dumps({"jsonrpc": "2.0", "id": 2, "result": {"quotaSnapshots": {"chat": quota, "premium_interactions": {**quota, "remainingPercentage": 0, "hasQuota": False}}}})
        path = self.temp / "bin/copilot"
        path.write_text(f"""#!/bin/sh
if [ "$1" = --headless ]; then printf 'Content-Length: {len(answer)}\\r\\n\\r\\n%s' '{answer}'; exec sleep 5; fi
{body}
"""); path.chmod(0o755)

    def propose(self, note=""):
        return nova.copilot_proposal(self.root, self.base, "validation", note)

    A = "src/main/java/com/stockflow/A.java"

    def test_edit_becomes_one_valid_commit_and_checkout_is_untouched(self):
        self.stub(f"""echo 'class A {{ int x; }}' > {self.A}
echo 'Done. {{"message": "fix: guard stock", "summary": "Guards stock"}}'""")
        proposal = self.propose()
        self.assertEqual(proposal["commits"], [{"message": "fix: guard stock", "files": [{"path": self.A, "content": "class A { int x; }\n"}]}])
        nova.validate({"base": self.base, "branch": "nova/test", "pr": 0, **proposal})
        self.assertEqual(nova.git(self.root, "status", "--porcelain"), "")

    def test_cli_gets_no_repository_or_gemini_credentials_and_no_shell(self):
        self.stub(f"env > {self.temp}/env; printf '%s\\n' \"$@\" > {self.temp}/args")
        self.propose("advice text")
        env, args = (self.temp / "env").read_text(), (self.temp / "args").read_text().splitlines()
        self.assertNotIn("repo-token", env); self.assertNotIn("gem-key", env)
        self.assertNotIn(f"HOME={os.environ.get('HOME')}\n", env)
        self.assertIn("advice text", "\n".join(args)); self.assertNotIn("tok-value", "\n".join(args))
        self.assertIn(("--deny-tool", "shell"), list(zip(args, args[1:])))
        self.assertIn(("--max-ai-credits", "30"), list(zip(args, args[1:])))
        self.assertFalse({"--yolo", "--allow-all", "--allow-all-tools", "--allow-all-paths"} & set(args))
        self.assertNotIn("bash", args)

    def test_no_edit_is_a_clean_outcome(self):
        self.stub("echo nothing to do")
        self.assertEqual(self.propose()["commits"], [])

    def test_change_outside_java_sources_is_rejected(self):
        for body in ("echo x >> pom.xml", f"rm {self.A}", "mkdir -p .github && echo x > .github/a.yml", f"ln -sf /etc/hostname {self.A}"):
            with self.subTest(body=body), self.assertRaises(ValueError):
                self.stub(body); self.propose()

    def test_unusable_message_falls_back_to_a_neutral_one(self):
        self.stub(f"echo 'class A {{ int y; }}' > {self.A}; echo 'I am done'")
        self.assertEqual(self.propose()["commits"][0]["message"], "fix: improve inventory behavior")

    def test_failures_use_fixed_codes_without_cli_output(self):
        for text, code in (("quota exceeded for SECRET-DATA", "copilot_quota"), ("Authentication failed SECRET-DATA", "copilot_access"), ("boom SECRET-DATA", "copilot_failed")):
            with self.subTest(code=code), self.assertRaises(nova.CopilotUnavailable) as raised:
                self.stub(f"echo '{text}' >&2; exit 1"); self.propose()
            self.assertEqual(str(raised.exception), code)

    def test_paid_usage_low_or_unreadable_allowance_stops_before_any_model_call(self):
        for quota, code in (({"overageAllowedWithExhaustedQuota": True}, "paid_usage_enabled"), ({"overage": 2}, "paid_usage_enabled"),
                            ({"remainingPercentage": 9}, "quota"), ({"overage": None}, "quota_unreadable")):
            with self.subTest(quota=quota), self.assertRaisesRegex(nova.CopilotUnavailable, f"^copilot_{code}$"):
                self.stub(f"touch {self.temp}/called", **quota); self.propose()
        (self.temp / "bin/copilot").write_text("#!/bin/sh\nexit 1\n")
        with self.assertRaisesRegex(nova.CopilotUnavailable, "quota_unreadable"):
            self.propose()
        self.assertFalse((self.temp / "called").exists())

    def test_missing_token_means_unavailable(self):
        self.stub("exit 0")
        with patch.dict(os.environ, {"COPILOT_GITHUB_TOKEN": ""}), self.assertRaisesRegex(nova.CopilotUnavailable, "not_configured"):
            self.propose()

    def plan(self, engine):
        real = nova.subprocess.check_output
        gemini = {"summary": "feat: gemini", "commits": [{"message": "feat: gemini change", "files": [{"path": self.A, "content": "class A { int g; }\n"}]}]}
        out = self.temp / "proposal.json"
        with patch.dict(os.environ, {"GEMINI_FREE_TIER_CONFIRMED": "yes", "GITHUB_RUN_ATTEMPT": "1", "NOVA_ENGINE": engine, "GITHUB_OUTPUT": str(self.temp / "gh")}), \
             patch("nova.daily_allowed", return_value=True), patch("nova.help_note", return_value=""), \
             patch("nova.gemini_proposal", return_value=gemini) as model, \
             patch("nova.subprocess.check_output", side_effect=lambda c, **k: "[]" if c[0] == "gh" else real(c, **k)):
            nova.plan(self.root, out)
        return json.loads(out.read_text())["commits"][0]["message"], model.call_count

    def test_engine_choice_and_fallback(self):
        work = f"echo 'class A {{ int x; }}' > {self.A}; echo '{{\"message\": \"fix: by copilot\"}}'"
        self.stub(work)
        self.assertEqual(self.plan("copilot"), ("fix: by copilot", 0))
        self.assertEqual(self.plan(""), ("feat: gemini change", 1))
        self.stub("echo quota >&2; exit 1")
        self.assertEqual(self.plan("copilot"), ("feat: gemini change", 1))

class ProveFixTests(unittest.TestCase):
    """A stub `mvn` fails the regression test while the old source is present, like a real bug would."""
    MAIN, TEST = "src/main/java/com/stockflow/A.java", "src/test/java/com/stockflow/ATest.java"

    def setUp(self):
        temp = tempfile.TemporaryDirectory(); self.addCleanup(temp.cleanup)
        self.temp = pathlib.Path(temp.name); self.root = self.temp / "repo"; (self.temp / "bin").mkdir()
        (self.root / self.MAIN).parent.mkdir(parents=True); (self.root / self.MAIN).write_text("class A { int old; }\n")
        nova.git(self.root, "init", "-q"); nova.git(self.root, "add", ".")
        nova.git(self.root, "-c", "user.name=T", "-c", "user.email=t@example.invalid", "commit", "-qm", "initial")
        env = patch.dict(os.environ, {"PATH": f"{self.temp / 'bin'}:{os.environ['PATH']}"}); env.start(); self.addCleanup(env.stop)

    def verify(self, on_old, message="fix: guard stock", files=("MAIN", "TEST")):
        mvn = self.temp / "bin/mvn"
        mvn.write_text(f"""#!/bin/sh
echo "$@" >> {self.temp}/calls
grep -q old {self.MAIN} || exit 0
{on_old}
"""); mvn.chmod(0o755)
        content = {"MAIN": "class A { int fresh; }\n", "TEST": "class ATest { }\n"}
        nova.apply(self.root, nova.validate({"base": nova.git(self.root, "rev-parse", "HEAD"), "branch": "nova/test", "pr": 0, "summary": message,
            "commits": [{"message": message, "files": [{"path": getattr(self, f), "content": content[f]} for f in files]}]}), verify=True)
        return (self.temp / "calls").read_text().splitlines()

    FAILS = """mkdir -p target/surefire-reports
echo '<testcase name="x" classname="com.stockflow.ATest"><failure/></testcase>' > target/surefire-reports/TEST-a.xml; exit 1"""

    def test_fix_whose_test_fails_on_old_code_is_accepted(self):
        calls = self.verify(self.FAILS)
        self.assertEqual(len(calls), 2); self.assertIn("-Dtest=ATest", calls[1])
        self.assertEqual(nova.git(self.root, "status", "--porcelain"), "")

    def test_fix_whose_test_passes_on_old_code_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "also passes without"):
            self.verify("exit 0")

    def test_fix_whose_test_cannot_run_on_old_code_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "does not run"):
            self.verify("exit 1")

    def test_fix_without_a_test_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "without a regression test"):
            self.verify("exit 0", files=("MAIN",))

    def test_other_commit_types_are_not_affected(self):
        self.assertEqual(len(self.verify("exit 0", "refactor: tidy stock", ("MAIN",))), 1)

class HelpTests(unittest.TestCase):
    def note(self, body, code=0):
        with patch("nova.subprocess.run", return_value=nova.subprocess.CompletedProcess([], code, body, "")):
            return nova.help_note()

    def test_only_fresh_plain_text_is_used(self):
        now = int(time.time())
        self.assertEqual(self.note(json.dumps({"created": now, "text": "x" * 2000})), "x" * 1500)
        for body in ("", "[]", "null", json.dumps({"created": now - 4 * 86400, "text": "old"}), json.dumps({"created": now, "text": 5})):
            self.assertEqual(self.note(body), "")
        self.assertEqual(self.note(json.dumps({"created": now, "text": "a"}), 1), "")

    def test_failed_tests_are_named_without_output(self):
        with tempfile.TemporaryDirectory() as temp, patch("builtins.print") as out:
            reports = pathlib.Path(temp) / "target/surefire-reports"; reports.mkdir(parents=True)
            (reports / "TEST-a.xml").write_text('<testsuite><testcase name="ok" classname="com.stockflow.ATest" time="0"/>'
                '<testcase name="rejects" classname="com.stockflow.ATest" time="0">\n<failure message="SECRET-DATA">x</failure></testcase></testsuite>')
            nova.report_failed_tests(temp)
        self.assertEqual(out.call_args.args[0], "::error title=nova-stuck::tests_failed ATest.rejects")

if __name__ == "__main__":
    unittest.main()
