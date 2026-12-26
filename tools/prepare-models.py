#!/usr/bin/env python3
"""Prepare verified local offline ASR models for ThaiBridge (Bring Your Own Model).

This tool prepares Typhoon ASR Edge (batch) and Typhoon ASR Edge Streaming
locally from official pinned upstream sources using the upstream
typhoon-asr-inference exporter (never re-implementing the converter).

Privacy & network policy:
- Never downloads anything silently. Network access occurs ONLY when you
  explicitly pass --download and confirm upstream license/terms.
- Never uploads user audio, transcripts, or telemetry.
- Once prepared and imported, ThaiBridge runs 100% offline.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import subprocess
import sys
import tempfile
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Optional, Tuple

EXPORTER_REPO_URL = "https://github.com/pongib/typhoon-asr-inference.git"
EXPORTER_REVISION = "0974c697eea4070981d3eb13adced1e06113a1d3"
EXPORTER_SCRIPT_REL = Path("engine/tools/export_weights.py")
EXPORTER_SCRIPT_SHA256 = "271e801f5112fa05839900975cdd685a67b9b9615cbeb6b36ca5161df318adba"

CC_BY_SA_URL = "https://creativecommons.org/licenses/by-sa/4.0/"
OPENTYPHOON_TAC_URL = "https://opentyphoon.ai/tac"

OPTIONAL_KEYWORD_VERIFIERS: Dict[str, Tuple[int, str]] = {
    "kws_verifier.json": (
        500_036,
        "22b68627adc75ccf83ff733207ee148157691cd431fd9befbca1a81e939da9c8",
    ),
    "kws_verifier_stage1.json": (
        498_012,
        "da6fdacba778683f2686534b48d2394e6bb455def9b8dfb8ce7d629abfcc5d41",
    ),
}


@dataclass(frozen=True)
class ModelSpec:
    key: str
    display_name: str
    model_id: str
    import_dirname: str
    upstream_repo: str
    upstream_revision: str
    checkpoint_name: str
    checkpoint_bytes: int
    checkpoint_sha256: str
    seed_config_rel: Optional[Path]
    expected_files: Dict[str, Tuple[int, str]]
    attribution_authors: str
    citation: Optional[str]

    @property
    def checkpoint_url(self) -> str:
        return (
            f"{self.upstream_repo}/resolve/"
            f"{self.upstream_revision}/{self.checkpoint_name}"
        )

    @property
    def tree_url(self) -> str:
        return f"{self.upstream_repo}/tree/{self.upstream_revision}"


MODELS: Dict[str, ModelSpec] = {
    "batch": ModelSpec(
        key="batch",
        display_name="Typhoon ASR Edge (Batch — Default)",
        model_id="typhoon-asr-edge",
        import_dirname="edge-export",
        upstream_repo="https://huggingface.co/typhoon-ai/typhoon-asr-edge",
        upstream_revision="da33d5b3ddb219e9151baf2b4429dfe50cfdc0f8",
        checkpoint_name="typhoon_asr_edge.nemo",
        checkpoint_bytes=133_335_040,
        checkpoint_sha256="5a66e44bf6467c91ca01898cd166c7c57dc1482f5da66026fc87102fd78aa3b9",
        seed_config_rel=None,
        expected_files={
            "config.json": (
                1_330,
                "b4db5767e8d2b81215966e0676901c3c0c0ca3b3f27a33072b136ea36b627419",
            ),
            "model.safetensors": (
                132_748_060,
                "b8c0092a3bc1a9f900614ca077f8dcd625c1649949f48cfe739498ee91c13306",
            ),
            "tokenizer.json": (
                46_585,
                "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea",
            ),
            "vocab.json": (
                29_149,
                "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc",
            ),
        },
        attribution_authors=(
            "Typhoon Team, SCB 10X. Warit Sirichotedumrong, Adisai Na-Thalang, "
            "Shah Faisal Wani, Tanawin Samutsin, and Sittipong Sripaisarnmongkol."
        ),
        citation="https://arxiv.org/abs/2611.39339",
    ),
    "streaming": ModelSpec(
        key="streaming",
        display_name="Typhoon ASR Edge Streaming (Optional — Quick Conversation & Live Captions)",
        model_id="typhoon-asr-edge-streaming",
        import_dirname="edge-streaming-f32",
        upstream_repo="https://huggingface.co/typhoon-ai/typhoon-asr-edge-streaming",
        upstream_revision="caca4873fdc8348e9cc6cac89d1090358510f2fb",
        checkpoint_name="typhoon_asr_edge_streaming.nemo",
        checkpoint_bytes=133_601_280,
        checkpoint_sha256="a774f657929f1ddc014f2b66ac310ccdadfef09a01a6fbbb4c229f76d2daedc2",
        seed_config_rel=Path("models/typhoon-asr-edge-streaming/config.json"),
        expected_files={
            "config.json": (
                5_383,
                "0acb316e4b331b68b524df9c1317d16cac98c64a61e44e9e94993df6abf85791",
            ),
            "model.safetensors": (
                133_010_220,
                "0cd47396198fd854df9e51dae7e9bdab4fb5f0de9686c870f842f13dfa8c04e7",
            ),
            "tokenizer.json": (
                46_585,
                "2468eed7cc48d209e2d1afb5c8a18a234321107766a6893d538672091e5f46ea",
            ),
            "vocab.json": (
                29_149,
                "c524fa728033dd2c1d88dbecda90706582eabbb28b4370a41381cd2705c7dfdc",
            ),
        },
        attribution_authors="Typhoon Team, SCB 10X.",
        citation=None,
    ),
}


def sha256_file(path: Path) -> Tuple[int, str]:
    if path.is_symlink() or not path.is_file():
        raise ValueError(f"Expected regular file: {path}")
    digest = hashlib.sha256()
    total = 0
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(1024 * 1024)
            if not chunk:
                break
            total += len(chunk)
            digest.update(chunk)
    return total, digest.hexdigest()


def verify_file(path: Path, expected_bytes: int, expected_sha256: str, label: str) -> None:
    if not path.exists():
        raise FileNotFoundError(f"Missing {label}: {path}")
    actual_bytes, actual_sha = sha256_file(path)
    if actual_bytes != expected_bytes:
        raise ValueError(
            f"{label} size mismatch: expected {expected_bytes} bytes, got {actual_bytes} ({path})"
        )
    if actual_sha != expected_sha256:
        raise ValueError(
            f"{label} SHA-256 mismatch: expected {expected_sha256}, got {actual_sha} ({path})"
        )


def verify_exported_dir(model_dir: Path, spec: ModelSpec) -> Dict[str, Tuple[int, str]]:
    if not model_dir.is_dir():
        raise FileNotFoundError(f"Model directory does not exist: {model_dir}")
    # Check for cross-model confusion first so users get an actionable message.
    other = MODELS["streaming" if spec.key == "batch" else "batch"]
    cfg_path = model_dir / "config.json"
    if cfg_path.is_file() and not cfg_path.is_symlink():
        _, actual_cfg_sha = sha256_file(cfg_path)
        if actual_cfg_sha == other.expected_files["config.json"][1]:
            raise ValueError(
                f"{model_dir} contains {other.display_name}, not {spec.display_name}."
            )
    verified: Dict[str, Tuple[int, str]] = {}
    for name, (exp_bytes, exp_sha) in sorted(spec.expected_files.items()):
        verify_file(model_dir / name, exp_bytes, exp_sha, f"{spec.key}/{name}")
        verified[name] = (exp_bytes, exp_sha)
    return verified


def confirm_download(spec: ModelSpec, accept_terms: bool) -> None:
    print("\n=== Explicit Download Confirmation Required ===")
    print(f"Model:          {spec.display_name}")
    print(f"Upstream URL:   {spec.checkpoint_url}")
    print(f"Expected bytes: {spec.checkpoint_bytes:,}")
    print(f"Expected SHA256:{spec.checkpoint_sha256}")
    print(f"Weights license:CC BY-SA 4.0 ({CC_BY_SA_URL})")
    print(f"Publisher terms:{OPENTYPHOON_TAC_URL}")
    print("Note: ThaiBridge never downloads models silently. By downloading,")
    print("you obtain the checkpoint directly from the official upstream host.")
    if accept_terms:
        print("Proceeding because --accept-upstream-terms was explicitly specified.\n")
        return
    if not sys.stdin.isatty():
        raise RuntimeError(
            "Refusing non-interactive download without --accept-upstream-terms."
        )
    reply = input("Type YES to download from official upstream URL: ").strip()
    if reply != "YES":
        raise RuntimeError("Download cancelled by user.")


def download_pinned_file(url: str, dest: Path, expected_bytes: int, expected_sha256: str) -> None:
    if not url.startswith("https://"):
        raise ValueError(f"Refusing non-HTTPS URL: {url}")
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "ThaiBridge-ModelPrep/0.5.1"})
    print(f"Downloading {url} -> {dest} ...")
    try:
        with urllib.request.urlopen(req, timeout=60) as resp, tmp.open("wb") as out:
            downloaded = 0
            while True:
                chunk = resp.read(1024 * 1024)
                if not chunk:
                    break
                out.write(chunk)
                downloaded += len(chunk)
                if downloaded > expected_bytes + 4096:
                    raise ValueError(
                        f"Download exceeded expected size ({expected_bytes} bytes); aborting."
                    )
        verify_file(tmp, expected_bytes, expected_sha256, dest.name)
        os.replace(tmp, dest)
    except Exception:
        if tmp.exists():
            tmp.unlink()
        raise


def verify_exporter_repo(repo_dir: Path) -> Path:
    script = repo_dir / EXPORTER_SCRIPT_REL
    if not script.is_file():
        raise FileNotFoundError(
            f"Upstream exporter script not found at {script}. "
            f"Pass --exporter-repo pointing to typhoon-asr-inference@{EXPORTER_REVISION}."
        )
    if (repo_dir / ".git").exists():
        rev = subprocess.check_output(
            ["git", "-C", str(repo_dir), "rev-parse", "HEAD"], text=True
        ).strip()
        if rev != EXPORTER_REVISION:
            raise ValueError(
                f"Exporter repo is at {rev}, expected pinned revision {EXPORTER_REVISION}."
            )
    _, actual_sha = sha256_file(script)
    if actual_sha != EXPORTER_SCRIPT_SHA256:
        raise ValueError(
            f"Exporter script SHA-256 mismatch: expected {EXPORTER_SCRIPT_SHA256}, got {actual_sha}"
        )
    return script


def ensure_exporter_repo(
    exporter_repo: Optional[Path],
    work_dir: Path,
    allow_download: bool,
    accept_terms: bool,
) -> Path:
    if exporter_repo is not None:
        verify_exporter_repo(exporter_repo)
        return exporter_repo

    # Auto-discover standard repo-relative checkout if present locally.
    repo_root = Path(__file__).resolve().parent.parent
    candidate = repo_root / "artifacts" / "src" / "typhoon-asr-inference"
    if (candidate / EXPORTER_SCRIPT_REL).is_file():
        verify_exporter_repo(candidate)
        return candidate

    cloned = work_dir / "typhoon-asr-inference"
    if (cloned / EXPORTER_SCRIPT_REL).is_file():
        verify_exporter_repo(cloned)
        return cloned

    if not allow_download:
        raise FileNotFoundError(
            "Pinned upstream exporter checkout not found locally.\n"
            f"Clone {EXPORTER_REPO_URL} at commit {EXPORTER_REVISION} and pass --exporter-repo <path>,\n"
            "or pass --download to clone the pinned exporter explicitly."
        )

    if not accept_terms:
        if not sys.stdin.isatty():
            raise RuntimeError(
                "Refusing to clone upstream exporter non-interactively without --accept-upstream-terms."
            )
        print(f"\nClone pinned Apache-2.0 exporter {EXPORTER_REPO_URL}@{EXPORTER_REVISION}?")
        if input("Type YES to clone: ").strip() != "YES":
            raise RuntimeError("Exporter clone cancelled by user.")

    cloned.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(["git", "init", "-q", str(cloned)], check=True)
    subprocess.run(["git", "-C", str(cloned), "remote", "add", "origin", EXPORTER_REPO_URL], check=True)
    subprocess.run(
        ["git", "-C", str(cloned), "fetch", "--depth", "1", "origin", EXPORTER_REVISION],
        check=True,
    )
    subprocess.run(["git", "-C", str(cloned), "checkout", "-q", "--detach", EXPORTER_REVISION], check=True)
    verify_exporter_repo(cloned)
    return cloned


def write_notices_and_manifest(
    bundle_dir: Path,
    import_dir: Path,
    spec: ModelSpec,
    include_verifiers: bool,
) -> None:
    repo_root = Path(__file__).resolve().parent.parent
    license_src = repo_root / "licenses" / "MODELS-CC-BY-SA-4.0.txt"
    license_dst = bundle_dir / "LICENSE-CC-BY-SA-4.0.txt"
    if license_src.is_file():
        shutil.copyfile(license_src, license_dst)
    else:
        license_dst.write_text(
            "Creative Commons Attribution-ShareAlike 4.0 International (CC BY-SA 4.0)\n"
            f"Full legal text: {CC_BY_SA_URL}legalcode\n",
            encoding="utf-8",
        )

    citation_line = f"Citation: {spec.citation}\n" if spec.citation else ""
    verifier_note = ""
    if include_verifiers:
        verifier_note = (
            "\nOptional acoustic keyword verifiers (kws_verifier.json, kws_verifier_stage1.json):\n"
            f"Extracted locally from pongib/typhoon-asr-inference@{EXPORTER_REVISION} (Apache-2.0 repo;\n"
            "upstream docs note the trees were fitted on wayu-ai/thai-contextasr-bench, whose data is CC-BY-NC-4.0).\n"
        )

    attribution = (
        f"{spec.display_name} — Locally Prepared Offline Export for ThaiBridge\n\n"
        f"Attribution: {spec.attribution_authors}\n"
        f"Pinned upstream model: {spec.tree_url}\n"
        f"Upstream checkpoint: {spec.checkpoint_name} "
        f"({spec.checkpoint_bytes:,} bytes, SHA-256 {spec.checkpoint_sha256})\n"
        f"{citation_line}"
        f"Weights license: CC BY-SA 4.0 ({CC_BY_SA_URL})\n"
        f"Publisher terms referenced on upstream model card: {OPENTYPHOON_TAC_URL}\n\n"
        "Format conversion notice:\n"
        "The official upstream NeMo checkpoint was converted locally on this machine to\n"
        f"f32 Safetensors and JSON using engine/tools/export_weights.py from\n"
        f"typhoon-asr-inference@{EXPORTER_REVISION} without retraining or fine-tuning.\n"
        "Any redistribution of converted weights must follow CC BY-SA 4.0 and upstream terms.\n"
        f"{verifier_note}"
    )
    (bundle_dir / "ATTRIBUTION.txt").write_text(attribution, encoding="utf-8")

    install = (
        f"ThaiBridge BYOM Import Instructions — {spec.display_name}\n\n"
        f"1. Keep ATTRIBUTION.txt, LICENSE-CC-BY-SA-4.0.txt, INSTALL.txt, and SHA256SUMS.txt\n"
        f"   outside the `{spec.import_dirname}/` import folder.\n"
        f"2. Verify checksums from this folder:\n"
        f"   shasum -a 256 -c SHA256SUMS.txt\n"
        f"3. macOS: Open ThaiBridge -> Models -> Import {'model' if spec.key == 'batch' else 'streaming'} folder...\n"
        f"   and select `{spec.import_dirname}/`.\n"
        f"4. Android: Copy `{spec.import_dirname}/` to local phone storage, open ThaiBridge ->\n"
        f"   {'Settings -> Import model files -> Import Edge' if spec.key == 'batch' else 'Quick Conversation -> Import streaming pack'},\n"
        f"   and select `{spec.import_dirname}/`.\n"
    )
    (bundle_dir / "INSTALL.txt").write_text(install, encoding="utf-8")

    manifest_lines = []
    for name in sorted(spec.expected_files.keys()):
        _, digest = sha256_file(import_dir / name)
        manifest_lines.append(f"{digest}  {spec.import_dirname}/{name}")
    if include_verifiers:
        for name in sorted(OPTIONAL_KEYWORD_VERIFIERS.keys()):
            _, digest = sha256_file(import_dir / name)
            manifest_lines.append(f"{digest}  {spec.import_dirname}/{name}")
    for doc_name in ("LICENSE-CC-BY-SA-4.0.txt", "ATTRIBUTION.txt", "INSTALL.txt"):
        _, digest = sha256_file(bundle_dir / doc_name)
        manifest_lines.append(f"{digest}  {doc_name}")
    (bundle_dir / "SHA256SUMS.txt").write_text("\n".join(manifest_lines) + "\n", encoding="utf-8")


def prepare_one(
    spec: ModelSpec,
    output_root: Path,
    local_checkpoint: Optional[Path],
    exporter_repo: Optional[Path],
    python_exe: str,
    allow_download: bool,
    accept_terms: bool,
    with_keyword_verifiers: bool,
) -> Path:
    bundle_dir = output_root / spec.model_id
    import_dir = bundle_dir / spec.import_dirname
    checkpoint_cache = output_root / "_checkpoints" / spec.checkpoint_name

    # 1. Resolve and verify upstream .nemo checkpoint (never download silently).
    if local_checkpoint is not None:
        ckpt_path = local_checkpoint.expanduser().resolve()
        verify_file(ckpt_path, spec.checkpoint_bytes, spec.checkpoint_sha256, spec.checkpoint_name)
    elif checkpoint_cache.is_file():
        ckpt_path = checkpoint_cache
        verify_file(ckpt_path, spec.checkpoint_bytes, spec.checkpoint_sha256, spec.checkpoint_name)
    elif allow_download:
        confirm_download(spec, accept_terms=accept_terms)
        download_pinned_file(
            spec.checkpoint_url, checkpoint_cache, spec.checkpoint_bytes, spec.checkpoint_sha256
        )
        ckpt_path = checkpoint_cache
    else:
        raise FileNotFoundError(
            f"No local checkpoint provided for {spec.display_name}.\n"
            f"Either download {spec.checkpoint_url} manually and pass --local-checkpoint <path>,\n"
            f"or re-run with --download to fetch it explicitly after confirming upstream terms."
        )

    # 2. Ensure pinned upstream exporter repo (reuses engine/tools/export_weights.py).
    repo_dir = ensure_exporter_repo(
        exporter_repo=exporter_repo,
        work_dir=output_root / "_exporter",
        allow_download=allow_download,
        accept_terms=accept_terms,
    )
    export_script = verify_exporter_repo(repo_dir)

    # 3. Run upstream exporter into a clean temporary staging folder, then verify exact output.
    bundle_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=f".staging-{spec.key}-", dir=str(bundle_dir)) as tmp:
        staged = Path(tmp) / spec.import_dirname
        staged.mkdir(parents=True, exist_ok=True)

        # For streaming, pre-seed the pinned config.json so export_weights.py retains pinned global_stats.
        if spec.seed_config_rel is not None:
            seed_src = repo_dir / spec.seed_config_rel
            exp_bytes, exp_sha = spec.expected_files["config.json"]
            verify_file(seed_src, exp_bytes, exp_sha, str(spec.seed_config_rel))
            shutil.copyfile(seed_src, staged / "config.json")

        cmd = [python_exe, str(export_script), str(ckpt_path), str(staged)]
        print(f"Running pinned upstream exporter: {' '.join(cmd)}")
        proc = subprocess.run(cmd, capture_output=True, text=True)
        if proc.returncode != 0:
            raise RuntimeError(
                f"Upstream export_weights.py failed (exit {proc.returncode}).\n"
                "Ensure your Python environment has torch, numpy, safetensors, sentencepiece, and pyyaml\n"
                "(verified exporter versions: PyTorch 2.8.0, NumPy 2.2.6, Safetensors 0.6.2, "
                "SentencePiece 0.2.1, PyYAML 6.0.3).\n"
                f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}"
            )

        # Verify all 4 converted files against accepted manifest.
        verify_exported_dir(staged, spec)

        # Optionally include acoustic keyword verifiers for batch Edge if explicitly requested.
        include_verifiers = bool(with_keyword_verifiers and spec.key == "batch")
        if include_verifiers:
            verifier_src_dir = repo_dir / "models" / "typhoon-asr-edge"
            for vname, (vbytes, vsha) in sorted(OPTIONAL_KEYWORD_VERIFIERS.items()):
                vsrc = verifier_src_dir / vname
                verify_file(vsrc, vbytes, vsha, f"optional verifier {vname}")
                shutil.copyfile(vsrc, staged / vname)

        if import_dir.exists():
            shutil.rmtree(import_dir)
        shutil.move(str(staged), str(import_dir))

    write_notices_and_manifest(bundle_dir, import_dir, spec, include_verifiers=include_verifiers)
    print(f"SUCCESS: Verified {spec.display_name} at {import_dir}")
    print(f"Notices and SHA256SUMS.txt written to {bundle_dir}")
    return import_dir


def print_manifest_json() -> None:
    payload = {
        "exporter": {
            "repo": EXPORTER_REPO_URL,
            "revision": EXPORTER_REVISION,
            "script": str(EXPORTER_SCRIPT_REL),
            "script_sha256": EXPORTER_SCRIPT_SHA256,
        },
        "models": {
            key: {
                "id": spec.model_id,
                "import_dirname": spec.import_dirname,
                "upstream_url": spec.checkpoint_url,
                "upstream_revision": spec.upstream_revision,
                "checkpoint_bytes": spec.checkpoint_bytes,
                "checkpoint_sha256": spec.checkpoint_sha256,
                "weights_license": "CC-BY-SA-4.0",
                "publisher_terms": OPENTYPHOON_TAC_URL,
                "expected_files": {
                    fname: {"bytes": fbytes, "sha256": fsha}
                    for fname, (fbytes, fsha) in spec.expected_files.items()
                },
            }
            for key, spec in MODELS.items()
        },
    }
    print(json.dumps(payload, indent=2))


def main(argv: Optional[list[str]] = None) -> int:
    parser = argparse.ArgumentParser(
        description="Prepare verified local Typhoon ASR Edge models for ThaiBridge (BYOM)."
    )
    parser.add_argument(
        "target",
        choices=["batch", "streaming", "all", "manifest"],
        help="Model to prepare ('batch', 'streaming', 'all') or 'manifest' to print pinned hashes.",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("./thaibridge-models"),
        help="Output directory for prepared model bundles (default: ./thaibridge-models).",
    )
    parser.add_argument(
        "--local-checkpoint",
        type=Path,
        default=None,
        help="Path to an already downloaded official .nemo checkpoint (for 'batch' or 'streaming').",
    )
    parser.add_argument(
        "--exporter-repo",
        type=Path,
        default=None,
        help=f"Path to local typhoon-asr-inference checkout at commit {EXPORTER_REVISION}.",
    )
    parser.add_argument(
        "--python",
        default=sys.executable,
        help="Python executable with torch/numpy/safetensors/sentencepiece/pyyaml for export_weights.py.",
    )
    parser.add_argument(
        "--verify-only",
        type=Path,
        default=None,
        help="Verify an already exported model folder against ThaiBridge's accepted manifest (offline).",
    )
    parser.add_argument(
        "--download",
        action="store_true",
        help="Explicitly allow downloading pinned official upstream sources after confirmation.",
    )
    parser.add_argument(
        "--accept-upstream-terms",
        action="store_true",
        help="Non-interactive confirmation that you reviewed CC BY-SA 4.0 and opentyphoon.ai/tac.",
    )
    parser.add_argument(
        "--with-keyword-verifiers",
        action="store_true",
        help="(Batch only) Also copy verified kws_verifier*.json from the pinned exporter repo into edge-export/.",
    )
    args = parser.parse_args(argv)

    if args.target == "manifest":
        print_manifest_json()
        return 0

    if args.verify_only is not None:
        if args.target == "all":
            parser.error("--verify-only requires 'batch' or 'streaming', not 'all'.")
        spec = MODELS[args.target]
        verify_exported_dir(args.verify_only.expanduser().resolve(), spec)
        print(f"OK: {args.verify_only} matches the verified {spec.display_name} manifest.")
        return 0

    if args.target == "all" and args.local_checkpoint is not None:
        parser.error("--local-checkpoint can only be used with 'batch' or 'streaming', not 'all'.")

    targets = ["batch", "streaming"] if args.target == "all" else [args.target]
    output_root = args.output.expanduser().resolve()
    for key in targets:
        prepare_one(
            spec=MODELS[key],
            output_root=output_root,
            local_checkpoint=args.local_checkpoint,
            exporter_repo=args.exporter_repo,
            python_exe=args.python,
            allow_download=args.download,
            accept_terms=args.accept_upstream_terms,
            with_keyword_verifiers=args.with_keyword_verifiers,
        )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
