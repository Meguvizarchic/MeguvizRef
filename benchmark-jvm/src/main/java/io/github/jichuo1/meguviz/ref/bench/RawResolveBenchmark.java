// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.bench;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.scope.RawResolution;
import java.lang.reflect.Member;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/** Raw resolution without binding slots. Fresh-scope measurements include opening and closing the scope. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Benchmark)
public class RawResolveBenchmark {
    static final ClassLoader LOADER = WideTarget.class.getClassLoader();
    static final QuerySpec WHOLE_TABLE = QuerySpec.builder(WideTarget.class, MemberKind.METHOD)
            .selection(Selection.ALL).build();
    static final CodeScope.Options NO_RAW_CACHE = CodeScope.Options.defaults().withRawCache(false);
    final QuerySpec bridgeAll = QuerySpec.builder(WideTarget.class, MemberKind.METHOD).name("pick").selection(Selection.ALL)
            .resultLimit(4096).bridge(false).synthetic(false).parameterCount(1).build();
    final QuerySpec[] session = new QuerySpec[8];

    @Setup
    public void setUp() throws Exception {
        for (int i = 0; i < session.length; i++) {
            int index = 10 + i * 17;
            session[i] = QuerySpec.builder(WideTarget.class, MemberKind.METHOD).name(String.format("m%03d", index))
                    .selection(Selection.ALL).parameterCount(index % 4).bridge(false).synthetic(false).build();
        }
        try (CodeScope probe = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
            verifyWholeTable(probe.resolveRaw(WHOLE_TABLE));
            if (probe.resolveRaw(bridgeAll).members().size() != 3) throw new AssertionError("pick overload fixture");
            for (QuerySpec query : session) {
                if (probe.resolveRaw(query).members().size() != 1) throw new AssertionError(query.summary());
            }
        }
    }

    private static void verifyWholeTable(RawResolution result) {
        int expected = WideTarget.class.getDeclaredMethods().length;
        if (expected < 3 || result.status() != ResolutionStatus.ALL_MATCHES || result.members().size() != expected
                || result.receipt().coverage().inspected() != expected || !result.receipt().coverage().complete()) {
            throw new AssertionError("incomplete whole-table fixture");
        }
    }

    /** One scope per worker, reused across invocations. No cross-thread sharing or completed-result cache. */
    @State(Scope.Thread)
    public static class WarmTable {
        CodeScope scope;

        @Setup
        public void setUp() throws Exception {
            scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE);
            verifyWholeTable(scope.resolveRaw(WHOLE_TABLE));
            if (scope.diagnostics().get("schemas") != 0L) throw new AssertionError("schemas on first read");
            verifyWholeTable(scope.resolveRaw(WHOLE_TABLE));
            var diagnostics = scope.diagnostics();
            if (diagnostics.get("cacheHits") != 0L || diagnostics.get("cachedQueries") != 0L
                    || diagnostics.get("bindings") != 0L || diagnostics.get("schemas") != WideTarget.class.getDeclaredMethods().length) {
                throw new AssertionError("unexpected warm table state: " + diagnostics);
            }
        }

        @TearDown
        public void tearDown() { scope.close(); }
    }

    @Benchmark
    public CodeScope rawScopeOpenClose() {
        CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE);
        scope.close();
        return scope;
    }

    @Benchmark
    public RawResolution wholeTableRawFreshScope() throws Exception {
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
            return scope.resolveRaw(WHOLE_TABLE);
        }
    }

    /** Independent mixed-type fixture; the historical WideTarget table remains unchanged. */
    @State(Scope.Thread)
    public static class MixedTable {
        QuerySpec query;

        @Setup
        public void verify() throws Exception {
            Class<?> owner = DescriptorBenchmark.MixedTarget.class;
            query = QuerySpec.builder(owner, MemberKind.METHOD).selection(Selection.ALL).build();
            try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
                RawResolution result = scope.resolveRaw(query);
                if (owner.getDeclaredMethods().length != 5 || result.members().size() != 5
                        || result.status() != ResolutionStatus.ALL_MATCHES
                        || !result.receipt().coverage().complete() || result.receipt().coverage().inspected() != 5) {
                    throw new AssertionError("mixed table coverage");
                }
                var descriptors = result.receipt().descriptors();
                if (descriptors.size() != result.members().size()) throw new AssertionError("mixed receipt size");
                java.util.Set<String> signatures = new java.util.HashSet<>();
                for (int i = 0; i < descriptors.size(); i++) {
                    MemberDescriptor descriptor = descriptors.get(i);
                    if (!descriptor.equals(MemberDescriptor.from(result.members().get(i)))) {
                        throw new AssertionError("mixed receipt order at " + i);
                    }
                    signatures.add(descriptor.signature());
                }
                String prefix = owner.getName() + "#";
                for (String signature : new String[]{"pair(Ljava/lang/String;I)V", "pairArray([[ILjava/lang/String;)V",
                        "triple(JLjava/lang/String;[I)V", "larger(ILjava/lang/Object;[Ljava/lang/String;D)V",
                        "largeEight(ILjava/lang/String;[IJLjava/lang/Object;[Ljava/lang/String;D[B)V"}) {
                    if (!signatures.contains(prefix + signature)) throw new AssertionError(signature);
                }
            }
        }
    }

    @Benchmark
    public RawResolution wholeTableMixedFreshScope(MixedTable state) throws Exception {
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
            return scope.resolveRaw(state.query);
        }
    }

    @Benchmark
    public RawResolution wholeTableRawSharedScope(WarmTable state) throws Exception {
        return state.scope.resolveRaw(WHOLE_TABLE);
    }

    /** Combined cost of first enumeration and schema construction on the second read, including scope lifetime. */
    @Benchmark
    public int wholeTableRawFirstTwoReads() throws Exception {
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
            int first = scope.resolveRaw(WHOLE_TABLE).members().size();
            return first + scope.resolveRaw(WHOLE_TABLE).members().size();
        }
    }

    @Benchmark
    public int bridgeAllRawFreshScope() throws Exception {
        int total = 0;
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) { for (Member member : scope.resolveRaw(bridgeAll).members()) total += member.getModifiers(); }
        return total;
    }

    @Benchmark
    public int sessionEightQueriesRaw() throws Exception {
        int total = 0;
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, NO_RAW_CACHE)) {
            for (QuerySpec query : session) for (Member member : scope.resolveRaw(query).members()) total += member.getModifiers();
        }
        return total;
    }
}
