# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Fail-closed host/release checks; receipts bind current inputs and local artifacts."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import urllib.parse
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]
REQUIRED_ROOT_FILES = (
    "build.gradle.kts", "settings.gradle.kts", "gradle.properties",
    "gradlew", "gradlew.bat", "LICENSE", "LICENSE-APACHENC", "NOTICE",
)
GATE_SCRIPTS = (
    "tools/build_abi.py", "tools/build_android_fixture.py", "tools/build_gate.py",
    "tools/mutation_check.py", "tools/package_release.py", "tools/publish_maven.py",
)
ABI_TEST_COUNTS = {"java-0.1": 3, "kotlin-0.1": 2, "java-1.2": 8, "kotlin-1.2": 2}


def clean_jvm_env():
    return {k: v for k, v in os.environ.items() if k not in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS")}


def sha(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def source_digest():
    paths = []
    for folder in ("ref-core", "ref-diagnostics", "ref-android", "samples", "benchmark-jvm", "stress-jvm", "gradle", "test-fixtures"):
        for path in (ROOT / folder).rglob("*"):
            if path.is_file() and not any(p in ("build", ".gradle", ".kotlin", "__pycache__") for p in path.relative_to(ROOT).parts):
                if path.suffix in (".java", ".kt", ".kts", ".py", ".toml", ".properties", ".pro", ".xml", ".jar", ".lockfile") or "META-INF" in path.parts:
                    paths.append(path)
    # Explicit gate inputs keep unrelated local maintenance scripts out of receipts.
    for name in REQUIRED_ROOT_FILES + GATE_SCRIPTS:
        candidate = ROOT / name
        if not candidate.is_file():
            raise ValueError(f"Missing required verification input: {name}")
        paths.append(candidate)
    paths += list(ROOT.glob("*.lockfile"))
    paths += list((ROOT / "verification/api-baseline").glob("*.txt"))
    for name in ("manifest.json", "java-client.jar", "kotlin-client.jar", "manifest-1.2.json", "java-client-1.2.jar", "kotlin-client-1.2.jar"):
        candidate = ROOT / "verification/compatibility-clients" / name
        if not candidate.is_file():
            raise ValueError(f"Missing frozen compatibility input: {name}")
        paths.append(candidate)
    digest = hashlib.sha256()
    # Path equality and ordering fold case on Windows. Use the original relative
    # components for both operations, preserving POSIX ordering and exact file bytes.
    inputs = {path.relative_to(ROOT).parts: path for path in paths}
    for parts in sorted(inputs):
        digest.update("/".join(parts).encode("utf-8"))
        digest.update(bytes.fromhex(sha(inputs[parts])))
    return digest.hexdigest()


def save(path, value):
    path = ROOT / path
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def verify_inputs_unchanged(version, expected=None):
    before = json.loads((ROOT / "build/verification-start.json").read_text(encoding="utf-8"))
    if before.get("version") != version or (expected is not None and before != expected):
        raise ValueError("Verification start record changed or belongs to a different version")
    if before["source_sha256"] != source_digest():
        raise ValueError("Source inputs changed during verification; rerun after writers finish")
    return before


def checked_suite(path):
    root = ET.parse(path).getroot()
    suites = [root] if root.tag == "testsuite" else list(root.iter("testsuite"))
    count = sum(int(s.get("tests", "0")) for s in suites)
    failures = sum(int(s.get(k, "0")) for s in suites for k in ("failures", "errors", "skipped"))
    actual_cases = len(list(root.iter("testcase")))
    failures += len(list(root.iter("failure"))) + len(list(root.iter("error"))) + len(list(root.iter("skipped")))
    if count <= 0 or count != actual_cases or failures:
        raise ValueError(f"Nonzero passing tests required: {path}; tests={count}, cases={actual_cases}, bad={failures}")
    return count


def published_artifact(module, version, suffix=".jar"):
    folder = ROOT / f"build/local-maven/io/github/jichuo1/meguviz/meguviz-ref-{module}/{version}"
    resolved = version
    if version.endswith("-SNAPSHOT"):
        metadata = ET.parse(folder / "maven-metadata.xml")
        extension = suffix.rsplit(".", 1)[-1]
        classifier = "sources" if suffix == "-sources.jar" else ""
        matches = [entry.findtext("value") for entry in metadata.findall(".//snapshotVersion")
                   if entry.findtext("extension") == extension and entry.findtext("classifier", "") == classifier]
        if len(matches) != 1: raise ValueError(f"Ambiguous snapshot metadata: {module} {suffix}")
        resolved = matches[0]
    return folder / f"meguviz-ref-{module}-{resolved}{suffix}"


def artifacts(version):
    base = ROOT / "build/local-maven/io/github/jichuo1/meguviz"
    result = {}
    for module in ("core", "diagnostics"):
        folder = base / f"meguviz-ref-{module}" / version
        for suffix in (".jar", "-sources.jar", ".pom", ".module"):
            path = published_artifact(module, version, suffix)
            if not path.is_file():
                raise ValueError(f"Missing current artifact {path}")
            result[path.relative_to(ROOT).as_posix()] = sha(path)
        pom_path = published_artifact(module, version, ".pom")
        if b"\r" in pom_path.read_bytes():
            raise ValueError(f"Expected LF line endings in generated Maven POM: {pom_path}")
        pom = ET.parse(pom_path)
        for dep in pom.findall("./{*}dependencies/{*}dependency"):
            group = dep.findtext("{*}groupId", "")
            artifact = dep.findtext("{*}artifactId", "")
            if (group, artifact) != ("io.github.jichuo1.meguviz", "meguviz-ref-core") or module == "core":
                raise ValueError(f"Unexpected production dependency {group}:{artifact}")
        jar = published_artifact(module, version)
        with zipfile.ZipFile(jar) as archive:
            classes = [n for n in archive.namelist() if n.endswith(".class")]
            if not classes:
                raise ValueError(f"Empty library {jar}")
            for name in classes:
                data = archive.read(name)
                if int.from_bytes(data[6:8], "big") > 61:
                    raise ValueError(f"Bytecode above Java17: {name}")
                for forbidden in (b"android/content/Context", b"com/highcapable/kavaref", b"org/lsposed", b"io/github/libxposed"):
                    if forbidden in data:
                        raise ValueError(f"Forbidden core/diagnostics reference: {name}")
    return result


def dump_jar_api(jar, module):
    with zipfile.ZipFile(jar) as archive:
        classes = sorted(n[:-6].replace("/", ".") for n in archive.namelist() if n.endswith(".class"))
    raw = subprocess.run(["javap", "-classpath", str(jar), "-public", *classes], env=clean_jvm_env(), capture_output=True, text=True, encoding="utf-8", check=True).stdout
    # Include public nested types and omit non-public implementation/anonymous classes.
    blocks = raw.replace("\r\n", "\n").split("Compiled from ")
    output = "".join("Compiled from " + block for block in blocks if any(line.startswith("public ") for line in block.splitlines()))
    target = ROOT / f"build/api/ref-{module}.txt"
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(output, encoding="utf-8", newline="\n")
    baseline = ROOT / f"verification/api-baseline/ref-{module}.txt"
    if not baseline.exists():
        raise RuntimeError(f"Missing frozen API baseline: {baseline}")
    if baseline.read_text(encoding="utf-8").replace("\r\n", "\n") != output:
        raise ValueError(f"API differs from frozen baseline: {module}; explicit review required")


def api_dump(version):
    for module in ("core", "diagnostics"):
        jar = ROOT / f"ref-{module}/build/libs/ref-{module}-{version}.jar"
        dump_jar_api(jar, module)


def api_dump_android(version):
    aar = ROOT / "ref-android/build/outputs/aar/ref-android-release.aar"
    if not aar.is_file():
        raise ValueError(f"Missing Android release AAR: {aar}")
    classes_jar = ROOT / "build/api/ref-android-classes.jar"
    classes_jar.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(aar) as archive:
        if "classes.jar" not in archive.namelist():
            raise ValueError(f"Android release AAR missing classes.jar: {aar}")
        classes_jar.write_bytes(archive.read("classes.jar"))
    with zipfile.ZipFile(classes_jar) as archive:
        class_entries = [n for n in archive.namelist() if n.endswith(".class")]
        if not class_entries:
            raise ValueError(f"Empty Android classes.jar: {aar}")
        for name in class_entries:
            data = archive.read(name)
            if int.from_bytes(data[6:8], "big") > 61:
                raise ValueError(f"Android bytecode above Java17: {name}")
    dump_jar_api(classes_jar, "android")


def check_origin(name, origin, expected_sha):
    path = urllib.parse.unquote(urllib.parse.urlparse(origin).path)
    path = Path(path.lstrip("/") if os.name == "nt" else path)
    if not path.is_file() or sha(path) != expected_sha:
        raise ValueError(f"{name} consumer resolved a different or stale Maven artifact")


def host(version):
    start = verify_inputs_unchanged(version)
    reports = [ROOT / f"ref-{m}/build/test-results/contracts/TEST-{m}.xml" for m in ("core", "diagnostics")]
    counts = {p.relative_to(ROOT).as_posix(): checked_suite(p) for p in reports}
    if list(counts.values()) != [237, 29]:
        raise ValueError(f"Contract inventory changed; review expected counts: {counts}")
    consumer_path = ROOT / "samples/jvm-consumer/build/consumer.json"
    consumer = json.loads(consumer_path.read_text(encoding="utf-8"))
    if consumer.get("tests") != 6 or consumer.get("java") != 17 or consumer.get("status") != "passed":
        raise ValueError("Independent Java17 consumer did not pass")
    kotlin_path = ROOT / "samples/kotlin-consumer/build/kotlin-consumer.json"
    kotlin = json.loads(kotlin_path.read_text(encoding="utf-8"))
    if kotlin.get("tests") != 10 or kotlin.get("java") != 17 or kotlin.get("status") != "passed":
        raise ValueError("Independent Kotlin consumer did not pass on Java17")
    expected_sha = sha(published_artifact("core", version))
    check_origin("Java", consumer["origin"], expected_sha)
    check_origin("Kotlin", kotlin["origin"], expected_sha)
    abi_receipt_path = ROOT / "verification/compatibility-clients/receipt.json"
    if not abi_receipt_path.is_file():
        raise ValueError(f"Missing ABI compatibility receipt: {abi_receipt_path}")
    abi_receipt = json.loads(abi_receipt_path.read_text(encoding="utf-8"))
    abi_tests = abi_receipt.get("tests")
    if abi_receipt.get("status") != "passed" or not isinstance(abi_tests, int) or isinstance(abi_tests, bool) or abi_tests <= 0:
        raise ValueError("ABI compatibility receipt did not record passing tests")
    if abi_receipt.get("artifact_sha256") != expected_sha:
        raise ValueError("ABI compatibility receipt references a different or stale Maven artifact")
    abi_manifest_path = ROOT / "verification/compatibility-clients/manifest.json"
    if not abi_manifest_path.is_file():
        raise ValueError(f"Missing ABI compatibility manifest: {abi_manifest_path}")
    abi_manifest = json.loads(abi_manifest_path.read_text(encoding="utf-8"))
    if abi_receipt.get("clients") != abi_manifest:
        raise ValueError("ABI compatibility receipt clients do not match manifest.json")
    abi_manifest_12_path = ROOT / "verification/compatibility-clients/manifest-1.2.json"
    if not abi_manifest_12_path.is_file():
        raise ValueError(f"Missing 1.2 ABI compatibility manifest: {abi_manifest_12_path}")
    abi_manifest_12 = json.loads(abi_manifest_12_path.read_text(encoding="utf-8"))
    if abi_receipt.get("clients_1_2") != abi_manifest_12:
        raise ValueError("ABI compatibility receipt clients_1_2 do not match manifest-1.2.json")
    expected_diag_sha = sha(published_artifact("diagnostics", version))
    if abi_receipt.get("diagnostics_artifact_sha256") != expected_diag_sha:
        raise ValueError("ABI compatibility receipt references a different or stale diagnostics artifact")
    abi_runs = abi_receipt.get("runs")
    expected_clients = set(ABI_TEST_COUNTS)
    if not isinstance(abi_runs, list) or len(abi_runs) != len(expected_clients):
        raise ValueError("ABI compatibility receipt must record all 4 frozen client runs")
    seen_clients = set()
    counted_tests = 0
    for entry in abi_runs:
        label = entry.get("client")
        if label not in expected_clients or label in seen_clients or entry.get("exit_code") != 0:
            raise ValueError(f"Invalid or failing ABI client run: {label!r}")
        seen_clients.add(label)
        matches = re.findall(r"TESTS=(\d+)", entry.get("stdout", ""))
        if len(matches) != 1 or int(matches[0]) != ABI_TEST_COUNTS[label]:
            raise ValueError(f"Invalid ABI client test count output: {label!r}")
        counted_tests += int(matches[0])
    if seen_clients != expected_clients or counted_tests != abi_tests:
        raise ValueError(f"ABI client runs mismatch: seen={seen_clients}, sum={counted_tests}, tests={abi_tests}")
    inventory = artifacts(version)
    api_outputs = {}
    for module, expected in (("core", expected_sha), ("diagnostics", expected_diag_sha)):
        built = ROOT / f"ref-{module}/build/libs/ref-{module}-{version}.jar"
        published = published_artifact(module, version).relative_to(ROOT).as_posix()
        if sha(built) != expected or inventory[published] != expected:
            raise ValueError(f"API input and verified Maven artifact differ: {module}")
        dump = ROOT / f"build/api/ref-{module}.txt"
        baseline = ROOT / f"verification/api-baseline/ref-{module}.txt"
        if dump.read_text(encoding="utf-8") != baseline.read_text(encoding="utf-8"):
            raise ValueError(f"Current API output does not match frozen baseline: {module}")
        api_outputs[module] = {"jar_sha256": expected, "dump_sha256": sha(dump)}
    record = {"status": "passed", "scope": "Java17+ JVM", "source_sha256": start["source_sha256"], "version": version,
              "test_counts": counts, "consumer_tests": consumer["tests"], "kotlin_consumer_tests": kotlin["tests"], "artifacts": inventory,
              "reports": {p.relative_to(ROOT).as_posix(): sha(p) for p in reports}, "consumer_sha256": sha(consumer_path),
              "kotlin_consumer_sha256": sha(kotlin_path), "abi_receipt_sha256": sha(abi_receipt_path),
              "abi_test_counts": ABI_TEST_COUNTS, "jvm_api_outputs": api_outputs}
    record["api_baselines"] = {p.relative_to(ROOT).as_posix(): sha(p) for p in (ROOT / "verification/api-baseline").glob("*.txt")}
    verify_inputs_unchanged(version, start)
    save("verification/host-gate/receipt.json", record)
    print(f"HOST PASSED contract/consumer tests={sum(counts.values()) + consumer['tests'] + kotlin['tests']} source={record['source_sha256']}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=("begin", "api", "api-android", "host"))
    parser.add_argument("--version", required=True)
    args = parser.parse_args()
    {"begin": lambda: save("build/verification-start.json", {"source_sha256": source_digest(), "version": args.version}),
     "api": lambda: api_dump(args.version), "api-android": lambda: api_dump_android(args.version), "host": lambda: host(args.version)}[args.command]()
