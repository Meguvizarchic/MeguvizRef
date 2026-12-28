# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Freeze once, then run old compiled Java/Kotlin clients against newly built jars."""
import argparse
import json
import os
import re
import shutil
import subprocess
from build_gate import ROOT, save, sha, published_artifact


def main():
    p = argparse.ArgumentParser()
    p.add_argument("command", choices=("freeze", "verify"))
    p.add_argument("--version", required=True)
    args = p.parse_args()
    target = ROOT / "verification/compatibility-clients"
    if args.command == "freeze":
        if (target / "manifest.json").exists(): raise ValueError("Existing frozen clients must be reviewed, not replaced")
        target.mkdir(parents=True, exist_ok=True)
        subprocess.run(["jar", "--create", "--file", str(target / "java-client.jar"), "-C", str(ROOT / "samples/jvm-consumer/build/classes/java/main"), "."], check=True, timeout=120, encoding="utf-8", errors="replace")
        kotlin = list((ROOT / "samples/kotlin-consumer/build/libs").glob("*.jar"))
        if len(kotlin) != 1: raise ValueError("Exactly one Kotlin client jar required")
        shutil.copy2(kotlin[0], target / "kotlin-client.jar")
        for module in ("core", "diagnostics"):
            output = ROOT / f"verification/api-baseline/ref-{module}.txt"
            output.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(ROOT / f"build/api/ref-{module}.txt", output)
        save("verification/compatibility-clients/manifest.json", {"version": args.version, "java_client_sha256": sha(target / "java-client.jar"), "kotlin_client_sha256": sha(target / "kotlin-client.jar"), "api_major": 0, "spi_major": 1, "persistent_schema_major": 1, "generated_abi": "not_applicable_no_generator"})
    manifest = json.loads((target / "manifest.json").read_text(encoding="utf-8"))
    for kind in ("java", "kotlin"):
        if sha(target / f"{kind}-client.jar") != manifest[f"{kind}_client_sha256"]: raise ValueError("Frozen client modified")
    core = published_artifact("core", args.version)
    extra = [
        x.strip()
        for x in (ROOT / "samples/kotlin-consumer/build/runtime-classpath.txt").read_text(encoding="utf-8").split(os.pathsep)
        if x.strip() and "meguviz-ref-core" not in x
    ]
    env = {k: v for k, v in os.environ.items() if k not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
    directory = ROOT / "build/abi-run"
    directory.mkdir(parents=True, exist_ok=True)
    logs = []
    total_tests = 0
    for kind, main_class in (("java", "example.Consumer"), ("kotlin", "example.KotlinConsumerKt")):
        cp = os.pathsep.join([str(target / f"{kind}-client.jar"), str(core), *extra])
        command = ["java", "-cp", cp, main_class]
        if kind == "java": command.append(str(directory / "old-java.json"))
        run = subprocess.run(command, cwd=directory, env=env, text=True, encoding="utf-8", errors="replace", capture_output=True, timeout=120)
        logs.append({"client": kind, "exit_code": run.returncode, "stdout": run.stdout, "stderr": run.stderr})
        if run.returncode: raise ValueError(f"Old client failed: {run.stdout} {run.stderr}")
        matches = re.findall(r"TESTS=(\d+)", run.stdout)
        if len(matches) != 1 or int(matches[0]) <= 0:
            raise ValueError(f"Expected exactly one positive TESTS=<n> match from {kind} client; got {matches!r}")
        total_tests += int(matches[0])
    save("verification/compatibility-clients/receipt.json", {"status": "passed", "tests": total_tests, "artifact_sha256": sha(core), "clients": manifest, "runs": logs})
    print(f"OLD COMPILED CLIENTS PASSED tests={total_tests}")


if __name__ == "__main__": main()
