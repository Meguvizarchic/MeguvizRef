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
from pathlib import Path
import re
import shutil
import subprocess
import urllib.parse
from build_gate import ABI_TEST_COUNTS, ROOT, save, sha, published_artifact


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
    manifest12 = json.loads((target / "manifest-1.2.json").read_text(encoding="utf-8"))
    for kind in ("java", "kotlin"):
        if sha(target / f"{kind}-client-1.2.jar") != manifest12[f"{kind}_client_sha256"]: raise ValueError("Frozen 1.2 client modified")
    core = published_artifact("core", args.version)
    core_sha = sha(core)
    diagnostics = published_artifact("diagnostics", args.version)
    extra = []
    for raw_entry in (ROOT / "samples/kotlin-consumer/build/runtime-classpath.txt").read_text(encoding="utf-8").split(os.pathsep):
        entry = raw_entry.strip()
        if not entry:
            continue
        p = Path(entry)
        if p.name.startswith("meguviz-ref-"):
            continue
        if not p.is_file():
            raise ValueError(f"Missing Kotlin runtime dependency on classpath: {entry}")
        extra.append(str(p))
    env = {k: v for k, v in os.environ.items() if k not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}
    directory = ROOT / "build/abi-run"
    directory.mkdir(parents=True, exist_ok=True)
    old_java_json = directory / "old-java.json"
    if old_java_json.exists():
        old_java_json.unlink()
    logs = []
    total_tests = 0
    runs = (
        ("java-0.1", target / "java-client.jar", "example.Consumer", [str(core)], [str(old_java_json)]),
        ("kotlin-0.1", target / "kotlin-client.jar", "example.KotlinConsumerKt", [str(core), *extra], []),
        ("java-1.2", target / "java-client-1.2.jar", "compat12.JavaClient12", [str(core), str(diagnostics)], []),
        ("kotlin-1.2", target / "kotlin-client-1.2.jar", "example.KotlinConsumerKt", [str(core), *extra], []),
    )
    for label, client_jar, main_class, libs, cli_args in runs:
        cp = os.pathsep.join([str(client_jar), *libs])
        command = ["java", f"-Djava.io.tmpdir={directory}", "-cp", cp, main_class, *cli_args]
        run = subprocess.run(command, cwd=directory, env=env, text=True, encoding="utf-8", errors="replace", capture_output=True, timeout=120)
        logs.append({"client": label, "exit_code": run.returncode, "stdout": run.stdout, "stderr": run.stderr})
        if run.returncode: raise ValueError(f"Old client {label} failed: {run.stdout} {run.stderr}")
        matches = re.findall(r"TESTS=(\d+)", run.stdout)
        if len(matches) != 1 or int(matches[0]) != ABI_TEST_COUNTS[label]:
            raise ValueError(f"Expected TESTS={ABI_TEST_COUNTS[label]} from {label}; got {matches!r}")
        total_tests += int(matches[0])
    if not old_java_json.is_file():
        raise ValueError("Frozen java-0.1 client did not write old-java.json")
    old_java_record = json.loads(old_java_json.read_text(encoding="utf-8"))
    parsed_origin = urllib.parse.urlparse(old_java_record.get("origin", ""))
    origin_raw = urllib.parse.unquote(parsed_origin.path)
    origin_path = Path(origin_raw.lstrip("/") if os.name == "nt" else origin_raw)
    if not origin_path.is_file() or sha(origin_path) != core_sha:
        raise ValueError(f"Frozen java-0.1 client resolved unexpected core artifact: {old_java_record.get('origin')!r}")
    save("verification/compatibility-clients/receipt.json", {
        "status": "passed",
        "tests": total_tests,
        "artifact_sha256": core_sha,
        "diagnostics_artifact_sha256": sha(diagnostics),
        "clients": manifest,
        "clients_1_2": manifest12,
        "runs": logs,
    })
    print(f"OLD COMPILED CLIENTS PASSED tests={total_tests}")


if __name__ == "__main__": main()
