# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Compile a public-loader fixture to DEX using the configured SDK's D8 CLI."""
import os
from pathlib import Path
import re
import shutil
import subprocess
from build_gate import ROOT, save, sha

sdk = (os.environ.get("ANDROID_HOME") or "").strip() or (os.environ.get("ANDROID_SDK_ROOT") or "").strip()
if not sdk:
    match = re.search(r"^sdk.dir=(.+)$", (ROOT / "local.properties").read_text(encoding="utf-8"), re.M)
    if match: sdk = match[1].strip().replace("\\:", ":").replace("\\\\", "\\")
if not sdk: raise ValueError("SDK required for DEX fixture")
sdk = Path(sdk)
platforms = [path for path in (sdk / "platforms").glob("android-37*") if (path / "android.jar").exists()]
if not platforms: raise ValueError("Android37 platform missing")
preferred = sdk / "platforms/android-37.2"
platform = (preferred if preferred in platforms else sorted(platforms)[-1]) / "android.jar"
source = ROOT / "samples/android-consumer/fixture-src/fixture/SameName.java"
classes = ROOT / "samples/android-consumer/build/dex-fixture-classes"
output = ROOT / "samples/android-consumer/build/generated/dex-assets"
for directory in (classes, output):
    if directory.exists():
        shutil.rmtree(directory)
    directory.mkdir(parents=True, exist_ok=True)
env = {k: v for k, v in os.environ.items() if k not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
compile_cmd = ["javac", "--release", "17", "-encoding", "UTF-8", "-d", str(classes), str(source)]
subprocess.run(compile_cmd, env=env, check=True, timeout=120)
class_files = sorted(str(p) for p in classes.rglob("*.class"))
if not class_files:
    raise ValueError(f"No compiled class files found in {classes}")
d8_cmd = ["java", "-cp", str(sdk / "build-tools/37.0.0/lib/d8.jar"), "com.android.tools.r8.D8", "--min-api", "27", "--lib", str(platform), "--output", str(output), *class_files]
subprocess.run(d8_cmd, env=env, check=True, timeout=120)
commands = [compile_cmd, d8_cmd]
save("samples/android-consumer/build/dex-fixture.json", {"status": "compiled", "source_sha256": sha(source), "dex_sha256": sha(output / "classes.dex"), "commands": commands, "runtime": "not_run_until_device"})
