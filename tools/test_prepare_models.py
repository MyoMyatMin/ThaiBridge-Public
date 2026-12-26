#!/usr/bin/env python3
"""Unit & integration tests for tools/prepare-models.py (fully offline, zero network)."""

from __future__ import annotations

import importlib.util
import json
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parent.parent
TOOL_PATH = REPO_ROOT / "tools" / "prepare-models.py"


def load_tool():
    spec = importlib.util.spec_from_file_location("prepare_models", TOOL_PATH)
    mod = importlib.util.module_from_spec(spec)
    sys.modules["prepare_models"] = mod
    spec.loader.exec_module(mod)
    return mod


class PrepareModelsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tool = load_tool()

    def test_manifest_command_prints_pinned_revisions(self):
        out = subprocess.check_output([sys.executable, str(TOOL_PATH), "manifest"], text=True)
        data = json.loads(out)
        self.assertEqual(data["exporter"]["revision"], "0974c697eea4070981d3eb13adced1e06113a1d3")
        self.assertEqual(
            data["models"]["batch"]["upstream_revision"],
            "da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8",
        )
        self.assertEqual(
            data["models"]["streaming"]["upstream_revision"],
            "caca4873fdc8348e9cc6cac89d1090358510f2fb",
        )

    def test_refuses_silent_download_without_flag(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = subprocess.run(
                [sys.executable, str(TOOL_PATH), "batch", "--output", tmp],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("No local checkpoint provided", proc.stderr)

    def test_refuses_non_interactive_download_without_explicit_terms_flag(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = subprocess.run(
                [sys.executable, str(TOOL_PATH), "batch", "--download", "--output", tmp],
                input="",
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("--accept-upstream-terms", proc.stderr)

    def test_verify_only_accepts_valid_and_rejects_corrupt_and_swapped(self):
        batch_dir = REPO_ROOT / "artifacts" / "edge-export"
        stream_dir = REPO_ROOT / "artifacts" / "wo006-streaming" / "edge-streaming-f32"
        if not batch_dir.is_dir() or not stream_dir.is_dir():
            self.skipTest("Local verified model exports not present in workspace")

        # Valid batch & streaming pass
        self.assertEqual(
            subprocess.call(
                [sys.executable, str(TOOL_PATH), "batch", "--verify-only", str(batch_dir)],
                stdout=subprocess.DEVNULL,
            ),
            0,
        )
        self.assertEqual(
            subprocess.call(
                [sys.executable, str(TOOL_PATH), "streaming", "--verify-only", str(stream_dir)],
                stdout=subprocess.DEVNULL,
            ),
            0,
        )

        # Swapped model rejected with clear cross-model message
        proc = subprocess.run(
            [sys.executable, str(TOOL_PATH), "batch", "--verify-only", str(stream_dir)],
            capture_output=True,
            text=True,
        )
        self.assertNotEqual(proc.returncode, 0)
        self.assertIn("Streaming", proc.stderr)

        # Corrupted file rejected
        with tempfile.TemporaryDirectory() as tmp:
            bad = Path(tmp) / "edge-export"
            shutil.copytree(batch_dir, bad)
            cfg = bad / "config.json"
            raw = bytearray(cfg.read_bytes())
            raw[0] ^= 0xFF
            cfg.write_bytes(bytes(raw))
            proc = subprocess.run(
                [sys.executable, str(TOOL_PATH), "batch", "--verify-only", str(bad)],
                capture_output=True,
                text=True,
            )
            self.assertNotEqual(proc.returncode, 0)
            self.assertIn("SHA-256 mismatch", proc.stderr)

    def test_end_to_end_streaming_local_checkpoint_export(self):
        ckpt = REPO_ROOT / "artifacts" / "wo006-streaming" / "typhoon_asr_edge_streaming.nemo"
        exporter = REPO_ROOT / "artifacts" / "src" / "typhoon-asr-inference"
        py = REPO_ROOT / "artifacts" / "edge-venv" / "bin" / "python"
        if not (ckpt.is_file() and exporter.is_dir() and py.is_file()):
            self.skipTest("Local streaming checkpoint or exporter venv not present")

        with tempfile.TemporaryDirectory() as tmp:
            out_root = Path(tmp) / "prepared"
            proc = subprocess.run(
                [
                    sys.executable,
                    str(TOOL_PATH),
                    "streaming",
                    "--local-checkpoint",
                    str(ckpt),
                    "--exporter-repo",
                    str(exporter),
                    "--python",
                    str(py),
                    "--output",
                    str(out_root),
                ],
                capture_output=True,
                text=True,
            )
            self.assertEqual(proc.returncode, 0, msg=proc.stderr + "\n" + proc.stdout)
            bundle = out_root / "typhoon-asr-edge-streaming"
            self.assertTrue((bundle / "ATTRIBUTION.txt").is_file())
            self.assertTrue((bundle / "LICENSE-CC-BY-SA-4.0.txt").is_file())
            self.assertTrue((bundle / "INSTALL.txt").is_file())
            self.assertTrue((bundle / "SHA256SUMS.txt").is_file())
            # Verify generated SHA256SUMS.txt with shasum
            check = subprocess.run(
                ["shasum", "-a", "256", "-c", "SHA256SUMS.txt"],
                cwd=str(bundle),
                capture_output=True,
                text=True,
            )
            self.assertEqual(check.returncode, 0, msg=check.stdout + check.stderr)


if __name__ == "__main__":
    unittest.main(verbosity=2)
