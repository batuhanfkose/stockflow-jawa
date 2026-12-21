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

    def test_short_batch_rejected(self):
        self.bundle["commits"].pop()
        with self.assertRaises(ValueError):
            nova.validate(self.bundle)

    def test_unchanged_file_rejected(self):
        self.bundle["commits"][1]["files"] = copy.deepcopy(self.bundle["commits"][0]["files"])
        with self.assertRaisesRegex(ValueError, "unchanged"):
            nova.apply(self.root, nova.validate(self.bundle))

    def test_path_outside_java_rejected(self):
        self.bundle["commits"][0]["files"][0]["path"] = ".github/workflows/ci.yml"
        with self.assertRaises(ValueError):
            nova.validate(self.bundle)

if __name__ == "__main__":
    unittest.main()
