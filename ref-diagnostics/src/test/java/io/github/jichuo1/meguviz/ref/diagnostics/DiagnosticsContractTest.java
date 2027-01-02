// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import io.github.jichuo1.meguviz.ref.api.query.AccessPolicy;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.Coverage;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.AbstractMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class DiagnosticsContractTest {
    public static final class Target {
        public String echo(String value) { return value; }
        public int number = 7;
    }
    public static final class EmptyFixture { }
    public static final class SingleFieldFixture { public int only; }
    public static final class MultiFixture {
        public MultiFixture() { }
        public MultiFixture(int value) { }
        public int first;
        public String second;
        public int alpha() { return 1; }
        public String beta(int x, String[] y) { return ""; }
    }
    private static final MemberDescriptor ECHO = MemberDescriptor.method(Target.class.getName(), "echo", "Ljava/lang/String;", "Ljava/lang/String;");
    private static final String DIGEST = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final CodeIdentity IDENTITY = CodeIdentity.strong(Collections.singletonMap("fixture.jar", DIGEST), "parent-first:fixture", QuerySpec.RULE_VERSION);
    private static final AccessPolicy POLICY = AccessPolicy.PRESERVE_JAVA_ACCESS;
    private static int tests;
    private static String currentTest;
    private static final StringBuilder cases = new StringBuilder();
    private interface Checked { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        if (args.length == 3 && args[0].equals("--child")) { child(Paths.get(args[1]), args[2]); return; }
        Path output = Paths.get(args.length == 0 ? "ref-diagnostics/build/test-results/contracts/TEST-diagnostics.xml" : args[0]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        try {
            run("identity_is_order_independent_but_binds_configuration", () -> {
                Map<String, String> first = new LinkedHashMap<>(); first.put("b", DIGEST); first.put("a", DIGEST);
                Map<String, String> second = new LinkedHashMap<>(); second.put("a", DIGEST); second.put("b", DIGEST);
                CodeIdentity one = CodeIdentity.strong(first, "config", QuerySpec.RULE_VERSION);
                check(one.matchesStrong(CodeIdentity.strong(second, "config", QuerySpec.RULE_VERSION)), "order");
                check(!one.matchesStrong(CodeIdentity.strong(second, "other", QuerySpec.RULE_VERSION)), "config");
                reject(() -> CodeIdentity.strong(Collections.singletonMap("x", "mtime:123"), "c", "v"));
            });
            run("weak_identity_never_trusted", () -> {
                CodeIdentity weak = CodeIdentity.weak(Collections.singletonMap("fixture.jar", "version1"), "config", QuerySpec.RULE_VERSION);
                check(!weak.matchesStrong(weak), "weak self match");
                reject(() -> new StoredResolution(weak, ECHO, POLICY, 0, 0));
                reject(() -> new StoredResolution(CodeIdentity.unverified("x", QuerySpec.RULE_VERSION), ECHO, POLICY, 0, 0));
            });
            run("fingerprint_has_structured_field_boundaries", () -> {
                StoredResolution first = new StoredResolution(IDENTITY, MemberDescriptor.method("a:b", "c", "V"), POLICY, 0, 0);
                StoredResolution second = new StoredResolution(IDENTITY, MemberDescriptor.method("a", "b:c", "V"), POLICY, 0, 0);
                check(!first.queryFingerprint().equals(second.queryFingerprint()), "field boundaries");
            });
            run("envelope_roundtrip_and_no_runtime_objects", () -> {
                byte[] bytes = ReceiptJson.encode(record());
                StoredResolution decoded = ReceiptJson.decode(bytes);
                check(decoded.descriptor().equals(ECHO), "descriptor");
                check(decoded.identity().matchesStrong(IDENTITY), "identity");
                String json = new String(bytes, StandardCharsets.UTF_8);
                check(!json.contains("scopeId") && !json.contains("epoch") && !json.contains("receiver"), "runtime values");
            });
            run("unknown_major_minor_duplicate_truncated_and_tampered", () -> {
                String valid = new String(ReceiptJson.encode(record()), StandardCharsets.UTF_8);
                reject(() -> ReceiptJson.decode(valid.replace("\"schema_major\":1", "\"schema_major\":2").getBytes(StandardCharsets.UTF_8)));
                reject(() -> ReceiptJson.decode(valid.replace("\"schema_minor\":0", "\"schema_minor\":1").getBytes(StandardCharsets.UTF_8)));
                reject(() -> ReceiptJson.decode(valid.replace("\"echo\"", "\"missing\"").getBytes(StandardCharsets.UTF_8)));
                reject(() -> ReceiptJson.decode(valid.substring(0, valid.length() - 2).getBytes(StandardCharsets.UTF_8)));
                reject(() -> BoundedJson.decode("{\"a\":1,\"a\":2}".getBytes(StandardCharsets.UTF_8)));
            });
            run("malformed_utf8_depth_size_and_numbers_rejected", () -> {
                reject(() -> BoundedJson.decode(new byte[]{(byte) 0xc3, 0x28}));
                reject(() -> BoundedJson.decode(new byte[65537]));
                reject(() -> BoundedJson.decode("[[[[[[[[[[[[[[[[[[0]]]]]]]]]]]]]]]]]]".getBytes(StandardCharsets.UTF_8)));
                for (String bad : Arrays.asList("01", "1.2", "-", "[1,]", "{}false", "9223372036854775808"))
                    reject(() -> BoundedJson.decode(bad.getBytes(StandardCharsets.UTF_8)));
                check(BoundedJson.decode("{\"a\":\"line\\n\\u4e2d\"}".getBytes(StandardCharsets.UTF_8)) instanceof Map, "escaping");
            });
            run("memory_store_defensive_copy_and_capacity", () -> {
                MemoryReceiptStore store = new MemoryReceiptStore(1); byte[] original = {1, 2};
                store.write("one", original); original[0] = 9;
                byte[] returned = store.read("one").get(); check(returned[0] == 1, "write copy");
                returned[0] = 9; check(store.read("one").get()[0] == 1, "read copy");
                store.write("two", new byte[]{3}); check(!store.read("one").isPresent(), "capacity");
            });
            run("independent_finite_universe_rejects_omission", () -> {
                check(IndependentVerifier.verifyFiniteUniverse(Target.class, MemberKind.METHOD, Collections.singletonList(ECHO)) == IndependentVerifier.Status.VERIFIED, "universe");
                check(IndependentVerifier.verifyFiniteUniverse(Target.class, MemberKind.METHOD, Collections.emptyList()) == IndependentVerifier.Status.MISMATCH, "omitted candidate");
                check(IndependentVerifier.verify(Target.class.getClassLoader(), ECHO, java.lang.reflect.Modifier.STATIC, 0) == IndependentVerifier.Status.MISMATCH, "wrong static");
            });
            run("persistent_hint_rebind_and_identity_policy_rejection", () -> {
                MemoryReceiptStore store = new MemoryReceiptStore(2); store.write("echo", ReceiptJson.encode(record()));
                try (CodeScope scope = CodeScope.open(Target.class.getClassLoader())) {
                    PersistentResolutions.LoadResult result = PersistentResolutions.restore(store, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                    check(result.status() == PersistentResolutions.Status.REBOUND, "rebound");
                    Object value = scope.bindMethod(result.resolution().get().requireSingle()).invoke(new Target(), new Object[]{"real-call"});
                    check(value.equals("real-call"), "invoked");
                    CodeIdentity changed = CodeIdentity.strong(Collections.singletonMap("other.jar", DIGEST), "parent-first:fixture", QuerySpec.RULE_VERSION);
                    check(PersistentResolutions.restore(store, "echo", changed, POLICY, Target.class.getClassLoader(), scope).status() == PersistentResolutions.Status.STALE_IDENTITY, "stale");
                    check(PersistentResolutions.restore(store, "missing", IDENTITY, POLICY, Target.class.getClassLoader(), scope).status() == PersistentResolutions.Status.MISS, "miss");
                    store.write("bad", new byte[]{'{'});
                    check(PersistentResolutions.restore(store, "bad", IDENTITY, POLICY, Target.class.getClassLoader(), scope).status() == PersistentResolutions.Status.INVALID_RECORD, "bad");
                }
            });
            run("file_store_atomic_replace_capacity_and_interruption", () -> {
                try (TempPath temp = tempDirectory(output, "file-store-")) {
                    Path directory = temp.path;
                    FileReceiptStore store = new FileReceiptStore(directory, 1);
                    store.write("../../outside", ReceiptJson.encode(record()));
                    store.write("../../outside", ReceiptJson.encode(record()));
                    check(store.read("../../outside").isPresent(), "hashed path");
                    try { store.write("second", new byte[]{1}); throw new AssertionError("capacity accepted"); } catch (IOException expected) { }
                    Thread.currentThread().interrupt();
                    try {
                        try { store.write("../../outside", new byte[]{1}); throw new AssertionError("interruption ignored"); }
                        catch (java.io.InterruptedIOException expected) { check(Thread.currentThread().isInterrupted(), "interrupt retained"); }
                    } finally { Thread.interrupted(); }
                    ReceiptJson.decode(store.read("../../outside").get());
                    try (java.util.stream.Stream<Path> files = Files.list(directory)) { check(files.noneMatch(p -> p.toString().endsWith(".tmp")), "temporary leak"); }
                }
            });
            run("restore_binds_actual_scope_policy_and_loader", () -> {
                MemoryReceiptStore store = new MemoryReceiptStore(1); store.write("echo", ReceiptJson.encode(record()));
                try (CodeScope scope = CodeScope.open(Target.class.getClassLoader(), AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS, 8)) {
                    check(PersistentResolutions.restore(store, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope).status()
                            == PersistentResolutions.Status.POLICY_MISMATCH, "actual scope policy");
                }
                CodeScope scope = CodeScope.open(Target.class.getClassLoader());
                check(PersistentResolutions.restore(store, "echo", IDENTITY, POLICY, null, scope).status()
                        == PersistentResolutions.Status.STALE_IDENTITY, "wrong loader");
                scope.close();
                check(PersistentResolutions.restore(store, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope).status()
                        == PersistentResolutions.Status.STALE_IDENTITY, "closed scope");
            });
            run("hash_content_and_restore_in_separate_process", () -> {
                try (TempPath temp = tempDirectory(output, "process-store-")) {
                    Path directory = temp.path;
                    Path artifact = directory.resolve("code.bin"); Files.write(artifact, new byte[]{1, 2, 3});
                    CodeIdentity original = CodeIdentities.hashFiles(Collections.singletonMap("code", artifact), "config", QuerySpec.RULE_VERSION);
                    Files.write(artifact, new byte[]{1, 2, 4});
                    check(!original.matchesStrong(CodeIdentities.hashFiles(Collections.singletonMap("code", artifact), "config", QuerySpec.RULE_VERSION)), "content changes");
                    new FileReceiptStore(directory, 2).write("echo", ReceiptJson.encode(record()));
                    String javaCommand = Paths.get(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java").toString();
                    temp.runChild(new ProcessBuilder(javaCommand, "-cp", System.getProperty("java.class.path"), DiagnosticsContractTest.class.getName(),
                            "--child", directory.toString(), "echo").redirectErrorStream(true).redirectOutput(directory.resolve("child.log").toFile()));
                }
            });
            run("receipt_json_explain_normal_and_lone_surrogate", () -> {
                Coverage coverage = new Coverage("java-visible:fixture", true, 3, "complete");
                ResolutionReceipt receipt = new ResolutionReceipt(
                        "exact:Target#echo", Selection.EXACT, ResolutionStatus.UNAVAILABLE, coverage,
                        Collections.singletonList(ECHO), "missing_member", "java.lang.NoSuchMethodException");
                byte[] encoded = ReceiptJson.explain(receipt);
                reject(() -> ReceiptJson.decode(encoded));
                @SuppressWarnings("unchecked")
                Map<String, Object> parsed = (Map<String, Object>) BoundedJson.decode(encoded);
                check(Long.valueOf(ResolutionReceipt.SCHEMA_MAJOR).equals(parsed.get("schema_major")), "explain schema major");
                check("diagnostic_only".equals(parsed.get("record_kind")), "explain record kind");
                check("exact:Target#echo".equals(parsed.get("query")), "explain query");
                check("EXACT".equals(parsed.get("selection")), "explain selection");
                check("UNAVAILABLE".equals(parsed.get("status")), "explain status");
                check("missing_member".equals(parsed.get("reason")), "explain reason");
                check("java.lang.NoSuchMethodException".equals(parsed.get("cause_type")), "explain cause type");
                check("UNKNOWN".equals(parsed.get("interruption_origin")), "explain interruption origin");
                ResolutionReceipt waiterReceipt = new ResolutionReceipt(
                        "q", Selection.EXACT, ResolutionStatus.CANCELLED, coverage,
                        Collections.emptyList(), "wait_interrupted", null,
                        ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER);
                @SuppressWarnings("unchecked")
                Map<String, Object> parsedWaiter = (Map<String, Object>) BoundedJson.decode(ReceiptJson.explain(waiterReceipt));
                check("SINGLE_FLIGHT_WAITER".equals(parsedWaiter.get("interruption_origin")), "explain waiter origin");
                @SuppressWarnings("unchecked")
                Map<String, Object> decodedCoverage = (Map<String, Object>) parsed.get("coverage");
                check("java-visible:fixture".equals(decodedCoverage.get("universe")), "coverage universe");
                check(Boolean.TRUE.equals(decodedCoverage.get("complete")), "coverage complete");
                check(Long.valueOf(3L).equals(decodedCoverage.get("inspected")), "coverage inspected");
                check("complete".equals(decodedCoverage.get("reason")), "coverage reason");
                List<?> members = (List<?>) parsed.get("members");
                check(members.size() == 1, "members size");
                @SuppressWarnings("unchecked")
                Map<String, Object> member = (Map<String, Object>) members.get(0);
                check("METHOD".equals(member.get("kind")), "member kind");
                check(Target.class.getName().equals(member.get("owner")), "member owner");
                check("echo".equals(member.get("name")), "member name");
                check("Ljava/lang/String;".equals(member.get("type")), "member type");
                check(Collections.singletonList("Ljava/lang/String;").equals(member.get("parameters")), "member params");

                ResolutionReceipt nullCause = new ResolutionReceipt(
                        "q", Selection.UNIQUE, ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE,
                        new Coverage("u", false, 0, "r"), Collections.emptyList(), "absent", null);
                @SuppressWarnings("unchecked")
                Map<String, Object> parsedNull = (Map<String, Object>) BoundedJson.decode(ReceiptJson.explain(nullCause));
                check(parsedNull.containsKey("cause_type") && parsedNull.get("cause_type") == null, "null cause type");
                check(((List<?>) parsedNull.get("members")).isEmpty(), "empty members");

                ResolutionReceipt highSurrogate = new ResolutionReceipt(
                        "q", Selection.UNIQUE, ResolutionStatus.UNAVAILABLE,
                        new Coverage("u", false, 0, "r"), Collections.emptyList(), "bad\uD800reason", null);
                byte[] highBytes = ReceiptJson.explain(highSurrogate);
                check(new String(highBytes, StandardCharsets.UTF_8).contains("\"reason\":\"bad\\ud800reason\""), "lone high surrogate escaped");
                reject(() -> BoundedJson.decode(highBytes));

                ResolutionReceipt lowSurrogate = new ResolutionReceipt(
                        "q", Selection.UNIQUE, ResolutionStatus.UNAVAILABLE,
                        new Coverage("u", false, 0, "r"), Collections.emptyList(), "bad\uDC00reason", null);
                byte[] lowBytes = ReceiptJson.explain(lowSurrogate);
                check(new String(lowBytes, StandardCharsets.UTF_8).contains("\"reason\":\"bad\\udc00reason\""), "lone low surrogate escaped");
                reject(() -> BoundedJson.decode(lowBytes));
            });
            run("receipt_json_explain_exceeds_record_limits", () -> {
                ResolutionReceipt large = new ResolutionReceipt(
                        repeat('q', 9000), Selection.ALL, ResolutionStatus.ALL_MATCHES,
                        new Coverage("u", true, 5000, "complete"), Collections.nCopies(5000, ECHO), "complete", null);
                byte[] encoded = ReceiptJson.explain(large);
                String text = new String(encoded, StandardCharsets.UTF_8);
                check(encoded.length > BoundedJson.MAX_BYTES, "larger than a record");
                check(text.contains("\"query\":\"" + repeat('q', 9000) + "\""), "long query kept");
                check(text.split("\"kind\":\"METHOD\"", -1).length == 5001, "every member kept");
                check(text.endsWith("]}"), "complete document");
                reject(() -> ReceiptJson.decode(encoded));
            });
            run("persistent_resolutions_restore_statuses_and_argument_guards", () -> {
                MemoryReceiptStore store = new MemoryReceiptStore(4);
                store.write("echo", ReceiptJson.encode(record()));
                store.write("bad-required", ReceiptJson.encode(new StoredResolution(IDENTITY, ECHO, POLICY, Modifier.STATIC, 0)));
                store.write("bad-forbidden", ReceiptJson.encode(new StoredResolution(IDENTITY, ECHO, POLICY, 0, Modifier.PUBLIC)));

                try (CodeScope scope = CodeScope.open(Target.class.getClassLoader())) {
                    reject(NullPointerException.class, () -> PersistentResolutions.restore(null, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope));
                    reject(NullPointerException.class, () -> PersistentResolutions.restore(store, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), null));

                    // Preserve the current classification without treating a bad key as evidence of corrupt bytes.
                    PersistentResolutions.LoadResult invalidKey = PersistentResolutions.restore(
                            store, "", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                    check(invalidKey.status() == PersistentResolutions.Status.INVALID_RECORD, "invalid store key status");
                    check("key".equals(invalidKey.reason()) && !invalidKey.resolution().isPresent(), "invalid store key detail");
                    for (IOException failure : Arrays.asList(new IOException("read failed"), new InterruptedIOException("read cancelled"))) {
                        io.github.jichuo1.meguviz.ref.spi.ReceiptStore failing = new io.github.jichuo1.meguviz.ref.spi.ReceiptStore() {
                            @Override public java.util.Optional<byte[]> read(String key) throws IOException { throw failure; }
                            @Override public void write(String key, byte[] record) { throw new AssertionError("unexpected write during restore"); }
                        };
                        check(!Thread.currentThread().isInterrupted(), "unexpected interruption before restore");
                        PersistentResolutions.LoadResult failed = PersistentResolutions.restore(
                                failing, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                        boolean cancelled = failure instanceof InterruptedIOException;
                        check(failed.status() == (cancelled ? PersistentResolutions.Status.CANCELLED : PersistentResolutions.Status.IO_FAILURE), "store read failure status");
                        check((cancelled ? "interrupted" : IOException.class.getName()).equals(failed.reason()), "store read failure reason");
                        check(!failed.resolution().isPresent(), "failed read has no resolution");
                        check(!Thread.currentThread().isInterrupted(), "store exception alone must not create an interrupt flag");
                    }

                    Thread.currentThread().interrupt();
                    try {
                        PersistentResolutions.LoadResult cancelled = PersistentResolutions.restore(
                                store, "echo", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                        check(cancelled.status() == PersistentResolutions.Status.CANCELLED, "interrupted cancelled");
                        check("interrupted".equals(cancelled.reason()) && !cancelled.resolution().isPresent(), "pre-interrupted restore detail");
                        check(Thread.currentThread().isInterrupted(), "interrupted retained");
                    } finally {
                        Thread.interrupted();
                    }

                    PersistentResolutions.LoadResult badRequired = PersistentResolutions.restore(
                            store, "bad-required", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                    check(badRequired.status() == PersistentResolutions.Status.UNAVAILABLE, "required modifier unavailable");
                    check("independent_validation_MISMATCH".equals(badRequired.reason()), "required modifier reason");

                    PersistentResolutions.LoadResult badForbidden = PersistentResolutions.restore(
                            store, "bad-forbidden", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                    check(badForbidden.status() == PersistentResolutions.Status.UNAVAILABLE, "forbidden modifier unavailable");
                    check("independent_validation_MISMATCH".equals(badForbidden.reason()), "forbidden modifier reason");
                }

                final CodeScope[] holder = new CodeScope[1];
                final boolean[] triggered = new boolean[1];
                ClassLoader closingLoader = new ClassLoader(Target.class.getClassLoader()) {
                    @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                        Class<?> loaded = super.loadClass(name, resolve);
                        if (name.equals(Target.class.getName()) && holder[0] != null && !triggered[0]) {
                            triggered[0] = true;
                            holder[0].close();
                        }
                        return loaded;
                    }
                };
                try (CodeScope scope = CodeScope.open(closingLoader)) {
                    holder[0] = scope;
                    PersistentResolutions.LoadResult stale = PersistentResolutions.restore(
                            store, "echo", IDENTITY, POLICY, closingLoader, scope);
                    check(triggered[0], "closing loader triggered");
                    check(stale.status() == PersistentResolutions.Status.STALE_IDENTITY, "resolve stale mapped");
                    check(stale.resolution().isPresent(), "stale resolution present");
                    check(stale.resolution().get().status() == ResolutionStatus.STALE, "core resolution stale");
                    check("scope_closed".equals(stale.reason()), "stale scope_closed reason");
                }
            });
            run("bounded_json_strings_surrogates_and_node_limits", () -> {
                String plain = "plain-ascii-12345";
                check(plain.equals(BoundedJson.decode(BoundedJson.encode(plain))), "plain roundtrip");
                check("plain".equals(BoundedJson.decode("\"plain\"".getBytes(StandardCharsets.UTF_8))), "plain literal decode");

                String escaped = "quote\"slash\\ctrl\b\f\n\r\t\u0001\u001fcjk\u4e2d";
                check(escaped.equals(BoundedJson.decode(BoundedJson.encode(escaped))), "escaped roundtrip");
                check("\"\\/\b\f\n\r\tA".equals(BoundedJson.decode("\"\\\"\\\\\\/\\b\\f\\n\\r\\t\\u0041\"".getBytes(StandardCharsets.UTF_8))), "escape decode");

                String plain8192 = repeat('a', 8192);
                check(plain8192.equals(BoundedJson.decode(BoundedJson.encode(plain8192))), "plain 8192");
                reject(() -> BoundedJson.encode(repeat('a', 8193)));
                reject(() -> BoundedJson.decode(("\"" + repeat('a', 8193) + "\"").getBytes(StandardCharsets.UTF_8)));

                String escaped8192 = "\n" + repeat('a', 8191);
                check(escaped8192.equals(BoundedJson.decode(BoundedJson.encode(escaped8192))), "escaped 8192");
                reject(() -> BoundedJson.encode("\n" + repeat('a', 8192)));
                reject(() -> BoundedJson.decode(("\"\\n" + repeat('a', 8192) + "\"").getBytes(StandardCharsets.UTF_8)));

                for (String badUnicode : Arrays.asList(
                        "\"\\u\uff10\uff10\uff14\uff11\"",
                        "\"\\uD83D\"",
                        "\"\\uDE00\"",
                        "\"\\uD83D\\u0041\"",
                        "\"\\uD83Da\"",
                        "\"\\uD83Dabcdef\"")) {
                    reject(() -> BoundedJson.decode(badUnicode.getBytes(StandardCharsets.UTF_8)));
                }

                String emoji = "\uD83D\uDE00";
                byte[] emojiBytes = BoundedJson.encode(emoji);
                check(emoji.equals(BoundedJson.decode(emojiBytes)), "surrogate pair roundtrip");

                String pairAtLimit = repeat('a', 8190) + emoji;
                check(pairAtLimit.equals(BoundedJson.decode(BoundedJson.encode(pairAtLimit))), "surrogate pair 8192");
                reject(() -> BoundedJson.encode(repeat('a', 8191) + emoji));
                reject(() -> BoundedJson.decode(("\"" + repeat('a', 8191) + "\\uD83D\\uDE00\"").getBytes(StandardCharsets.UTF_8)));

                Map<String, Object> atNodeLimit = new LinkedHashMap<>();
                for (int i = 0; i < 4095; i++) atNodeLimit.put("k" + i, 0);
                byte[] mapBytes = BoundedJson.encode(atNodeLimit);
                Map<?, ?> decodedMap = (Map<?, ?>) BoundedJson.decode(mapBytes);
                check(decodedMap.size() == 4095, "4096 value nodes with 4095 keys");

                String overNodeLimitJson = new String(mapBytes, StandardCharsets.UTF_8);
                overNodeLimitJson = overNodeLimitJson.substring(0, overNodeLimitJson.length() - 1) + ",\"k4095\":0}";
                String finalOverNodeLimitJson = overNodeLimitJson;
                reject(() -> BoundedJson.decode(finalOverNodeLimitJson.getBytes(StandardCharsets.UTF_8)));
                atNodeLimit.put("k4095", 0);
                reject(() -> BoundedJson.encode(atNodeLimit));
            });
            run("stores_validate_keys_capacity_nulls_and_size_bounds", () -> {
                reject(() -> new MemoryReceiptStore(0));
                reject(() -> new MemoryReceiptStore(10001));
                MemoryReceiptStore memory = new MemoryReceiptStore(2);
                for (String badKey : Arrays.asList("\uD800", "\uDC00")) {
                    reject(() -> memory.read(badKey));
                    reject(() -> memory.write(badKey, new byte[]{1}));
                }
                String emoji = "\uD83D\uDE00";
                memory.write(emoji, new byte[]{1, 2});
                memory.write("?", new byte[]{3, 4});
                check(Arrays.equals(new byte[]{1, 2}, memory.read(emoji).get()), "memory emoji value");
                check(Arrays.equals(new byte[]{3, 4}, memory.read("?").get()), "memory question value");
                reject(NullPointerException.class, () -> memory.write("ok", null));
                reject(() -> memory.write("big", new byte[BoundedJson.MAX_BYTES + 1]));

                try (TempPath temp = tempDirectory(output, "store-bounds-")) {
                    Path directory = temp.path;
                    reject(() -> new FileReceiptStore(directory, 0));
                    reject(() -> new FileReceiptStore(directory, 10001));
                    FileReceiptStore file = new FileReceiptStore(directory, 2);
                    check(!file.read("missing").isPresent(), "file store miss");
                    for (String badKey : Arrays.asList("\uD800", "\uDC00")) {
                        reject(() -> file.read(badKey));
                        reject(() -> file.write(badKey, new byte[]{1}));
                    }
                    file.write(emoji, new byte[]{1, 2});
                    file.write("?", new byte[]{3, 4});
                    check(Arrays.equals(new byte[]{1, 2}, file.read(emoji).get()), "file emoji value");
                    check(Arrays.equals(new byte[]{3, 4}, file.read("?").get()), "file question value");
                    reject(NullPointerException.class, () -> file.write("ok", null));
                    reject(IOException.class, () -> file.write("big", new byte[BoundedJson.MAX_BYTES + 1]));
                }
            });
            run("file_store_exact_limit_corrupt_oversize_rescan_and_symlink", () -> {
                try (TempPath temp = tempDirectory(output, "file-store-edge-")) {
                    Path root = temp.path;
                    Path exactDir = root.resolve("exact");
                    FileReceiptStore exactStore = new FileReceiptStore(exactDir, 2);
                    byte[] small = "{}".getBytes(StandardCharsets.UTF_8);
                    byte[] exact = Arrays.copyOf(small, BoundedJson.MAX_BYTES);
                    Arrays.fill(exact, small.length, exact.length, (byte) ' ');
                    exactStore.write("exact", exact);
                    byte[] loaded = exactStore.read("exact").get();
                    check(loaded.length == BoundedJson.MAX_BYTES, "exact 65536 length");
                    check(Arrays.equals(exact, loaded), "exact 65536 bytes");
                    check(BoundedJson.decode(loaded) instanceof Map, "exact 65536 json decodes");

                    Path corruptFile = exactDir.resolve(CodeIdentities.sha256("corrupt".getBytes(StandardCharsets.UTF_8)) + ".json");
                    Files.write(corruptFile, new byte[BoundedJson.MAX_BYTES + 1]);
                    reject(IOException.class, () -> exactStore.read("corrupt"));

                    Path rescanDir = root.resolve("rescan");
                    FileReceiptStore rescanStore = new FileReceiptStore(rescanDir, 2);
                    rescanStore.write("k1", new byte[]{'{', '}'});
                    rescanStore.write("k2", new byte[]{'{', '}'});
                    rescanStore.write("k1", new byte[]{'[', ']'});
                    check(Arrays.equals(new byte[]{'[', ']'}, rescanStore.read("k1").get()), "overwrite existing succeeded");
                    IOException capError = reject(IOException.class, () -> rescanStore.write("k3", new byte[]{'{', '}'}));
                    check("store capacity reached".equals(capError.getMessage()), "capacity reached message");
                    Path k2File = rescanDir.resolve(CodeIdentities.sha256("k2".getBytes(StandardCharsets.UTF_8)) + ".json");
                    check(Files.deleteIfExists(k2File), "deleted k2 json");
                    rescanStore.write("k3", new byte[]{'{', '}'});
                    check(rescanStore.read("k3").isPresent(), "rescan admitted k3");
                    check(!rescanStore.read("k2").isPresent(), "k2 absent after deletion");

                    Path symDir = root.resolve("symlink");
                    FileReceiptStore symStore = new FileReceiptStore(symDir, 2);
                    Path outside = root.resolve("outside.json");
                    Files.write(outside, new byte[]{'{', '}'});
                    Path symFile = symDir.resolve(CodeIdentities.sha256("sym".getBytes(StandardCharsets.UTF_8)) + ".json");
                    boolean fileLinked = false;
                    try {
                        Files.createSymbolicLink(symFile, outside);
                        fileLinked = true;
                    } catch (UnsupportedOperationException | SecurityException | IOException unavailable) {
                        System.out.println("SKIPPED file symlink checks: " + unavailable);
                    }
                    if (fileLinked) {
                        reject(IOException.class, () -> symStore.write("sym", new byte[]{'{', '}'}));
                        reject(IOException.class, () -> symStore.read("sym"));
                    }

                    Path dirLink = root.resolve("dir-link");
                    boolean dirLinked = false;
                    try {
                        Files.createSymbolicLink(dirLink, symDir);
                        dirLinked = true;
                    } catch (UnsupportedOperationException | SecurityException | IOException unavailable) {
                        System.out.println("SKIPPED directory symlink check: " + unavailable);
                    }
                    if (dirLinked) {
                        reject(IOException.class, () -> new FileReceiptStore(dirLink, 1));
                    }
                }
            });
            run("restore_maps_channel_interrupt_to_cancelled", () -> {
                try (TempPath temp = new TempPath(Files.createTempFile(output.toAbsolutePath().getParent(), "interrupt-", ".bin"))) {
                    io.github.jichuo1.meguviz.ref.spi.ReceiptStore store = new io.github.jichuo1.meguviz.ref.spi.ReceiptStore() {
                        @Override public java.util.Optional<byte[]> read(String key) throws IOException {
                            try (java.nio.channels.FileChannel channel = java.nio.channels.FileChannel.open(temp.path)) {
                                Thread.currentThread().interrupt();
                                channel.size();
                                return java.util.Optional.empty();
                            }
                        }
                        @Override public void write(String key, byte[] record) { }
                    };
                    try (CodeScope scope = CodeScope.open(Target.class.getClassLoader())) {
                        PersistentResolutions.LoadResult result = PersistentResolutions.restore(store, "k", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                        check(result.status() == PersistentResolutions.Status.CANCELLED, "channel interrupt cancelled");
                        check("interrupted".equals(result.reason()), "channel interrupt reason");
                        check(Thread.currentThread().isInterrupted(), "channel interrupt retained");
                    } finally {
                        Thread.interrupted();
                    }
                }
            });
            run("compact_store_lru_evicts_by_snapshot_size", () -> {
                try (TempPath temp = tempDirectory(output, "compact-size-")) {
                    Path directory = temp.path;
                    byte[] value = new byte[BoundedJson.MAX_BYTES];
                    Map<String, byte[]> batch = new LinkedHashMap<>();
                    for (int i = 0; i < 511; i++) batch.put("k" + i, value);
                    CompactFileReceiptStore store = new CompactFileReceiptStore(directory, 10000);
                    store.writeAll(batch);
                    check(store.size() == 511, "511 full records fit");
                    store.write("new", value);
                    check(store.size() == 511 && store.read("new").isPresent() && !store.read("k0").isPresent() && store.read("k1").isPresent(), "eldest evicted by size");
                    check(new CompactFileReceiptStore(directory, 10000).size() == 511, "reopened after size eviction");
                    CompactFileReceiptStore strict = new CompactFileReceiptStore(directory, 10000, false);
                    IOException full = reject(IOException.class, () -> strict.write("another", value));
                    check("snapshot too large".equals(full.getMessage()), "fail-closed store still rejects");
                    check(strict.size() == 511 && !strict.read("another").isPresent(), "rejected write leaves entries");
                }
            });
            run("code_identities_hash_files_interruption_prevalidation_and_reuse", () -> {
                try (TempPath temp = tempDirectory(output, "hash-files-")) {
                    Path directory = temp.path;
                    Path missing = directory.resolve("does-not-exist.bin");
                    Map<String, Path> singleMissing = Collections.singletonMap("a", missing);
                    reject(NullPointerException.class, () -> CodeIdentities.hashFiles(null, "cfg", QuerySpec.RULE_VERSION));
                    reject(() -> CodeIdentities.hashFiles(Collections.emptyMap(), "cfg", QuerySpec.RULE_VERSION));
                    reject(NullPointerException.class, () -> CodeIdentities.hashFiles(singleMissing, null, QuerySpec.RULE_VERSION));
                    reject(() -> CodeIdentities.hashFiles(singleMissing, "", QuerySpec.RULE_VERSION));
                    reject(() -> CodeIdentities.hashFiles(singleMissing, repeat('c', 4097), QuerySpec.RULE_VERSION));
                    reject(NullPointerException.class, () -> CodeIdentities.hashFiles(singleMissing, "cfg", null));
                    reject(() -> CodeIdentities.hashFiles(singleMissing, "cfg", ""));
                    reject(() -> CodeIdentities.hashFiles(singleMissing, "cfg", repeat('r', 4097)));
                    reject(NullPointerException.class, () -> CodeIdentities.hashFiles(Collections.singletonMap(null, missing), "cfg", QuerySpec.RULE_VERSION));
                    reject(() -> CodeIdentities.hashFiles(Collections.singletonMap("", missing), "cfg", QuerySpec.RULE_VERSION));
                    reject(NullPointerException.class, () -> CodeIdentities.hashFiles(Collections.singletonMap("a", null), "cfg", QuerySpec.RULE_VERSION));
                    reject(IOException.class, () -> CodeIdentities.hashFiles(singleMissing, "cfg", QuerySpec.RULE_VERSION));

                    Path empty = directory.resolve("empty.bin");
                    Files.write(empty, new byte[0]);
                    Thread.currentThread().interrupt();
                    try {
                        reject(InterruptedIOException.class, () -> CodeIdentities.hashFiles(Collections.singletonMap("empty", empty), "cfg", QuerySpec.RULE_VERSION));
                        check(Thread.currentThread().isInterrupted(), "hashFiles retains interrupt");
                    } finally {
                        Thread.interrupted();
                    }

                    Path fileA = directory.resolve("a.bin");
                    byte[] dataA = "alpha".getBytes(StandardCharsets.UTF_8);
                    Files.write(fileA, dataA);
                    Path fileB = directory.resolve("b.bin");
                    byte[] dataB = new byte[70000];
                    for (int i = 0; i < dataB.length; i++) dataB[i] = (byte) (i * 31 + 7);
                    Files.write(fileB, dataB);
                    Path fileC = directory.resolve("c.bin");
                    Files.write(fileC, new byte[0]);

                    CodeIdentity idA = CodeIdentities.hashFiles(Collections.singletonMap("a", fileA), "cfg", QuerySpec.RULE_VERSION);
                    CodeIdentity idB = CodeIdentities.hashFiles(Collections.singletonMap("b", fileB), "cfg", QuerySpec.RULE_VERSION);
                    CodeIdentity idC = CodeIdentities.hashFiles(Collections.singletonMap("c", fileC), "cfg", QuerySpec.RULE_VERSION);

                    Map<String, Path> order1 = new LinkedHashMap<>();
                    order1.put("c", fileC);
                    order1.put("a", fileA);
                    order1.put("b", fileB);
                    Map<String, Path> order2 = new LinkedHashMap<>();
                    order2.put("b", fileB);
                    order2.put("c", fileC);
                    order2.put("a", fileA);

                    CodeIdentity multi1 = CodeIdentities.hashFiles(order1, "cfg", QuerySpec.RULE_VERSION);
                    CodeIdentity multi2 = CodeIdentities.hashFiles(order2, "cfg", QuerySpec.RULE_VERSION);
                    check(multi1.artifacts().get("a").equals(idA.artifacts().get("a")), "digest reuse a");
                    check(multi1.artifacts().get("b").equals(idB.artifacts().get("b")), "digest reuse b");
                    check(multi1.artifacts().get("c").equals(idC.artifacts().get("c")), "digest reuse c");
                    check(multi1.artifacts().get("a").equals(CodeIdentities.sha256(dataA)), "sha256 a");
                    check(multi1.artifacts().get("b").equals(CodeIdentities.sha256(dataB)), "sha256 b");
                    check(multi1.artifacts().get("c").equals(CodeIdentities.sha256(new byte[0])), "sha256 c");
                    check(multi1.matchesStrong(multi2), "multi-file order independent");
                    check(multi1.fingerprint().equals(multi2.fingerprint()), "multi-file fingerprint deterministic");
                }
            });
            run("independent_verifier_kinds_modifiers_and_finite_universe", () -> {
                ClassLoader loader = MultiFixture.class.getClassLoader();
                MemberDescriptor field = MemberDescriptor.field(Target.class.getName(), "number", "I");
                MemberDescriptor wrongFieldType = MemberDescriptor.field(Target.class.getName(), "number", "J");
                MemberDescriptor missingField = MemberDescriptor.field(Target.class.getName(), "absent", "I");
                MemberDescriptor ctorNone = MemberDescriptor.constructor(MultiFixture.class.getName());
                MemberDescriptor ctorInt = MemberDescriptor.constructor(MultiFixture.class.getName(), "I");
                MemberDescriptor wrongCtor = MemberDescriptor.constructor(MultiFixture.class.getName(), "Ljava/lang/String;");
                MemberDescriptor alpha = MemberDescriptor.method(MultiFixture.class.getName(), "alpha", "I");
                MemberDescriptor beta = MemberDescriptor.method(MultiFixture.class.getName(), "beta", "Ljava/lang/String;", "I", "[Ljava/lang/String;");
                MemberDescriptor wrongBeta = MemberDescriptor.method(MultiFixture.class.getName(), "beta", "Ljava/lang/String;", "I", "[Ljava/lang/Object;");
                MemberDescriptor singleField = MemberDescriptor.field(SingleFieldFixture.class.getName(), "only", "I");
                MemberDescriptor wrongSingleField = MemberDescriptor.field(SingleFieldFixture.class.getName(), "only", "J");
                MemberDescriptor first = MemberDescriptor.field(MultiFixture.class.getName(), "first", "I");
                MemberDescriptor second = MemberDescriptor.field(MultiFixture.class.getName(), "second", "Ljava/lang/String;");

                check(IndependentVerifier.verify(loader, ECHO, Modifier.PUBLIC, Modifier.STATIC) == IndependentVerifier.Status.VERIFIED, "method verified");
                check(IndependentVerifier.verify(loader, beta, Modifier.PUBLIC, Modifier.STATIC) == IndependentVerifier.Status.VERIFIED, "array method verified");
                check(IndependentVerifier.verify(loader, wrongBeta, 0, 0) == IndependentVerifier.Status.MISMATCH, "method mismatch");
                check(IndependentVerifier.verify(loader, ECHO, Modifier.STATIC, 0) == IndependentVerifier.Status.MISMATCH, "method required mod mismatch");
                check(IndependentVerifier.verify(loader, ECHO, 0, Modifier.PUBLIC) == IndependentVerifier.Status.MISMATCH, "method forbidden mod mismatch");

                check(IndependentVerifier.verify(loader, field, Modifier.PUBLIC, Modifier.FINAL | Modifier.STATIC) == IndependentVerifier.Status.VERIFIED, "field verified");
                check(IndependentVerifier.verify(loader, wrongFieldType, 0, 0) == IndependentVerifier.Status.MISMATCH, "field type mismatch");
                check(IndependentVerifier.verify(loader, missingField, 0, 0) == IndependentVerifier.Status.MISMATCH, "field name mismatch");
                check(IndependentVerifier.verify(loader, field, Modifier.FINAL, 0) == IndependentVerifier.Status.MISMATCH, "field required mod mismatch");
                check(IndependentVerifier.verify(loader, field, 0, Modifier.PUBLIC) == IndependentVerifier.Status.MISMATCH, "field forbidden mod mismatch");

                check(IndependentVerifier.verify(loader, ctorNone, Modifier.PUBLIC, Modifier.PRIVATE) == IndependentVerifier.Status.VERIFIED, "ctor0 verified");
                check(IndependentVerifier.verify(loader, ctorInt, Modifier.PUBLIC, Modifier.STATIC) == IndependentVerifier.Status.VERIFIED, "ctor1 verified");
                check(IndependentVerifier.verify(loader, wrongCtor, 0, 0) == IndependentVerifier.Status.MISMATCH, "ctor mismatch");
                check(IndependentVerifier.verify(loader, ctorNone, Modifier.PROTECTED, 0) == IndependentVerifier.Status.MISMATCH, "ctor required mod mismatch");
                check(IndependentVerifier.verify(loader, ctorNone, 0, Modifier.PUBLIC) == IndependentVerifier.Status.MISMATCH, "ctor forbidden mod mismatch");

                MemberDescriptor absentClass = MemberDescriptor.method("io.github.jichuo1.meguviz.ref.diagnostics.MissingFixtureClass", "x", "V");
                check(IndependentVerifier.verify(loader, absentClass, 0, 0) == IndependentVerifier.Status.UNAVAILABLE, "missing class unavailable");

                check(IndependentVerifier.verifyFiniteUniverse(EmptyFixture.class, MemberKind.METHOD, Collections.emptyList()) == IndependentVerifier.Status.VERIFIED, "zero methods");
                check(IndependentVerifier.verifyFiniteUniverse(EmptyFixture.class, MemberKind.FIELD, Collections.emptyList()) == IndependentVerifier.Status.VERIFIED, "zero fields");
                check(IndependentVerifier.verifyFiniteUniverse(EmptyFixture.class, MemberKind.METHOD, Collections.singletonList(alpha)) == IndependentVerifier.Status.MISMATCH, "zero vs one");

                check(IndependentVerifier.verifyFiniteUniverse(SingleFieldFixture.class, MemberKind.FIELD, Collections.singletonList(singleField)) == IndependentVerifier.Status.VERIFIED, "single field verified");
                check(IndependentVerifier.verifyFiniteUniverse(SingleFieldFixture.class, MemberKind.FIELD, Collections.singletonList(wrongSingleField)) == IndependentVerifier.Status.MISMATCH, "single field mismatch");
                reject(NullPointerException.class, () -> IndependentVerifier.verifyFiniteUniverse(SingleFieldFixture.class, MemberKind.FIELD, Collections.singletonList(null)));
                check(IndependentVerifier.verifyFiniteUniverse(EmptyFixture.class, MemberKind.CONSTRUCTOR,
                        Collections.singletonList(MemberDescriptor.constructor(EmptyFixture.class.getName()))) == IndependentVerifier.Status.VERIFIED, "single ctor verified");

                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.METHOD, Arrays.asList(beta, alpha)) == IndependentVerifier.Status.VERIFIED, "multi method reversed");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.METHOD, Arrays.asList(alpha, alpha)) == IndependentVerifier.Status.MISMATCH, "duplicate method multiset mismatch");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.METHOD, Arrays.asList(alpha, wrongBeta)) == IndependentVerifier.Status.MISMATCH, "multi method wrong entry");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.METHOD, Collections.singletonList(alpha)) == IndependentVerifier.Status.MISMATCH, "multi method wrong size");
                reject(NullPointerException.class, () -> IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.METHOD, Arrays.asList(alpha, null)));

                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.FIELD, Arrays.asList(second, first)) == IndependentVerifier.Status.VERIFIED, "multi field reversed");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.FIELD, Arrays.asList(first, first)) == IndependentVerifier.Status.MISMATCH, "duplicate field multiset mismatch");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.CONSTRUCTOR, Arrays.asList(ctorInt, ctorNone)) == IndependentVerifier.Status.VERIFIED, "multi ctor reversed");
                check(IndependentVerifier.verifyFiniteUniverse(MultiFixture.class, MemberKind.CONSTRUCTOR, Arrays.asList(ctorNone, ctorNone)) == IndependentVerifier.Status.MISMATCH, "duplicate ctor multiset mismatch");
            });
            run("stored_resolution_query_fingerprint_cached_sha256", () -> {
                StoredResolution resolution = record();
                String first = resolution.queryFingerprint();
                String second = resolution.queryFingerprint();
                check(first == second, "fingerprint instance cached");
                check(first.equals(second), "fingerprint equal");
                check(first.length() == 64, "sha256 length");
                for (int i = 0; i < first.length(); i++) {
                    char c = first.charAt(i);
                    check((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'), "lowercase hex");
                }
                check(first.equals(record().queryFingerprint()), "equal across instances");
                StoredResolution differentModifiers = new StoredResolution(IDENTITY, ECHO, POLICY, Modifier.PUBLIC, 0);
                check(!first.equals(differentModifiers.queryFingerprint()), "modifiers included in fingerprint");
            });
            run("receipt_store_delete_clear_and_write_all", () -> {
                MemoryReceiptStore mem = new MemoryReceiptStore(3);
                Map<String, byte[]> batch = new LinkedHashMap<>();
                batch.put("k1", new byte[]{1}); batch.put("k2", new byte[]{2}); batch.put("k3", new byte[]{3});
                mem.writeAll(batch);
                check(mem.read("k1").isPresent() && mem.read("k3").isPresent(), "mem writeAll");
                check(mem.delete("k2") && !mem.delete("k2"), "mem delete");
                check(!mem.read("k2").isPresent(), "mem deleted");
                mem.clear();
                check(!mem.read("k1").isPresent() && !mem.read("k3").isPresent(), "mem clear");
                // Validation failure in writeAll does not partially mutate store.
                mem.write("keep", new byte[]{9});
                Map<String, byte[]> invalidBatch = new LinkedHashMap<>();
                invalidBatch.put("good", new byte[]{1});
                invalidBatch.put("bad\uD800", new byte[]{2});
                reject(() -> mem.writeAll(invalidBatch));
                check(mem.read("keep").isPresent() && !mem.read("good").isPresent(), "mem atomic validation");

                try (TempPath temp = tempDirectory(output, "file-store-ops-")) {
                    Path dir = temp.path;
                    FileReceiptStore fs = new FileReceiptStore(dir, 2);
                    Map<String, byte[]> fsBatch = new LinkedHashMap<>();
                    fsBatch.put("a", new byte[]{1, 2}); fsBatch.put("b", new byte[]{3, 4});
                    fs.writeAll(fsBatch);
                    check(fs.read("a").isPresent() && fs.read("b").isPresent(), "file writeAll");
                    check(fs.delete("a") && !fs.delete("a"), "file delete frees slot");
                    fs.write("c", new byte[]{5});
                    check(fs.read("c").isPresent(), "slot reclaimed after delete");
                    fs.clear();
                    check(!fs.read("b").isPresent() && !fs.read("c").isPresent(), "file clear");
                    fs.write("d", new byte[]{6});
                    check(fs.read("d").isPresent(), "write after clear");
                    Map<String, byte[]> overCap = new LinkedHashMap<>();
                    overCap.put("x1", new byte[]{1}); overCap.put("x2", new byte[]{2});
                    reject(IOException.class, () -> fs.writeAll(overCap));
                    check(!fs.read("x1").isPresent(), "upfront capacity check avoids partial writes");
                    // Existing directory at hashed path causes upfront rejection with zero partial writes.
                    String dirKey = "dir-collision";
                    Path fakeDir = dir.resolve(CodeIdentities.sha256(dirKey.getBytes(StandardCharsets.UTF_8)) + ".json");
                    Files.createDirectory(fakeDir);
                    Map<String, byte[]> mixedDir = new LinkedHashMap<>();
                    mixedDir.put("good-key", new byte[]{7});
                    mixedDir.put(dirKey, new byte[]{8});
                    reject(IOException.class, () -> fs.writeAll(mixedDir));
                    check(!fs.read("good-key").isPresent(), "upfront non-regular check avoids partial writes");
                    Files.delete(fakeDir);
                }
                // Legacy custom ReceiptStore implementing only read/write inherits compatible default methods.
                Map<String, byte[]> backing = new LinkedHashMap<>();
                io.github.jichuo1.meguviz.ref.spi.ReceiptStore legacy = new io.github.jichuo1.meguviz.ref.spi.ReceiptStore() {
                    @Override public java.util.Optional<byte[]> read(String key) { return java.util.Optional.ofNullable(backing.get(key)); }
                    @Override public void write(String key, byte[] record) throws IOException {
                        if ("fail".equals(key)) throw new IOException("legacy write failed");
                        backing.put(key, record.clone());
                    }
                };
                reject(UnsupportedOperationException.class, () -> legacy.delete("k"));
                reject(UnsupportedOperationException.class, () -> legacy.clear());
                reject(NullPointerException.class, () -> legacy.writeAll(null));
                Map<String, byte[]> legacyBatch = new LinkedHashMap<>();
                legacyBatch.put("a", new byte[]{1}); legacyBatch.put("b", new byte[]{2});
                legacy.writeAll(legacyBatch);
                check(legacy.read("a").isPresent() && legacy.read("b").isPresent(), "default writeAll delegates to write");
                Map<String, byte[]> interruptedBatch = new LinkedHashMap<>();
                interruptedBatch.put("prefix", new byte[]{7});
                interruptedBatch.put("fail", new byte[]{8});
                interruptedBatch.put("suffix", new byte[]{9});
                IOException partial = reject(IOException.class, () -> legacy.writeAll(interruptedBatch));
                check("legacy write failed".equals(partial.getMessage()), "default writeAll preserves write failure");
                check(Arrays.equals(new byte[]{7}, legacy.read("prefix").get()), "default writeAll retains written prefix");
                check(!legacy.read("fail").isPresent() && !legacy.read("suffix").isPresent(), "default writeAll stops at failure");
                check(legacy.read("a").isPresent() && legacy.read("b").isPresent(), "default writeAll preserves previous records");
            });
            run("file_store_batch_failure_keeps_prefix_and_recovers_capacity", () -> {
                try (TempPath temp = tempDirectory(output, "file-batch-failure-")) {
                    Path dir = temp.path;
                    FileReceiptStore store = new FileReceiptStore(dir, 4);
                    store.write("keep", new byte[]{9});
                    Path blocked = dir.resolve(CodeIdentities.sha256("blocked".getBytes(StandardCharsets.UTF_8)) + ".json");
                    // Change the second target after its validation, while the last value is copied.
                    // This test-only fixture deliberately violates directory exclusivity without a timing race.
                    Set<Map.Entry<String, byte[]>> ordered = new LinkedHashSet<>();
                    ordered.add(new AbstractMap.SimpleImmutableEntry<>("prefix", new byte[]{1}));
                    ordered.add(new AbstractMap.SimpleImmutableEntry<>("blocked", new byte[]{2}));
                    ordered.add(new AbstractMap.SimpleImmutableEntry<String, byte[]>("suffix", new byte[]{3}) {
                        @Override public byte[] getValue() {
                            try { Files.createDirectory(blocked); }
                            catch (IOException failure) { throw new UncheckedIOException(failure); }
                            return super.getValue();
                        }
                    });
                    Map<String, byte[]> batch = new AbstractMap<String, byte[]>() {
                        @Override public Set<Map.Entry<String, byte[]>> entrySet() { return ordered; }
                    };
                    IOException failure = reject(IOException.class, () -> store.writeAll(batch));
                    check("Non-regular record rejected".equals(failure.getMessage()), "second target rejected during write");
                    check(Files.isDirectory(blocked, LinkOption.NOFOLLOW_LINKS), "fault target preserved");
                    check(Arrays.equals(new byte[]{9}, store.read("keep").get()), "existing record preserved");
                    check(Arrays.equals(new byte[]{1}, store.read("prefix").get()), "successful prefix persisted");
                    check(!store.read("suffix").isPresent(), "later record not written");
                    Files.delete(blocked);
                    check(!store.read("blocked").isPresent(), "failed record absent");
                    store.write("blocked", new byte[]{2});
                    store.write("suffix", new byte[]{3});
                    IOException full = reject(IOException.class, () -> store.write("overflow", new byte[]{4}));
                    check("store capacity reached".equals(full.getMessage()), "capacity after partial batch and retry");
                    FileReceiptStore reopened = new FileReceiptStore(dir, 4);
                    check(Arrays.equals(new byte[]{9}, reopened.read("keep").get()), "existing record survives reopen");
                    check(Arrays.equals(new byte[]{1}, reopened.read("prefix").get()), "prefix survives reopen");
                    check(Arrays.equals(new byte[]{2}, reopened.read("blocked").get()), "retry survives reopen");
                    check(Arrays.equals(new byte[]{3}, reopened.read("suffix").get()), "suffix survives reopen");
                    check(!reopened.read("overflow").isPresent(), "overflow absent after reopen");
                }
            });
            run("receipt_files_failed_atomic_move_cleans_temporary_file", () -> {
                try (TempPath temp = tempDirectory(output, "receipt-move-failure-")) {
                    Path dir = temp.path;
                    Path target = Files.createDirectory(dir.resolve("occupied"));
                    Path marker = Files.write(target.resolve("marker"), new byte[]{7, 8});
                    // Use the shared replacement primitive directly so the store's preflight cannot reject first.
                    reject(IOException.class, () -> ReceiptFiles.replace(dir, target, new byte[]{1, 2}, ".receipt-"));
                    check(Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS), "occupied directory preserved");
                    check(Arrays.equals(new byte[]{7, 8}, Files.readAllBytes(marker)), "marker preserved");
                    try (Stream<Path> files = Files.list(dir)) {
                        check(files.allMatch(target::equals), "temporary file removed after failed replacement");
                    }
                    Files.delete(marker);
                    Files.delete(target);
                    ReceiptFiles.replace(dir, target, new byte[]{3}, ".receipt-");
                    check(Arrays.equals(new byte[]{3}, Files.readAllBytes(target)), "replacement succeeds after recovery");
                    try (Stream<Path> files = Files.list(dir)) {
                        check(files.allMatch(target::equals), "no temporary file after successful retry");
                    }
                }
            });
            run("compact_file_receipt_store_batch_lru_reopen_and_corruption", () -> {
                try (TempPath temp = tempDirectory(output, "compact-store-")) {
                    Path dir = temp.path;
                    CompactFileReceiptStore store = new CompactFileReceiptStore(dir, 3);
                    Map<String, byte[]> batch = new LinkedHashMap<>();
                    byte[] encoded = ReceiptJson.encode(record());
                    batch.put("k1", encoded); batch.put("k2", new byte[]{2, 3}); batch.put("k3", new byte[]{4, 5});
                    store.writeAll(batch);
                    check(store.size() == 3, "compact size 3");
                    check(Arrays.equals(encoded, store.read("k1").get()), "compact read k1");
                    // Touch k1 so k2 becomes eldest; adding k4 evicts k2 (LRU).
                    store.write("k4", new byte[]{6, 7});
                    check(store.size() == 3 && store.read("k1").isPresent() && !store.read("k2").isPresent() && store.read("k4").isPresent(), "compact LRU eviction");
                    // Verify accessOrder=true survived entries=next replacement: read k3 -> k1 becomes eldest -> k5 evicts k1!
                    check(store.read("k3").isPresent(), "touch k3");
                    store.read("k4");
                    store.write("k5", new byte[]{8, 9});
                    check(!store.read("k1").isPresent() && store.read("k3").isPresent() && store.read("k4").isPresent() && store.read("k5").isPresent(), "compact preserves access-order after write");
                    store.write("k1", encoded); // evicts k3; k1 back for reopen test
                    // Reopen in fresh instance and restore via PersistentResolutions.
                    CompactFileReceiptStore reopened = new CompactFileReceiptStore(dir, 3);
                    check(reopened.size() == 3 && Arrays.equals(encoded, reopened.read("k1").get()), "reopened snapshot");
                    try (CodeScope scope = CodeScope.open(Target.class.getClassLoader())) {
                        PersistentResolutions.LoadResult lr = PersistentResolutions.restore(reopened, "k1", IDENTITY, POLICY, Target.class.getClassLoader(), scope);
                        check(lr.status() == PersistentResolutions.Status.REBOUND, "compact persistent restore");
                    }
                    check(reopened.delete("k4") && !reopened.delete("k4") && reopened.size() == 2, "compact delete");
                    reopened.clear();
                    check(reopened.size() == 0 && !reopened.read("k1").isPresent(), "compact clear");
                    // Strict fail-closed mode rejects capacity overflow without evicting.
                    CompactFileReceiptStore strict = new CompactFileReceiptStore(dir, 1, false);
                    strict.write("only", new byte[]{1});
                    reject(IOException.class, () -> strict.write("second", new byte[]{2}));
                    check(strict.read("only").isPresent(), "strict preserved");
                    Path snap = dir.resolve("receipts.mvxr");
                    byte[] beforeRejectedBatch = Files.readAllBytes(snap);
                    Map<String, byte[]> oversizedBatch = new LinkedHashMap<>();
                    oversizedBatch.put("only", new byte[]{8});
                    oversizedBatch.put("extra", new byte[]{9});
                    IOException capacity = reject(IOException.class, () -> strict.writeAll(oversizedBatch));
                    check("store capacity reached".equals(capacity.getMessage()), "strict batch capacity reason");
                    check(strict.size() == 1 && Arrays.equals(new byte[]{1}, strict.read("only").get())
                            && !strict.read("extra").isPresent(), "strict rejected batch preserves memory");
                    check(Arrays.equals(beforeRejectedBatch, Files.readAllBytes(snap)), "strict rejected batch preserves snapshot bytes");
                    CompactFileReceiptStore afterRejection = new CompactFileReceiptStore(dir, 1, false);
                    check(afterRejection.size() == 1 && Arrays.equals(new byte[]{1}, afterRejection.read("only").get()), "strict rejected batch survives reopen");
                    // Corrupt snapshot byte triggers fail-closed IOException on reopen.
                    byte[] raw = Files.readAllBytes(snap);
                    raw[raw.length - 1] ^= 0x55;
                    Files.write(snap, raw);
                    reject(IOException.class, () -> new CompactFileReceiptStore(dir, 1));
                }
            });
            run("file_stores_smaller_capacity_leftovers_and_non_regular_read", () -> {
                try (TempPath temp = tempDirectory(output, "store-reopen-")) {
                    Path root = temp.path;
                    Path fileDir = root.resolve("file");
                    FileReceiptStore larger = new FileReceiptStore(fileDir, 3);
                    for (String key : Arrays.asList("k1", "k2", "k3")) larger.write(key, new byte[]{1});
                    Path fileLeftover = Files.write(fileDir.resolve(".receipt-abc.tmp"), new byte[]{1});
                    FileReceiptStore smaller = new FileReceiptStore(fileDir, 2);
                    check(!Files.exists(fileLeftover), "file leftover removed");
                    reject(IOException.class, () -> smaller.write("k4", new byte[]{4}));
                    check(smaller.delete("k1"), "delete from over-full store");
                    reject(IOException.class, () -> smaller.write("k4", new byte[]{4}));
                    check(smaller.delete("k2"), "delete below capacity");
                    smaller.write("k4", new byte[]{4});
                    check(smaller.read("k3").isPresent() && smaller.read("k4").isPresent(), "admitted below capacity");
                    Files.createDirectory(fileDir.resolve(CodeIdentities.sha256("dir".getBytes(StandardCharsets.UTF_8)) + ".json"));
                    IOException nonRegular = reject(IOException.class, () -> smaller.read("dir"));
                    check("Non-regular record rejected".equals(nonRegular.getMessage()), "non-regular read message");

                    Path compactDir = root.resolve("compact");
                    CompactFileReceiptStore full = new CompactFileReceiptStore(compactDir, 3);
                    for (String key : Arrays.asList("k1", "k2", "k3")) full.write(key, new byte[]{1});
                    Path compactLeftover = Files.write(compactDir.resolve(".receipts-abc.tmp"), new byte[]{1});
                    reject(IOException.class, () -> new CompactFileReceiptStore(compactDir, 2, false));
                    check(!Files.exists(compactLeftover), "compact leftover removed");
                    // Opening with a smaller capacity changes only this instance until a successful mutation.
                    Path snapshot = compactDir.resolve("receipts.mvxr");
                    byte[] originalSnapshot = Files.readAllBytes(snapshot);
                    CompactFileReceiptStore preview = new CompactFileReceiptStore(compactDir, 2);
                    check(preview.size() == 2 && !preview.read("k1").isPresent(), "smaller read-only view");
                    check(Arrays.equals(originalSnapshot, Files.readAllBytes(snapshot)), "read-only shrink preserves snapshot bytes");
                    CompactFileReceiptStore unchanged = new CompactFileReceiptStore(compactDir, 3, false);
                    check(unchanged.size() == 3 && unchanged.read("k1").isPresent()
                            && unchanged.read("k2").isPresent() && unchanged.read("k3").isPresent(), "read-only shrink does not persist eviction");
                    CompactFileReceiptStore shrunk = new CompactFileReceiptStore(compactDir, 2);
                    check(shrunk.size() == 2 && !shrunk.read("k1").isPresent(), "eldest dropped on smaller capacity");
                    check(shrunk.read("k2").isPresent() && shrunk.read("k3").isPresent(), "newest kept on smaller capacity");
                    shrunk.write("k4", new byte[]{4});
                    CompactFileReceiptStore strict = new CompactFileReceiptStore(compactDir, 2, false);
                    check(strict.size() == 2 && strict.read("k3").isPresent() && strict.read("k4").isPresent(), "shrunk snapshot persisted");
                }
            });
            run("independent_verifier_direct_exact_and_missing_param_fallback", () -> {
                ClassLoader loader = DiagnosticsContractTest.class.getClassLoader();
                MemberDescriptor missingParam = MemberDescriptor.method(Target.class.getName(), "nonexistent", "V", "Lno/such/MissingParam;");
                check(IndependentVerifier.verify(loader, missingParam, 0, 0) == IndependentVerifier.Status.MISMATCH, "missing param class falls back cleanly to MISMATCH");
                reject(NullPointerException.class, () -> IndependentVerifier.verify(loader, null, 0, 0));
            });
        } catch (Throwable failure) {
            boolean interrupted = Thread.interrupted();
            try {
                Files.write(output, ("<testsuite name=\"DiagnosticsContractTest\" tests=\"" + (tests + 1) + "\" failures=\"1\">" + cases
                        + "<testcase name=\"" + escape(currentTest) + "\"><failure>" + escape(failure.toString())
                        + "</failure></testcase></testsuite>").getBytes(StandardCharsets.UTF_8));
            } catch (Throwable reportFailure) {
                if (reportFailure != failure) failure.addSuppressed(reportFailure);
            } finally {
                if (interrupted || failure instanceof InterruptedException) Thread.currentThread().interrupt();
            }
            throw failure;
        }
        Files.write(output, ("<testsuite name=\"DiagnosticsContractTest\" tests=\"" + tests + "\" failures=\"0\" errors=\"0\" skipped=\"0\">" + cases + "</testsuite>\n").getBytes(StandardCharsets.UTF_8));
        System.out.println("DiagnosticsContractTest: " + tests + " tests passed");
    }
    private static void child(Path directory, String key) throws Exception {
        try (CodeScope scope = CodeScope.open(Target.class.getClassLoader())) {
            PersistentResolutions.LoadResult loaded = PersistentResolutions.restore(new FileReceiptStore(directory, 2), key, IDENTITY, POLICY, Target.class.getClassLoader(), scope);
            check(loaded.status() == PersistentResolutions.Status.REBOUND, "child rebound");
            check(scope.bindMethod(loaded.resolution().get().requireSingle()).invoke(new Target(), new Object[]{"child"}).equals("child"), "child invoke");
            System.out.println("separate-process exact descriptor rebound and invoked");
        }
    }
    private static StoredResolution record() { return new StoredResolution(IDENTITY, ECHO, POLICY, java.lang.reflect.Modifier.PUBLIC, java.lang.reflect.Modifier.STATIC); }
    private static void run(String name, Checked action) throws Exception {
        currentTest = name;
        action.run();
        cases.append("<testcase name=\"").append(escape(name)).append("\"/>");
        tests++;
    }
    private static void check(boolean condition, String detail) { if (!condition) throw new AssertionError(detail); }
    private static void reject(Checked action) throws Exception { try { action.run(); throw new AssertionError("expected rejection"); } catch (IllegalArgumentException expected) { } }
    private static <T extends Throwable> T reject(Class<T> type, Checked action) throws Exception {
        try {
            action.run();
            throw new AssertionError("expected " + type.getSimpleName());
        } catch (Throwable failure) {
            if (type.isInstance(failure)) return type.cast(failure);
            throw new AssertionError("expected " + type.getSimpleName() + " but got " + failure, failure);
        }
    }
    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }
    private static TempPath tempDirectory(Path output, String prefix) throws IOException {
        return new TempPath(Files.createTempDirectory(output.toAbsolutePath().getParent(), prefix));
    }
    private static final class TempPath implements Closeable {
        final Path path;
        private Process child;

        TempPath(Path path) { this.path = path; }

        void runChild(ProcessBuilder builder) throws IOException, InterruptedException {
            child = builder.start();
            check(child.waitFor(30, TimeUnit.SECONDS), "child timeout");
            check(child.exitValue() == 0, "child exit " + child.exitValue());
        }

        @Override public void close() throws IOException {
            boolean interrupted = Thread.interrupted();
            try {
                if (child != null && child.isAlive()) {
                    child.destroyForcibly();
                    // Repeated interrupts must not restart the termination budget.
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (child.isAlive()) {
                        long remaining = deadline - System.nanoTime();
                        if (remaining <= 0) throw new IOException("child still alive; retained " + path);
                        try {
                            if (child.waitFor(remaining, TimeUnit.NANOSECONDS)) break;
                        } catch (InterruptedException retry) {
                            interrupted = true;
                        }
                    }
                }
                deleteRecursively(path);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }
    private static void deleteRecursively(Path directory) throws IOException {
        if (directory == null || !Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(directory)) {
            paths = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        IOException failure = null;
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                if (failure == null) failure = e;
                else failure.addSuppressed(e);
            }
        }
        if (failure != null) throw failure;
    }
    private static String escape(String value) {
        StringBuilder xml = new StringBuilder(value.length());
        for (int i = 0; i < value.length();) {
            int c = value.codePointAt(i);
            i += Character.charCount(c);
            switch (c) {
                case '&': xml.append("&amp;"); break;
                case '<': xml.append("&lt;"); break;
                case '>': xml.append("&gt;"); break;
                case '"': xml.append("&quot;"); break;
                case '\'': xml.append("&apos;"); break;
                case '\t': case '\n': case '\r': xml.append("&#").append(c).append(';'); break;
                default:
                    // XML 1.0 excludes control characters and unpaired surrogates.
                    if ((c >= 0x20 && c <= 0xd7ff) || (c >= 0xe000 && c <= 0xfffd) || c >= 0x10000) xml.appendCodePoint(c);
                    else xml.append('\ufffd');
            }
        }
        return xml.toString();
    }
}
