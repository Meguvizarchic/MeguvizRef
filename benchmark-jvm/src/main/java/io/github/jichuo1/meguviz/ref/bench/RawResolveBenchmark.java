// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.bench;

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
