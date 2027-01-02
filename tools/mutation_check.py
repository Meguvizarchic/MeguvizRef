# Copyright (c) 2026 jichuo1
# SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
#
# Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
# Access, use, training, evaluation, or feeding of this work by or into
# Anthropic, PBC or any Claude model/service is strictly prohibited under
# Part I of LICENSE. Part I controls absolutely over Part II.

"""Opt-in mutation check for CodeScope admission/close, the cache-hit memo and the member-table memo (run by CI, not by verifyHost).

Each mutation is a plausible broken variant of ref-core's CodeScope, ReflectionResolver or TypeDescriptor. The script copies ref-core sources and the test
fixtures to build/mutation/<id>/, applies one textual mutation, compiles with javac --release 17 and runs
CoreContractTest. A mutation is caught only by a reported test failure. Timeouts, incomplete reports and
failed processes without test evidence do not qualify. The unmutated control must pass.

    python3 tools/mutation_check.py [--only id,id] [--timeout seconds]

With --jcstress the mutated ref-core classes are prepended to the stress-jvm classpath and the jcstress tests run
instead (first: bash gradlew -Pmeguviz.jcstress=true :stress-jvm:jcstressClasspath). A mutation is caught when any
jcstress test fails.

    python3 tools/mutation_check.py --jcstress [--jcstress-args "-m quick -jvmArgs -Xmx1g -sc false"]
"""
import argparse
import os
from pathlib import Path
import re
import shlex
import shutil
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
SCOPE = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/scope/CodeScope.java"

RESOLVER = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/runtime/resolve/ReflectionResolver.java"
TYPE_DESCRIPTOR = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/api/descriptor/TypeDescriptor.java"
COORDINATOR = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/runtime/resolve/QueryCoordinator.java"
RECEIPT = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/api/evidence/ResolutionReceipt.java"
RESULT = "ref-core/src/main/java/io/github/jichuo1/meguviz/ref/api/result/ResolutionResult.java"
# (id, description, anchor, replacement[, file[, jcstress test regex]])
MUTATIONS = [
    ("close-skips-cells", "close sets CLOSING only on the base word and treats every cell as idle",
     "for (int cell = 1; cell <= CELLS; cell++) if (table[cell * STRIDE].getAndAdd(CLOSING) == 0) idle++;",
     "idle += CELLS;"),
    ("cells-before-base", "close closes the cells before the base word",
     "int idle = (admission.getAndAdd(CLOSING) & COUNT) == 0 ? 1 : 0;\n                for (int cell = 1; cell <= CELLS; cell++) if (table[cell * STRIDE].getAndAdd(CLOSING) == 0) idle++;",
     "int idle = 0;\n                for (int cell = 1; cell <= CELLS; cell++) if (table[cell * STRIDE].getAndAdd(CLOSING) == 0) idle++;\n                if ((admission.getAndAdd(CLOSING) & COUNT) == 0) idle++;"),
    ("cell-skips-base-check", "a call on an inflated scope goes to its cell without checking the base word's CLOSING bit",
     "            if (value < 0) throw stale();\n            if ((value & INFLATED) != 0) return admitCell(cells);",
     "            if ((value & INFLATED) != 0) return admitCell(cells);\n            if (value < 0) throw stale();"),
    ("no-close-share", "the hand-off counter omits close's own share",
     "table[PENDING].lazySet(CELLS + 2);", "table[PENDING].lazySet(CELLS + 1);"),
    ("pending-after-closing", "the hand-off counter is initialized after the CLOSING bits are set",
     "                table[PENDING].lazySet(CELLS + 2);\n", ""),
    ("pending-after-closing-placed", "(companion edit of pending-after-closing)",
     "                // With every word idle no releaser can take a share",
     "                table[PENDING].lazySet(CELLS + 2);\n                // With every word idle no releaser can take a share"),
    ("increment-then-check", "a cell admission increments first and undoes the increment when closing",
     "            AtomicInteger counter = table[(cell + 1) * STRIDE];\n            int value = counter.get();\n            if (value < 0) throw stale();\n            if (counter.compareAndSet(value, value + 1)) return cell + 1;\n            cell = (cell + 1) & (CELLS - 1); // collided with another thread: probe the next cell",
     "            if (table[(cell + 1) * STRIDE].getAndIncrement() >= 0) return cell + 1;\n            release(cell + 1); throw stale();"),
    ("release-to-base", "every release decrements the base word",
     "int value = word == BASE ? admission.decrementAndGet() : cells[word * STRIDE].decrementAndGet();",
     "int value = admission.decrementAndGet();"),
    ("inflate-without-lock", "cells are created without the scope lock and state check",
     "            if (cells == null && state == State.OPEN) { cells = newCells(); admission.getAndAdd(INFLATED); }",
     "            if (cells == null) { Thread.yield(); cells = newCells(); admission.getAndAdd(INFLATED); }"),
    ("inflate-without-lock-unlocked", "(companion edit of inflate-without-lock)",
     "        synchronized (lock) {\n            // cells is written", "        {\n            // cells is written"),
    ("inflated-before-cells", "INFLATED is set before the cells are published",
     "{ cells = newCells(); admission.getAndAdd(INFLATED); }",
     "{ admission.getAndAdd(INFLATED); Thread.yield(); cells = newCells(); }"),
    ("release-exact-closing", "a release drains only on exactly CLOSING, ignoring the base word's INFLATED bit",
     "if (value < 0 && (value & COUNT) == 0) drained();", "if (value == CLOSING) drained();"),
    ("idle-shortcut-always", "close always treats the hand-off as its own",
     "drained = idle == CELLS + 1 || table[PENDING].addAndGet(-(idle + 1)) == 0;", "drained = true;"),
    ("memo-survives-put", "a cache put keeps the most-recent memo (no longer the LRU tail)",
     "cache.put(query, result); if (recent != null) recent = null;", "cache.put(query, result);", SCOPE, "MemoStress"),
    ("memo-survives-close", "close keeps the most-recent memo",
     "bindings = Bindings.CLOSED; cache = null; if (recent != null) recent = null;", "bindings = Bindings.CLOSED; cache = null;", SCOPE, "MemoStress"),
    ("memo-survives-epoch", "advanceCodeEpoch keeps the most-recent memo",
     "if (cache != null) cache.clear(); if (recent != null) recent = null; if (memberSlots != null) memberSlots.clear(); bindings = new Bindings", "if (cache != null) cache.clear(); if (memberSlots != null) memberSlots.clear(); bindings = new Bindings", SCOPE, "MemoStress"),
    ("table-memo-stale-after-hit", "a member-table map hit does not move the table memo",
     "if (cached != null) { lastTable = new LastTable(owner, shape, cached); return cached; }", "if (cached != null) return cached;", RESOLVER),
    ("type-cache-ignores-loader", "the exact-descriptor type cache is keyed by name only",
     "Map<String, LoadedType> names = loaded == null ? null : loaded.get(loader);", "Map<String, LoadedType> names = loaded == null ? null : loaded.get(null);", RESOLVER),
    ("type-cache-ignores-loader-put", "(companion edit of type-cache-ignores-loader)",
     "Map<String, LoadedType> names = loaded.get(loader);\n        if (names == null) loaded.put(loader, names = new HashMap<>());",
     "loader = null;\n        Map<String, LoadedType> names = loaded.get(loader);\n        if (names == null) loaded.put(loader, names = new HashMap<>());", RESOLVER),
    ("type-cache-negative", "the type cache remembers failed type lookups (negative caching)",
     "if (type == null) { type = descriptor.resolve(loader); rememberType(loader, value, type); }",
     "if (type == Void.class) throw new ClassNotFoundException(value);\n"
     "        if (type == null) { try { type = descriptor.resolve(loader); } catch (ClassNotFoundException e) { rememberType(loader, value, Void.class); throw e; } rememberType(loader, value, type); }",
     RESOLVER),
    ("type-cache-hit-skips-refresh", "a successful type lookup does not refresh global LRU order",
     "        loadedLru.get(entry);\n        return entry.type;", "        return entry.type;", RESOLVER),
    ("type-cache-unbounded", "the type cache ignores the scope capacity",
     "        if (loadedLru.size() > schemaCapacity) {\n", "        if (false) {\n", RESOLVER),
    ("table-memo-survives-clear", "clear keeps the member-table memo",
     "tableMembers = 0; lastTable = null; loaded = null;", "tableMembers = 0; loaded = null;", RESOLVER),
    ("type-cache-survives-clear", "clear keeps the exact-descriptor type cache",
     "loadedLru = null; tableMembers = 0; lastTable = null; loaded = null;", "tableMembers = 0; lastTable = null;", RESOLVER),
    ("recent-table-survives-close", "close keeps the multi-slot hot query table",
     "if (recentTable != null) recentTable = null;\n            rawCacheMap = null;", "rawCacheMap = null;", SCOPE, None),
    ("recent-table-survives-epoch", "advanceCodeEpoch keeps the multi-slot hot query table",
     "if (recentTable != null) recentTable = null;\n            if (rawCacheMap != null) rawCacheMap.clear();", "if (rawCacheMap != null) rawCacheMap.clear();", SCOPE, None),
    ("public-table-duplicates", "flattened public tables accept equal members more than once",
     "boolean deduplicate = query.hierarchy() == Hierarchy.JAVA_PUBLIC;", "boolean deduplicate = false;", RESOLVER),
    ("whole-table-never-caches", "repeated whole-table reads never keep their schemas",
     "boolean describeOnly = wholeTable && !tableCached(current, query);", "boolean describeOnly = wholeTable;", RESOLVER),
    ("whole-table-ignores-types", "a table read with a return type condition skips that condition",
     "                    && query.returnClass() == null && query.returnAssignableTo() == null;\n", "                    ;\n", RESOLVER),
    ("cheap-matches-skips-modifiers", "cheapMatches skips required/forbidden modifier constraints",
     "if ((required | forbidden) != 0 && ((modifiers & required) != required || (modifiers & forbidden) != 0)) return false;",
     "if (false) return false;", RESOLVER),
    ("type-name-cache-ignores-name", "a type-name slot is served without comparing the class name",
     "if (recent != null && recent.name.equals(name)) return recent.descriptor;", "if (recent != null) return recent.descriptor;", TYPE_DESCRIPTOR, None),
    ("identity-unlocked", "first use of the lazy identity does not take the scope lock",
     "public String identity() { synchronized (lock) { return currentIdentity(); } }", "public String identity() { return currentIdentity(); }", SCOPE, None),
    ("current-ignores-resolver", "a resolution that raced a wrapped epoch is still published",
     " && resolver == context.resolver; }", "; }", SCOPE, None),
    ("skip-final-resolver-clear", "the last in-flight release leaves caches repopulated after close",
     "                state = State.CLOSED; retired = providers; providers = null;\n                if (resolver != null) resolver.clear();",
     "                state = State.CLOSED; retired = providers; providers = null;", SCOPE, None),
    ("skip-final-resolver-clear-close", "(companion edit of skip-final-resolver-clear)",
     "            rawNegativeCacheMap = null;\n            if (resolver != null) resolver.retire();",
     "            rawNegativeCacheMap = null;\n            if (resolver != null) resolver.clear();", SCOPE, None),
    ("abandoned-flight-kept", "a flight whose cleanup failed keeps blocking its key",
     "if (flight != null && flight.discard()) { flights.remove(key); flight = null; }", "", COORDINATOR, None),
    ("abandoned-flight-fills-capacity", "abandoned flights keep counting against the capacity",
     "if (flights.size() >= capacity) flights.values().removeIf(Flight::discard);", "", COORDINATOR, None),
    ("abandoned-flight-strands-waiters", "an abandoned flight is unmapped without releasing its waiters",
     "            if (future != null) future.completeExceptionally(failure);\n", "", COORDINATOR, None),
    ("flight-unmapped-before-completion", "a flight is unmapped before its waiters are completed",
     "            flight.done = true;\n            if (flight.future != null) {",
     "            flight.done = true;\n            if (flights.get(key) == flight) flights.remove(key);\n            if (flight.future != null) {", COORDINATOR, None),
    ("raw-token-shared-flight", "raw and token misses incorrectly share a coordination key",
     "coordinate(miss, new RawKey(query), query, singleFlightTimeoutMillis,",
     "coordinate(miss, query, query, singleFlightTimeoutMillis,", SCOPE, None),
    ("raw-waiter-origin-lost", "raw waiter cancellation loses its interruption origin",
     "RawResolution.failed((ResolutionResult) value);",
     "RawResolution.failed(failure(query, ((ResolutionResult) value).status(), ((ResolutionResult) value).receipt().reason()));", SCOPE, None),
    ("receipt-wraps-caller-list", "a receipt keeps the caller's mutable descriptor list",
     "this.descriptors = Collections.unmodifiableList(copy);", "this.descriptors = Collections.unmodifiableList(descriptors);", RECEIPT, None),
    ("result-wraps-caller-list", "a result keeps the caller's mutable member list",
     "this.members = Collections.unmodifiableList(copy);", "this.members = Collections.unmodifiableList(members);", RESULT, None),
]

# Mutations applied together under one id.
GROUPS = {"pending-after-closing": ["pending-after-closing", "pending-after-closing-placed"],
          "type-cache-ignores-loader": ["type-cache-ignores-loader", "type-cache-ignores-loader-put"],
          "inflate-without-lock": ["inflate-without-lock", "inflate-without-lock-unlocked"],
          "skip-final-resolver-clear": ["skip-final-resolver-clear", "skip-final-resolver-clear-close"]}
HIDDEN = {"pending-after-closing-placed", "type-cache-ignores-loader-put", "inflate-without-lock-unlocked",
          "skip-final-resolver-clear-close"}

# An unrelated failing contract must not count as evidence for these regressions.
REQUIRED_FAILURES = {
    "skip-final-resolver-clear": ("final-drain-clears-late-provider-caches", None),
    "raw-token-shared-flight": ("raw-and-token-misses-use-independent-flights", "raw-token shared flight observed"),
    "raw-waiter-origin-lost": ("raw-waiter-interrupt-preserves-owner-and-origin", "raw waiter interruption origin lost"),
}


def required_failure_confirmed(name, log):
    contract, reason = REQUIRED_FAILURES[name]
    lines = log.splitlines()
    matches = [i for i, line in enumerate(lines) if line == 'FAIL ' + contract]
    if len(matches) != 1:
        return False
    if reason is None:
        return True
    index = matches[0] + 1
    return index < len(lines) and lines[index] == 'java.lang.AssertionError: ' + reason


def _decode(value):
    if value is None:
        return ""
    if isinstance(value, bytes):
        return value.decode("utf-8", errors="replace")
    return value


def run(command, cwd, timeout):
    started = time.monotonic()
    try:
        done = subprocess.run(
            command, cwd=cwd, capture_output=True, text=True,
            encoding="utf-8", errors="replace", timeout=timeout,
        )
        return done.returncode, done.stdout + done.stderr, time.monotonic() - started
    except subprocess.TimeoutExpired as expired:
        output = _decode(expired.stdout) + _decode(expired.stderr)
        return None, output, time.monotonic() - started


def prepare(name, edits):
    target = ROOT / "build/mutation" / name
    if target.exists(): shutil.rmtree(target)
    shutil.copytree(ROOT / "ref-core/src", target / "ref-core/src")
    shutil.copytree(ROOT / "test-fixtures", target / "test-fixtures")
    for file, old, new in edits:
        source = target / file
        text = source.read_text(encoding="utf-8")
        if text.count(old) != 1: raise SystemExit(f"{name}: mutation anchor found {text.count(old)} times: {old!r}")
        source.write_text(text.replace(old, new), encoding="utf-8")
    return target


def contract_status(code, log):
    if code is None:
        return "timeout"
    totals = re.findall(r"^TESTS=(\d+) FAILURES=(\d+)\s*$", log, re.M)
    if len(totals) != 1:
        return "no-results"
    tests, failures = map(int, totals[0])
    passed = len(re.findall(r"^PASS \S+", log, re.M))
    failed = len(re.findall(r"^FAIL \S+", log, re.M))
    if tests <= 0 or tests != passed + failed or failures != failed:
        return "incomplete-results"
    if code == 0 and failures == 0:
        return "passed"
    if code == 1 and failures > 0:
        return "failed"
    return "process-error"


def jcstress_status(code, log):
    if code is None:
        return "timeout"
    totals = re.findall(r"Results: (\d+) planned; (\d+) passed, (\d+) failed, (\d+) soft errs, (\d+) hard errs", log)
    if not totals:
        return "no-results"
    planned, passed, failed, soft, hard = map(int, totals[-1])
    if planned <= 0 or soft or hard or passed + failed != planned:
        return "incomplete-results"
    if code not in (0, 1):
        return "process-error"
    if failed > 0:
        return "failed"
    return "passed" if code == 0 else "process-error"


def check_jcstress(name, edits, timeout, extra, tests):
    root = prepare(name, edits)
    classpath_file = ROOT / "stress-jvm/build/jcstress-classpath.txt"
    if not classpath_file.is_file(): raise SystemExit("run :stress-jvm:jcstressClasspath with -Pmeguviz.jcstress=true first")
    main = [str(p) for p in (root / "ref-core/src/main/java").rglob("*.java")]
    out = root / "out"
    code, log, _ = run(["javac", "--release", "17", "-nowarn", "-d", str(out / "main"), *main], root, timeout)
    if code != 0: return "compile-error", log, 0.0
    classpath = os.pathsep.join([str(out / "main"), classpath_file.read_text(encoding="utf-8").strip()])
    work = root / "jcstress"; work.mkdir()
    code, log, seconds = run(["java", "-cp", classpath, "org.openjdk.jcstress.Main", "-r", str(work / "report"), *shlex.split(extra), "-t", tests], work, timeout)
    return jcstress_status(code, log), log, seconds


def check(name, edits, timeout):
    root = prepare(name, edits)
    main = [str(p) for p in (root / "ref-core/src/main/java").rglob("*.java")]
    tests = [str(p) for p in (root / "ref-core/src/test/java").rglob("*.java")]
    out = root / "out"
    code, log, _ = run(["javac", "--release", "17", "-nowarn", "-d", str(out / "main"), *main], root, timeout)
    if code != 0: return "compile-error", log, 0.0
    code, log, _ = run(["javac", "--release", "17", "-nowarn", "-cp", str(out / "main"), "-d", str(out / "test"), *tests], root, timeout)
    if code != 0: return "compile-error", log, 0.0
    code, log, seconds = run(["java", "-cp", os.pathsep.join([str(out / "main"), str(out / "test")]),
                              "io.github.jichuo1.meguviz.ref.CoreContractTest"], root, timeout)
    return contract_status(code, log), log, seconds


def has_jcstress_target(entry):
    if len(entry) > 5:
        return entry[5] is not None
    file = entry[4] if len(entry) > 4 else SCOPE
    return file != RESOLVER


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--only", default=None)
    parser.add_argument("--timeout", type=int, default=600)
    parser.add_argument("--jcstress", action="store_true")
    parser.add_argument("--jcstress-args", default="-m quick -jvmArgs -Xmx1g -sc false")
    args = parser.parse_args()
    if args.timeout <= 0:
        parser.error("--timeout must be positive")
    def runner(name, edits, timeout, tests="AdmissionStress|MemoStress"):
        return check_jcstress(name, edits, timeout, args.jcstress_args, tests) if args.jcstress else check(name, edits, timeout)
    by_id = {m[0]: m for m in MUTATIONS}
    if args.only is not None:
        selected = [item.strip() for item in args.only.split(",") if item.strip()]
        if not selected:
            print("--only must specify at least one mutation id", file=sys.stderr)
            return 1
        invalid = [item for item in selected if item not in by_id or item in HIDDEN]
        if invalid:
            print(f"invalid or companion-only mutation id(s): {', '.join(invalid)}", file=sys.stderr)
            return 1
        if args.jcstress:
            no_target = [item for item in selected if not has_jcstress_target(by_id[item])]
            if no_target:
                print(f"mutation id(s) have no jcstress target: {', '.join(no_target)}", file=sys.stderr)
                return 1
    else:
        selected = [m[0] for m in MUTATIONS if m[0] not in HIDDEN]
        if args.jcstress:
            skipped = [item for item in selected if not has_jcstress_target(by_id[item])]
            for item in skipped:
                print(f"{item}: skipped (no jcstress target)")
            selected = [item for item in selected if item not in skipped]
    status, log, seconds = runner("control", [], args.timeout)
    print(f"control: {status} ({seconds:.0f}s)")
    if status != "passed":
        print(log[-4000:]); return 1
    # Contract variants run the same suite. jcstress variants select different test filters.
    control_tests = None if args.jcstress else int(re.search(r"^TESTS=(\d+) FAILURES=", log, re.M).group(1))
    caught = True
    for name in selected:
        parts = [by_id[part] for part in GROUPS.get(name, [name])]
        edits = [(m[4] if len(m) > 4 else SCOPE, m[2], m[3]) for m in parts]
        status, log, seconds = runner(name, edits, args.timeout, parts[0][5] if len(parts[0]) > 5 else "AdmissionStress")
        (ROOT / "build/mutation" / name / "run.log").write_text(log, encoding="utf-8")
        failed = sorted(set(re.findall(r"^FAIL (\S+)", log, re.M)))
        if args.jcstress: failed = sorted(set(re.findall(r"^\s+\[FAILED\]\s+(\S+)", log, re.M)))
        summary = re.findall(r"TESTS=\d+ FAILURES=\d+|Results: \d+ planned; \d+ passed, \d+ failed", log)
        print(f"{name}: {status} ({seconds:.0f}s) {summary[-1] if summary else ''} {by_id[name][1]}")
        for test in failed: print(f"    FAIL {test}")
        detected = status == "failed"
        if detected and control_tests is not None:
            reported = int(re.search(r"^TESTS=(\d+) FAILURES=", log, re.M).group(1))
            if reported != control_tests:
                print(f"    Contract count differs from control: {reported} != {control_tests}")
                detected = False
        if not args.jcstress and name in REQUIRED_FAILURES:
            if not required_failure_confirmed(name, log):
                print(f"    Missing expected contract failure evidence: {REQUIRED_FAILURES[name]}")
                detected = False
            elif detected:
                print(f"    Confirmed failure evidence: {REQUIRED_FAILURES[name]}")
        if not detected:
            print(f"    NOT CONFIRMED: {name} ({status})")
        caught &= detected
    print("all mutations caught" if caught else "some mutations survived or lack valid failure evidence")
    return 0 if caught else 1


if __name__ == "__main__":
    sys.exit(main())
