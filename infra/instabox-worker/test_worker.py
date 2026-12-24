import tempfile
import unittest
from pathlib import Path

from worker import is_within, validate_command, Worker

class WorkerSafetyTests(unittest.TestCase):
    def test_allowlisted_command(self):
        self.assertEqual(validate_command(["python3", "--version"])[0], "python3")

    def test_rejects_shell(self):
        with self.assertRaises(ValueError):
            validate_command(["bash", "-lc", "echo unsafe"])

    def test_rejects_git_push(self):
        with self.assertRaises(ValueError):
            validate_command(["git", "push"])

    def test_workspace_escape_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            worker = Worker(root, "test-token")
            with self.assertRaises(ValueError):
                worker.execute({"command": ["python3", "--version"], "cwd": "../"})

    def test_exec_smoke(self):
        with tempfile.TemporaryDirectory() as tmp:
            worker = Worker(Path(tmp), "test-token")
            result = worker.execute({"command": ["python3", "--version"], "cwd": "."})
            self.assertTrue(result["ok"])
            self.assertIn("Python", result["output"])

if __name__ == "__main__":
    unittest.main()
