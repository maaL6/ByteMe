#!/usr/bin/env python3
"""Assemble the self-contained ByteMe Kaggle benchmark dataset.

Produces:
- kaggle/dataset/application-phase1.jar (built cleanly from tag p1-frozen-for-phase2 in a temp dir)
- kaggle/dataset/application-phase2.jar (built cleanly from current working tree)
- kaggle/dataset/schema.sql
- kaggle/dataset/seed.sql
- kaggle/dataset/reset-db.sql
- kaggle/dataset/benchmarks/*.js
- kaggle/dataset/dataset_build_info.json
- kaggle/dataset/SHA256SUMS.txt
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import io
import json
import os
import shutil
import subprocess
import tarfile
import tempfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
DATASET_DIR = REPO_ROOT / "kaggle" / "dataset"
PHASE1_REF = "p1-frozen-for-phase2"


def git_output(*args: str) -> str:
    return subprocess.check_output(["git", "-C", str(REPO_ROOT), *args], text=True, encoding="utf-8").strip()


def maven_command(project_dir: Path, *goals: str) -> tuple[list[str], dict[str, str]]:
    env = os.environ.copy()
    env["MAVEN_BASEDIR"] = "."
    if not env.get("JAVA_HOME"):
        default_jdk = Path(r"C:\Program Files\Java\jdk-21.0.10")
        if default_jdk.is_dir():
            env["JAVA_HOME"] = str(default_jdk)
    wrapper = project_dir / ("mvnw.cmd" if os.name == "nt" else "mvnw")
    if os.name != "nt":
        wrapper.chmod(wrapper.stat().st_mode | 0o111)
    cmd = [str(wrapper), "-B", *goals]
    return cmd, env


def build_phase2_jar(skip_build: bool) -> Path:
    jar_path = REPO_ROOT / "target" / "application.jar"
    if skip_build and jar_path.is_file():
        return jar_path
    cmd, env = maven_command(REPO_ROOT, "clean", "-DskipTests", "package")
    subprocess.run(cmd, cwd=REPO_ROOT, env=env, check=True)
    if not jar_path.is_file():
        raise FileNotFoundError(f"Expected Phase 2 JAR missing: {jar_path}")
    return jar_path


def build_phase1_jar(dest_jar: Path) -> None:
    archive_bytes = subprocess.check_output(
        ["git", "-C", str(REPO_ROOT), "archive", "--format=tar", PHASE1_REF],
    )
    with tempfile.TemporaryDirectory(prefix="byteme-p1-build-") as tmp:
        tmp_dir = Path(tmp)
        with tarfile.open(fileobj=io.BytesIO(archive_bytes), mode="r:") as tar:
            tar.extractall(tmp_dir, filter="data")
        cmd, env = maven_command(tmp_dir, "clean", "-DskipTests", "package")
        subprocess.run(cmd, cwd=tmp_dir, env=env, check=True)
        built_jar = tmp_dir / "target" / "application.jar"
        if not built_jar.is_file():
            raise FileNotFoundError(f"Expected Phase 1 JAR missing: {built_jar}")
        shutil.copy2(built_jar, dest_jar)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description="Prepare ByteMe Kaggle dataset artifacts.")
    parser.add_argument("--skip-p2-build", action="store_true", help="Reuse existing target/application.jar if present.")
    parser.add_argument("--skip-p1-build", action="store_true", help="Skip building Phase 1 JAR if already present.")
    args = parser.parse_args()

    DATASET_DIR.mkdir(parents=True, exist_ok=True)
    legacy_dup_jar = DATASET_DIR / "application.jar"
    if legacy_dup_jar.is_file():
        legacy_dup_jar.unlink()

    bench_dest = DATASET_DIR / "benchmarks"
    bench_dest.mkdir(parents=True, exist_ok=True)

    p2_jar = build_phase2_jar(args.skip_p2_build)
    p2_dest = DATASET_DIR / "application-phase2.jar"
    shutil.copy2(p2_jar, p2_dest)

    p1_dest = DATASET_DIR / "application-phase1.jar"
    if not (args.skip_p1_build and p1_dest.is_file()):
        build_phase1_jar(p1_dest)

    shutil.copy2(REPO_ROOT / "src" / "main" / "resources" / "db" / "schema.sql", DATASET_DIR / "schema.sql")
    shutil.copy2(REPO_ROOT / "src" / "main" / "resources" / "db" / "seed.sql", DATASET_DIR / "seed.sql")
    shutil.copy2(REPO_ROOT / "scripts" / "reset-db.sql", DATASET_DIR / "reset-db.sql")

    for existing_js in bench_dest.glob("*.js"):
        existing_js.unlink()
    for js_file in sorted((REPO_ROOT / "kaggle" / "script" / "benchmarks").glob("*.js")):
        shutil.copy2(js_file, bench_dest / js_file.name)

    app_dirty = git_output("status", "--porcelain", "--", "src/main", "pom.xml").splitlines()
    bench_dirty = git_output("status", "--porcelain", "--", "kaggle/script/benchmarks", "scripts/reset-db.sql").splitlines()
    java_cmd_env = maven_command(REPO_ROOT)[1]
    java_ver_proc = subprocess.run(
        [str(Path(java_cmd_env["JAVA_HOME"]) / "bin" / "java") if java_cmd_env.get("JAVA_HOME") else "java", "-version"],
        capture_output=True,
        text=True,
        encoding="utf-8",
    )
    build_info = {
        "build_timestamp_utc": datetime.now(timezone.utc).isoformat(),
        "phase1_ref": PHASE1_REF,
        "phase1_commit": git_output("rev-parse", f"{PHASE1_REF}^{{commit}}"),
        "phase2_branch": git_output("rev-parse", "--abbrev-ref", "HEAD"),
        "phase2_head_commit": git_output("rev-parse", "HEAD"),
        "phase2_app_source_commit": git_output("log", "-n", "1", "--format=%H", "--", "src/main", "pom.xml"),
        "phase2_app_source_dirty": bool(app_dirty),
        "benchmark_scripts_dirty": bench_dirty,
        "build_java_version": (java_ver_proc.stderr or java_ver_proc.stdout).strip().splitlines(),
        "sha256": {
            "application-phase1.jar": sha256_file(p1_dest),
            "application-phase2.jar": sha256_file(p2_dest),
        },
    }
    (DATASET_DIR / "dataset_build_info.json").write_text(json.dumps(build_info, indent=2) + "\n", encoding="utf-8")

    checksum_lines = []
    for path in sorted(DATASET_DIR.rglob("*")):
        if path.is_file() and path.name not in {"SHA256SUMS.txt", "dataset-metadata.json"}:
            rel = path.relative_to(DATASET_DIR).as_posix()
            checksum_lines.append(f"{sha256_file(path)}  {rel}")
    (DATASET_DIR / "SHA256SUMS.txt").write_text("\n".join(checksum_lines) + "\n", encoding="utf-8")

    print("Prepared Kaggle dataset in:", DATASET_DIR)
    for line in checksum_lines:
        print(" ", line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
