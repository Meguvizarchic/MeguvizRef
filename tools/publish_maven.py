# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Append an immutable release to the public Maven branch using Actions credentials."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]

def run(*args, cwd=ROOT, check=True):
    result = subprocess.run(
        args, cwd=cwd, check=False, text=True,
        encoding="utf-8", errors="replace", capture_output=True, timeout=120,
    )
    if check and result.returncode != 0:
        raise RuntimeError(
            f"Command failed ({result.returncode}): {' '.join(args)}\n"
            f"STDOUT:\n{result.stdout}\nSTDERR:\n{result.stderr}"
        )
    return result

def _remove_tree(path):
    def on_error(func, target_path, _exc):
        os.chmod(target_path, os.stat(target_path).st_mode | stat.S_IWRITE)
        func(target_path)

    if sys.version_info >= (3, 12):
        shutil.rmtree(path, onexc=on_error)
    else:
        shutil.rmtree(path, onerror=on_error)

def publish(version):
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError(f"Invalid release version: {version!r}")
    target = ROOT / ".publish-maven"
    if target.exists():
        raise ValueError("Refuse to reuse a Maven publish directory")
    target.mkdir()
    repo = os.environ.get("GITHUB_REPOSITORY", "Meguvizarchic/MeguvizRef").strip() or "Meguvizarchic/MeguvizRef"
    try:
        run("git", "init", "-b", "maven", cwd=target)
        run("git", "remote", "add", "origin", f"https://github.com/{repo}.git", cwd=target)
        exists = run("git", "ls-remote", "--exit-code", "origin", "refs/heads/maven", cwd=target, check=False)
        if exists.returncode not in (0, 2):
            raise ValueError("Could not inspect existing Maven branch")
        if exists.returncode == 0:
            run("git", "fetch", "--depth=1", "origin", "maven", cwd=target)
            run("git", "checkout", "-B", "maven", "FETCH_HEAD", cwd=target)
        expected_entries = {
            f"io/github/jichuo1/meguviz/meguviz-ref-{module}/{version}/meguviz-ref-{module}-{version}{suffix}"
            for module in ("core", "diagnostics", "android")
            for suffix in (f".{'aar' if module == 'android' else 'jar'}", "-sources.jar", ".pom", ".module")
        }
        target_resolved = target.resolve()
        with zipfile.ZipFile(ROOT / "build/release" / f"meguviz-ref-{version}-maven.zip") as archive:
            infos = archive.infolist()
            seen = set()
            for item in infos:
                name = item.filename
                mode = item.external_attr >> 16
                if (
                    item.is_dir()
                    or "\\" in name
                    or name.startswith("/")
                    or ":" in name
                    or ".." in name.split("/")
                    or stat.S_ISLNK(mode)
                    or (stat.S_IFMT(mode) != 0 and not stat.S_ISREG(mode))
                ):
                    raise ValueError(f"Invalid release archive entry: {name}")
                if name in seen:
                    raise ValueError(f"Duplicate release archive entry: {name}")
                if name not in expected_entries:
                    raise ValueError(f"Unexpected release archive entry: {name}")
                path = target / name
                if not path.resolve().is_relative_to(target_resolved):
                    raise ValueError(f"Invalid release archive entry: {name}")
                seen.add(name)
            if seen != expected_entries:
                missing = sorted(expected_entries - seen)
                raise ValueError(f"Missing release archive entries: {missing}")
            for item in infos:
                path = target / item.filename
                content = archive.read(item)
                if path.exists() and path.read_bytes() != content:
                    raise ValueError(f"Refuse to overwrite published version: {item.filename}")
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(content)
                for algorithm in ("sha256", "sha512"):
                    path.with_name(path.name + "." + algorithm).write_text(
                        hashlib.new(algorithm, content).hexdigest() + "\n",
                        encoding="utf-8",
                    )
        (target / "README.md").write_text(
            f"# MeguvizRef Maven repository\n\nRepository URL: https://raw.githubusercontent.com/{repo}/maven/\n\nGroup: io.github.jichuo1.meguviz\n\nReleases are immutable. Source and release notes: https://github.com/{repo}\n",
            encoding="utf-8",
        )
        run("git", "config", "user.name", "github-actions[bot]", cwd=target)
        run("git", "config", "user.email", "41898282+github-actions[bot]@users.noreply.github.com", cwd=target)
        run("git", "add", "--", "io", "README.md", cwd=target)
        if run("git", "diff", "--cached", "--quiet", cwd=target, check=False).returncode:
            run("git", "commit", "-m", f"chore(maven): publish {version}", cwd=target)
            run("git", "push", "origin", "maven", cwd=target)
    finally:
        if target.exists():
            _remove_tree(target)
    print(f"Public Maven repository contains immutable {version}")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True)
    publish(parser.parse_args().version)
