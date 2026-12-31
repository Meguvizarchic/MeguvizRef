# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Validate and package the three local Maven publications from the tested build."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[1]

LICENSE_BASE = "https://github.com/Meguvizarchic/MeguvizRef/blob/main/"
EXPECTED_LICENSES = {
    ("AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict)", LICENSE_BASE + "LICENSE", "repo"),
    ("Apache 2.0-NC License", LICENSE_BASE + "LICENSE-APACHENC", "repo"),
}


def check_pom(pom, artifact, version):
    group = "io.github.jichuo1.meguviz"
    coordinates = tuple(pom.findtext("{*}" + field) for field in ("groupId", "artifactId", "version"))
    if coordinates != (group, artifact, version):
        raise ValueError(f"Invalid POM coordinates for {artifact}: {coordinates}")
    expected = [] if artifact == "meguviz-ref-core" else [(group, "meguviz-ref-core", version)]
    actual = [(d.findtext("{*}groupId"), d.findtext("{*}artifactId"), d.findtext("{*}version"))
              for d in pom.findall("./{*}dependencies/{*}dependency")]
    if actual != expected:
        raise ValueError(f"Invalid POM dependencies for {artifact}: {actual}")
    licenses = [tuple(entry.findtext("{*}" + field) for field in ("name", "url", "distribution"))
                for entry in pom.findall("./{*}licenses/{*}license")]
    if len(licenses) != len(EXPECTED_LICENSES) or set(licenses) != EXPECTED_LICENSES:
        raise ValueError(f"Invalid dual-license POM metadata for {artifact}: {licenses}")


def package(version):
    if version != (ROOT / "gradle.properties").read_text(encoding="utf-8").split("meguviz.version=", 1)[1].splitlines()[0]:
        raise ValueError("Release version differs from source")
    output = ROOT / "build/release"
    if output.exists():
        for entry in output.iterdir():
            if entry.is_dir() and not entry.is_symlink():
                shutil.rmtree(entry)
            else:
                entry.unlink()
    else:
        output.mkdir(parents=True, exist_ok=True)
    repository = ROOT / "build/local-maven"
    selected = []
    publications = {}
    for module in ("core", "diagnostics", "android"):
        artifact = f"meguviz-ref-{module}"
        base = repository / "io/github/jichuo1/meguviz" / artifact / version
        extension = "aar" if module == "android" else "jar"
        files = [base / f"{artifact}-{version}{suffix}" for suffix in (f".{extension}", "-sources.jar", ".pom", ".module")]
        if not all(p.is_file() for p in files):
            raise ValueError(f"Missing publication: {artifact}")
        if b"\r" in files[2].read_bytes():
            raise ValueError(f"Expected LF line endings in generated Maven POM: {artifact}")
        check_pom(ET.parse(files[2]).getroot(), artifact, version)
        expected_notices = {
            "META-INF/LICENSE": (ROOT / "LICENSE").read_bytes(),
            f"META-INF/licenses/{artifact}/LICENSE-APACHENC": (ROOT / "LICENSE-APACHENC").read_bytes(),
            "META-INF/NOTICE": (ROOT / "NOTICE").read_bytes(),
        }
        with zipfile.ZipFile(files[0]) as archive:
            names = archive.namelist()
            if not ("classes.jar" in names if module == "android" else any(n.endswith(".class") for n in names)):
                raise ValueError(f"Empty publication: {artifact}")
            if module == "android":
                with zipfile.ZipFile(io.BytesIO(archive.read("classes.jar"))) as classes:
                    class_names = set(classes.namelist())
                    if not set(expected_notices).issubset(class_names):
                        raise ValueError(f"Missing license notices: {artifact}")
                    for entry_name, expected_bytes in expected_notices.items():
                        if classes.read(entry_name) != expected_bytes:
                            raise ValueError(f"Outdated license notice {entry_name}: {artifact}")
            else:
                name_set = set(names)
                if not set(expected_notices).issubset(name_set):
                    raise ValueError(f"Missing license notices: {artifact}")
                for entry_name, expected_bytes in expected_notices.items():
                    if archive.read(entry_name) != expected_bytes:
                        raise ValueError(f"Outdated license notice {entry_name}: {artifact}")
        selected.extend(files)
        publications[artifact] = {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in files}
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True, encoding="utf-8").strip()
    manifest = {"version": version, "commit": revision, "publications": publications,
                "runtime_scope": "JVM Java17+, Android API27+; no assertion of every host feature or device",
                "repository": "https://github.com/Meguvizarchic/MeguvizRef"}
    (output / "release-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    archive_path = output / f"meguviz-ref-{version}-maven.zip"
    with zipfile.ZipFile(archive_path, "w", zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(selected):
            archive.write(path, path.relative_to(repository).as_posix())
    for path in selected:
        shutil.copy2(path, output / path.name)
    checksums = [f"{hashlib.sha256(p.read_bytes()).hexdigest()}  {p.name}" for p in sorted(output.iterdir()) if p.is_file() and p.name != "SHA256SUMS"]
    (output / "SHA256SUMS").write_text("\n".join(checksums) + "\n", encoding="utf-8")
    print(f"Packaged {len(selected)} Maven files for {version} at {revision}")

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True)
    package(parser.parse_args().version)
