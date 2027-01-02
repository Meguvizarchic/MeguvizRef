// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.AccessPolicy;
import io.github.jichuo1.meguviz.ref.api.query.Hierarchy;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionResult;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.runtime.invoke.MethodPlan;
import io.github.jichuo1.meguviz.ref.runtime.invoke.StalePlanException;
import io.github.jichuo1.meguviz.ref.runtime.resolve.MethodSchema;
import io.github.jichuo1.meguviz.ref.runtime.resolve.ReflectionResolver;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.scope.RawResolution;
import io.github.jichuo1.meguviz.ref.spi.CandidateBatch;
import io.github.jichuo1.meguviz.ref.spi.CandidateProvider;
import io.github.jichuo1.meguviz.ref.spi.CandidateRequest;
import io.github.jichuo1.meguviz.ref.spi.ProviderDescriptor;
import io.github.jichuo1.meguviz.ref.spi.ProviderRegistry;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/** Focused regression contracts for P0/P1 resolver, scope cache, epoch, and concurrency hardening. */
public final class HardeningOptimizationContractTest {
    private static final ClassLoader LOADER = HardeningOptimizationContractTest.class.getClassLoader();
    private static final CodeIdentity IDENTITY_V1 = CodeIdentity.strong(
            Collections.singletonMap("apk", "a".repeat(64)), "config-v1", QuerySpec.RULE_VERSION);
    private static final CodeIdentity IDENTITY_V2 = CodeIdentity.strong(
            Collections.singletonMap("apk", "b".repeat(64)), "config-v2", QuerySpec.RULE_VERSION);

    public static class PublicBase {
        public Object cov() { return "base"; }
        public String greet(String name) { return "hi:" + name; }
        public static Object hiddenStatic() { return "base"; }
        public static int sameReturnStatic() { return 1; }
    }

    public static final class PublicSub extends PublicBase {
        private int secretField = 42;
        @Override public String cov() { return "sub"; }
        public static String hiddenStatic() { return "sub"; }
        public static int sameReturnStatic() { return 2; }
        private int secretValue() { return secretField; }
        public int m0() { return 0; }
        public int m1(int a) { return a; }
        public int m2(int a, int b) { return a + b; }
        public int m3(int a, int b, int c) { return a + b + c; }
        public int m4(int a, int b, int c, int d) { return a + b + c + d; }
    }

    public abstract static class AbstractBase {
        public abstract String abstractMethod();
    }

    public interface IfaceA { String pick(); }
    public interface IfaceB { String pick(); }
    public interface IfaceSub extends IfaceA, IfaceB { }

    private static int tests, failures;

    public static void main(String[] args) throws Exception {
        test("recent-table-rebuilds-and-serves-after-eviction-at-full-capacity",
                HardeningOptimizationContractTest::recentTableRebuildsAfterEviction);
        test("negative-cache-isolated-from-positive-cache-and-recent-table",
                HardeningOptimizationContractTest::negativeCacheIsolated);
        test("advance-code-epoch-with-identity-keeps-providers-alive",
                HardeningOptimizationContractTest::advanceCodeEpochWithIdentity);
        test("resolve-raw-try-suppress-populates-raw-cache-after-token-hit",
                HardeningOptimizationContractTest::resolveRawSuppressCachesAfterTokenHit);
        test("exact-covariant-bridge-survives-sibling-linkage-error",
                HardeningOptimizationContractTest::exactCovariantSurvivesSiblingLinkageError);
        test("direct-structural-java-public-fast-path-and-safe-fallbacks",
                HardeningOptimizationContractTest::directStructuralJavaPublic);
        test("schema-lock-split-avoids-classloader-lock-order-deadlock",
                HardeningOptimizationContractTest::schemaLockSplitNoDeadlock);
        test("member-descriptor-from-classes-and-provider-lookups-count",
                HardeningOptimizationContractTest::descriptorFromClassesAndProviderLookups);
        test("raw-negative-cache-isolation-and-try-suppress-empty-hit",
                HardeningOptimizationContractTest::rawNegativeCacheIsolationAndSuppressEmptyHit);
        test("concurrent-schema-and-close-retires-resolver-without-repopulation",
                HardeningOptimizationContractTest::concurrentSchemaAndCloseNoRepopulation);
        System.out.println("TESTS=" + tests + " FAILURES=" + failures);
        if (tests == 0 || failures != 0) throw new AssertionError("hardening contract failures=" + failures);
    }

    private static void recentTableRebuildsAfterEviction() throws Exception {
        Field rtField = field(CodeScope.class, "recentTable");
        try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 16)) {
            List<QuerySpec> queries = new ArrayList<>();
            List<ResolutionResult> results = new ArrayList<>();
            for (int i = 0; i < 18; i++) {
                QuerySpec q = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                        .name("m0").candidateBudget(100 + i).build();
                queries.add(q);
                results.add(scope.resolve(q));
            }
            eq(16L, scope.diagnostics().get("cachedQueries"));
            eq(null, rtField.get(scope));

            // Alternating hits at full capacity (cache.size() == capacity == 16) must rebuild recentTable!
            List<QuerySpec> hot = queries.subList(14, 18);
            List<ResolutionResult> hotResults = results.subList(14, 18);
            for (int i = 0; i < hot.size(); i++) {
                check(scope.resolve(hot.get(i)) == hotResults.get(i), "warm full-cache hit " + i);
            }
            Object rebuilt = rtField.get(scope);
            check(rebuilt != null, "recentTable must rebuild when cache is at full capacity");

            long hitsBefore = scope.diagnostics().get("cacheHits");
            long lookupsBefore = scope.diagnostics().get("lookups");
            for (int round = 0; round < 10; round++) {
                for (int i = 0; i < hot.size(); i++) {
                    check(scope.resolve(hot.get(i)) == hotResults.get(i), "steady-state hot hit " + i);
                }
            }
            eq(hitsBefore + 40L, scope.diagnostics().get("cacheHits"));
            eq(lookupsBefore, scope.diagnostics().get("lookups"));
            check(rtField.get(scope) == rebuilt, "recentTable stays stable during steady-state hits");

            // Another eviction replays touched hot entries into LRU so they survive eviction, then rebuilds again.
            QuerySpec extra = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("m0").candidateBudget(999).build();
            scope.resolve(extra);
            eq(null, rtField.get(scope));
            eq(16L, scope.diagnostics().get("cachedQueries"));

            long lookupsAfterEvict = scope.diagnostics().get("lookups");
            for (int i = 0; i < hot.size(); i++) {
                check(scope.resolve(hot.get(i)) == hotResults.get(i), "hot entry survived eviction " + i);
            }
            eq(lookupsAfterEvict, scope.diagnostics().get("lookups"));
            check(rtField.get(scope) != null, "recentTable rebuilt again after second eviction");
        }
    }

    private static void negativeCacheIsolated() throws Exception {
        CodeScope.Options defaults = CodeScope.Options.defaults();
        eq(512, defaults.negativeCacheCapacity());
        eq(16, defaults.withCapacity(16).negativeCacheCapacity());
        eq(4, defaults.withNegativeCacheCapacity(4).negativeCacheCapacity());
        check(defaults.equals(defaults.withNegativeCacheCapacity(512)), "effective negative capacity equality");
        eq(defaults.hashCode(), defaults.withNegativeCacheCapacity(512).hashCode());
        for (int bad : new int[]{Integer.MIN_VALUE, -1, 0, 1_000_001}) {
            expect(IllegalArgumentException.class, () -> defaults.withNegativeCacheCapacity(bad));
        }

        Field rtField = field(CodeScope.class, "recentTable");
        CodeScope.Options opts = defaults.withCapacity(16).withNegativeCache(true).withNegativeCacheCapacity(4);
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, opts)) {
            List<QuerySpec> positive = new ArrayList<>();
            List<ResolutionResult> positiveResults = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                QuerySpec q = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                        .name("m0").candidateBudget(200 + i).build();
                positive.add(q);
                positiveResults.add(scope.resolve(q));
            }
            // Warm first 4 positive queries into recentTable.
            for (int i = 0; i < 4; i++) {
                check(scope.resolve(positive.get(i)) == positiveResults.get(i), "warm positive " + i);
            }
            Object tableBeforeNegatives = rtField.get(scope);
            check(tableBeforeNegatives != null, "recentTable active before negative probes");

            // Flood 25 distinct missing-symbol probes (both structural and exact).
            List<QuerySpec> misses = new ArrayList<>();
            List<ResolutionResult> missResults = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                QuerySpec miss = QuerySpec.exactMethod(PublicSub.class, "missingMethod_" + i, void.class);
                misses.add(miss);
                ResolutionResult r = scope.resolve(miss);
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, r.status());
                missResults.add(r);
            }
            for (int i = 0; i < 5; i++) {
                QuerySpec exactMiss = QuerySpec.exact(MemberDescriptor.method(
                        PublicSub.class.getName(), "missingExact_" + i, "V"));
                misses.add(exactMiss);
                ResolutionResult r = scope.resolve(exactMiss);
                eq(ResolutionStatus.UNAVAILABLE, r.status());
                missResults.add(r);
            }

            // recentTable must be completely untouched and ALL 12 positive entries must still be cached!
            check(rtField.get(scope) == tableBeforeNegatives, "negative probes must never disable or churn recentTable");
            eq(16L, scope.diagnostics().get("cachedQueries")); // 12 positive + 4 negative (capped at negativeCacheCapacity=4)

            long lookupsBeforePositive = scope.diagnostics().get("lookups");
            for (int i = 0; i < positive.size(); i++) {
                check(scope.resolve(positive.get(i)) == positiveResults.get(i), "positive entry preserved " + i);
            }
            eq(lookupsBeforePositive, scope.diagnostics().get("lookups"));

            // Most recent 4 negative probes hit isolated negativeCacheMap; oldest negative probe was evicted.
            long lookupsBeforeRecentMiss = scope.diagnostics().get("lookups");
            for (int i = misses.size() - 4; i < misses.size(); i++) {
                check(scope.resolve(misses.get(i)) == missResults.get(i), "recent negative cached " + i);
            }
            eq(lookupsBeforeRecentMiss, scope.diagnostics().get("lookups"));

            ResolutionResult recomputedOldest = scope.resolve(misses.get(0));
            check(recomputedOldest != missResults.get(0), "oldest negative evicted by isolated LRU budget");
            eq(lookupsBeforeRecentMiss + 1L, scope.diagnostics().get("lookups"));

            scope.advanceCodeEpoch("clear isolated caches");
            eq(0L, scope.diagnostics().get("cachedQueries"));
        }
    }

    private static void advanceCodeEpochWithIdentity() throws Exception {
        AtomicReference<String> batchFingerprint = new AtomicReference<>(IDENTITY_V1.fingerprint());
        MemberDescriptor m0 = MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m0"));
        CandidateProvider provider = new CandidateProvider() {
            @Override public ProviderDescriptor descriptor() {
                return new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList());
            }
            @Override public CandidateBatch discover(CandidateRequest request) {
                return new CandidateBatch(Collections.singletonList(m0), batchFingerprint.get(), "fixture", true);
            }
            @Override public void close() { }
        };
        QuerySpec query = QuerySpec.builder(PublicSub.class, MemberKind.METHOD).name("m0").provider("p").build();
        try (CodeScope scope = CodeScope.open(LOADER)) {
            scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY_V1);

            MethodPlan plan0 = scope.bindMethod(scope.resolve(query).requireSingle());
            eq(0, plan0.call0(new PublicSub()));

            expect(IllegalArgumentException.class, () -> scope.advanceCodeEpoch("", IDENTITY_V2));
            expect(NullPointerException.class, () -> scope.advanceCodeEpoch("reload", null));
            expect(IllegalArgumentException.class, () -> scope.advanceCodeEpoch("reload", CodeIdentity.unverified("c", "r")));
            expect(IllegalArgumentException.class, () -> scope.advanceCodeEpoch("reload",
                    CodeIdentity.weak(Collections.singletonMap("apk", "hint"), "c", "r")));

            scope.advanceCodeEpoch("hot-reload", IDENTITY_V2);
            eq(1L, scope.codeEpoch());
            expect(StalePlanException.class, () -> plan0.call0(new PublicSub()));

            // Provider still serving old fingerprint is detected as STALE (not UNAVAILABLE!).
            ResolutionResult stale = scope.resolve(query);
            eq(ResolutionStatus.STALE, stale.status());
            eq("provider_code_identity_mismatch", stale.receipt().reason());

            // Once provider serves new fingerprint, resolution succeeds cleanly at epoch 1.
            batchFingerprint.set(IDENTITY_V2.fingerprint());
            ResolutionResult resolved = scope.resolve(query);
            eq(ResolutionStatus.RESOLVED, resolved.status());
            eq(1L, resolved.requireSingle().codeEpoch());
            eq(0, scope.bindMethod(resolved.requireSingle()).call0(new PublicSub()));

            // 1-arg advanceCodeEpoch continues to require a new content identity (clears fingerprint).
            scope.advanceCodeEpoch("drop-identity");
            ResolutionResult missingIdentity = scope.resolve(query);
            eq(ResolutionStatus.UNAVAILABLE, missingIdentity.status());
            eq("provider_or_code_identity_missing", missingIdentity.receipt().reason());

            // Closed scope must reject 2-arg advanceCodeEpoch with StalePlanException.
            scope.close();
            expect(StalePlanException.class, () -> scope.advanceCodeEpoch("after-close", IDENTITY_V2));
        }
    }

    private static void resolveRawSuppressCachesAfterTokenHit() throws Exception {
        CodeScope.Options opts = CodeScope.Options.defaults()
                .withAccessPolicy(AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS)
                .withRawCache(true);
        QuerySpec query = QuerySpec.exactMethod(PublicSub.class, "secretValue", int.class);
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, opts)) {
            // Populate token cache first.
            ResolutionResult tokenResult = scope.resolve(query);
            eq(ResolutionStatus.RESOLVED, tokenResult.status());
            long lookupsAfterResolve = scope.diagnostics().get("lookups");

            // First resolveRaw hits token cache, prepares access, and must now populate rawCacheMap!
            RawResolution raw1 = scope.resolveRaw(query);
            eq(ResolutionStatus.RESOLVED, raw1.status());
            Method method = (Method) raw1.members().get(0);
            eq(42, method.invoke(new PublicSub()));

            // Second resolveRaw must return the exact cached RawResolution from rawCacheMap.
            long hitsBefore = scope.diagnostics().get("cacheHits");
            RawResolution raw2 = scope.resolveRaw(query);
            check(raw1 == raw2, "TRY_SUPPRESS_JAVA_CHECKS resolveRaw must reuse cached RawResolution");
            eq(hitsBefore + 1L, scope.diagnostics().get("cacheHits"));
            eq(lookupsAfterResolve, scope.diagnostics().get("lookups"));
        }
    }

    private static void exactCovariantSurvivesSiblingLinkageError() throws Exception {
        // 1. Verify exact() covariant-bridge fallback populates and reuses the resolver table cache.
        try (CodeScope scope = CodeScope.open(LOADER)) {
            ResolutionResult real = scope.resolve(QuerySpec.exact(MemberDescriptor.method(
                    PublicSub.class.getName(), "cov", "Ljava/lang/String;")));
            ResolutionResult bridge = scope.resolve(QuerySpec.exact(MemberDescriptor.method(
                    PublicSub.class.getName(), "cov", "Ljava/lang/Object;")));
            eq(ResolutionStatus.RESOLVED, real.status());
            eq(ResolutionStatus.RESOLVED, bridge.status());
            Method realMethod = (Method) scope.exportRaw(real.requireSingle());
            Method bridgeMethod = (Method) scope.exportRaw(bridge.requireSingle());
            eq(String.class, realMethod.getReturnType());
            eq(Object.class, bridgeMethod.getReturnType());
            check(!realMethod.isBridge(), "real covariant method");
            check(bridgeMethod.isBridge(), "bridge covariant method");
            check(memberTables(scope) > 0, "covariant fallback populates resolver table cache");

            Object resolver = field(CodeScope.class, "resolver").get(scope);
            Object lastBefore = field(ReflectionResolver.class, "lastTable").get(resolver);
            check(lastBefore != null, "lastTable populated by covariant fallback");
            Object membersBefore = field(lastBefore.getClass(), "members").get(lastBefore);

            // A subsequent mismatched return-type probe must reuse the cached Member[] without re-enumerating.
            ResolutionResult mismatch = scope.resolve(QuerySpec.exact(MemberDescriptor.method(
                    PublicSub.class.getName(), "cov", "Ljava/lang/Integer;")));
            eq(ResolutionStatus.UNAVAILABLE, mismatch.status());
            eq("method_return_mismatch", mismatch.receipt().reason());
            Object lastAfter = field(ReflectionResolver.class, "lastTable").get(resolver);
            check(field(lastAfter.getClass(), "members").get(lastAfter) == membersBefore,
                    "covariant fallback reused cached Member[] table");
        }

        // 2. Verify missing sibling signature never escapes as an uncaught LinkageError:
        //    on lazy-signature VMs (ART) covariant targets resolve and unmatched returns PARTIAL/candidate_signature_unknown;
        //    on eager-signature VMs (HotSpot) getDeclaredMethod/getDeclaredMethods degrades safely to PARTIAL/signature_linkage_failure.
        Path root = Files.createTempDirectory("meguviz-covariant-linkage-");
        try {
            Path pkg = root.resolve("fixture");
            Files.createDirectories(pkg);
            Path missingParam = pkg.resolve("MissingParam.java");
            Path covBase = pkg.resolve("CovBase.java");
            Path covSub = pkg.resolve("CovSub.java");
            Files.writeString(missingParam, "package fixture; public final class MissingParam {}\n");
            Files.writeString(covBase, "package fixture; public class CovBase { public Object value(Object x) { return x; } }\n");
            Files.writeString(covSub,
                    "package fixture;\n"
                            + "public final class CovSub extends CovBase {\n"
                            + "  public MissingParam value(MissingParam x) { return x; }\n"
                            + "  @Override public String value(Object x) { return \"sub:\" + x; }\n"
                            + "}\n");
            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            check(compiler != null, "JDK compiler available");
            int rc = compiler.run(null, null, null, "-d", root.toString(),
                    missingParam.toString(), covBase.toString(), covSub.toString());
            eq(0, rc);
            Files.delete(pkg.resolve("MissingParam.class"));

            try (URLClassLoader loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, null);
                 CodeScope scope = CodeScope.open(loader)) {
                QuerySpec realQuery = QuerySpec.exact(MemberDescriptor.method(
                        "fixture.CovSub", "value", "Ljava/lang/String;", "Ljava/lang/Object;"));
                QuerySpec bridgeQuery = QuerySpec.exact(MemberDescriptor.method(
                        "fixture.CovSub", "value", "Ljava/lang/Object;", "Ljava/lang/Object;"));
                ResolutionResult real = scope.resolve(realQuery);
                ResolutionResult bridge = scope.resolve(bridgeQuery);
                check(real.status() == ResolutionStatus.RESOLVED || real.status() == ResolutionStatus.PARTIAL,
                        "covariant real degrades safely or resolves: " + real.status());
                check(bridge.status() == ResolutionStatus.RESOLVED || bridge.status() == ResolutionStatus.PARTIAL,
                        "covariant bridge degrades safely or resolves: " + bridge.status());
                if (real.status() == ResolutionStatus.RESOLVED) {
                    eq(String.class, ((Method) scope.exportRaw(real.requireSingle())).getReturnType());
                }
                if (bridge.status() == ResolutionStatus.RESOLVED) {
                    eq(Object.class, ((Method) scope.exportRaw(bridge.requireSingle())).getReturnType());
                }
                ResolutionResult unknown = scope.resolve(QuerySpec.exact(MemberDescriptor.method(
                        "fixture.CovSub", "value", "Ljava/lang/Integer;", "Ljava/lang/Object;")));
                eq(ResolutionStatus.PARTIAL, unknown.status());
                check("candidate_signature_unknown".equals(unknown.receipt().reason())
                        || "signature_linkage_failure".equals(unknown.receipt().reason()),
                        "unmatched with broken sibling reports PARTIAL: " + unknown.receipt().reason());
            }
        } finally {
            deleteTree(root);
        }
    }

    private static void directStructuralJavaPublic() throws Exception {
        try (CodeScope scope = CodeScope.open(LOADER)) {
            QuerySpec typedConcrete = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("greet").parameters(String.class).returns(String.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult greeted = scope.resolve(typedConcrete);
            eq(ResolutionStatus.RESOLVED, greeted.status());
            eq(0, memberTables(scope));
            eq("hi:world", scope.bindMethod(greeted.requireSingle()).call1(new PublicSub(), "world"));

            QuerySpec typedCovariant = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("cov").parameters().returns(String.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult cov = scope.resolve(typedCovariant);
            eq(ResolutionStatus.RESOLVED, cov.status());
            eq(0, memberTables(scope));
            eq(String.class, ((Method) scope.exportRaw(cov.requireSingle())).getReturnType());

            // Requesting the covariant bridge return type falls back cleanly and finds the bridge.
            QuerySpec bridgeQuery = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("cov").parameters().returns(Object.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult bridge = scope.resolve(bridgeQuery);
            eq(ResolutionStatus.RESOLVED, bridge.status());
            check(((Method) scope.exportRaw(bridge.requireSingle())).isBridge(), "bridge resolved via fallback");
        }

        // Hidden public static method with different return type across class hierarchy:
        // untyped JAVA_PUBLIC reports AMBIGUOUS; typed returns(Object.class) falls back and finds PublicBase.hiddenStatic().
        try (CodeScope scope = CodeScope.open(LOADER)) {
            QuerySpec untypedStatic = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("hiddenStatic").parameters()
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            eq(ResolutionStatus.AMBIGUOUS, scope.resolve(untypedStatic).status());

            QuerySpec baseStatic = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("hiddenStatic").parameters().returns(Object.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult baseRes = scope.resolve(baseStatic);
            eq(ResolutionStatus.RESOLVED, baseRes.status());
            eq(PublicBase.class, scope.exportRaw(baseRes.requireSingle()).getDeclaringClass());
        }

        // Same-return-type public static hiding: direct subclass of Object bypasses table; deeper subclass falls back conservatively.
        try (CodeScope scope = CodeScope.open(LOADER)) {
            QuerySpec baseStaticSame = QuerySpec.builder(PublicBase.class, MemberKind.METHOD)
                    .name("sameReturnStatic").parameters().returns(int.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult baseRes = scope.resolve(baseStaticSame);
            eq(ResolutionStatus.RESOLVED, baseRes.status());
            eq(0, memberTables(scope));

            QuerySpec subStaticSame = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .name("sameReturnStatic").parameters().returns(int.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult subRes = scope.resolve(subStaticSame);
            eq(ResolutionStatus.RESOLVED, subRes.status());
            eq(PublicSub.class, scope.exportRaw(subRes.requireSingle()).getDeclaringClass());
            check(memberTables(scope) > 0, "subclass static hiding fell back to structural table");
        }

        // Abstract method on abstract class falls back cleanly to structural().
        try (CodeScope scope = CodeScope.open(LOADER)) {
            QuerySpec abstractQ = QuerySpec.builder(AbstractBase.class, MemberKind.METHOD)
                    .name("abstractMethod").parameters().returns(String.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            ResolutionResult res = scope.resolve(abstractQ);
            eq(ResolutionStatus.RESOLVED, res.status());
            check(memberTables(scope) > 0, "abstract method fell back to structural table");
        }

        // Multi-interface public method with same signature must still report AMBIGUOUS and fall back to table.
        try (CodeScope scope = CodeScope.open(LOADER)) {
            QuerySpec ifaceAmbiguous = QuerySpec.builder(IfaceSub.class, MemberKind.METHOD)
                    .name("pick").parameters().returns(String.class)
                    .hierarchy(Hierarchy.JAVA_PUBLIC).build();
            eq(ResolutionStatus.AMBIGUOUS, scope.resolve(ifaceAmbiguous).status());
            check(memberTables(scope) > 0, "interface owner fell back to structural table");
        }
    }

    private static void schemaLockSplitNoDeadlock() throws Exception {
        Method schemaMethod = ReflectionResolver.class.getDeclaredMethod("schema", java.lang.reflect.Member.class);
        check(!java.lang.reflect.Modifier.isSynchronized(schemaMethod.getModifiers()),
                "ReflectionResolver.schema() must not hold monitor across MethodSchema construction");
        Path root = Files.createTempDirectory("meguviz-schema-lock-");
        try {
            Path pkg = root.resolve("fixture");
            Files.createDirectories(pkg);
            Path lazyParam = pkg.resolve("LazyParam.java");
            Path lazyOwner = pkg.resolve("LazyOwner.java");
            Files.writeString(lazyParam, "package fixture; public final class LazyParam {}\n");
            Files.writeString(lazyOwner, "package fixture; public final class LazyOwner { public void accept(LazyParam p) {} }\n");
            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            check(compiler != null, "JDK compiler available");
            eq(0, compiler.run(null, null, null, "-d", root.toString(), lazyParam.toString(), lazyOwner.toString()));

            CountDownLatch insideLoadClass = new CountDownLatch(1);
            CountDownLatch monitorAcquired = new CountDownLatch(1);
            try (URLClassLoader loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, null) {
                @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if ("fixture.LazyParam".equals(name)) {
                        insideLoadClass.countDown();
                        try {
                            if (!monitorAcquired.await(5, TimeUnit.SECONDS)) {
                                throw new AssertionError("deadlock: resolver monitor was held during MethodSchema class loading");
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(e);
                        }
                    }
                    return super.loadClass(name, resolve);
                }
            }) {
                Class<?> owner = Class.forName("fixture.LazyOwner", false, loader);
                ReflectionResolver resolver = new ReflectionResolver(16);
                QuerySpec query = QuerySpec.builder(owner, MemberKind.METHOD)
                        .name("accept").parameterCount(1).build();
                ExecutorService pool = Executors.newSingleThreadExecutor();
                try {
                    Future<ReflectionResolver.Outcome> future = pool.submit(() -> resolver.resolve(query, loader, null, null));
                    check(insideLoadClass.await(5, TimeUnit.SECONDS), "entered ClassLoader.loadClass for parameter type");
                    // Must acquire resolver monitor immediately while Thread 1 is blocked inside ClassLoader.loadClass!
                    eq(0, resolver.schemaSize());
                    monitorAcquired.countDown();
                    ReflectionResolver.Outcome outcome = future.get(5, TimeUnit.SECONDS);
                    eq(ResolutionStatus.RESOLVED, outcome.status);
                    eq(1, resolver.schemaSize());
                } finally {
                    monitorAcquired.countDown();
                    pool.shutdownNow();
                    check(pool.awaitTermination(5, TimeUnit.SECONDS), "worker stopped");
                }
            }
        } finally {
            deleteTree(root);
        }
    }

    private static void descriptorFromClassesAndProviderLookups() throws Exception {
        Method m2 = PublicSub.class.getDeclaredMethod("m2", int.class, int.class);
        Field f = PublicSub.class.getDeclaredField("secretField");
        Class<?>[] mutableParams = {int.class, int.class};
        MemberDescriptor fromClassesM2 = MemberDescriptor.fromClasses(
                MemberKind.METHOD, PublicSub.class, "m2", int.class, mutableParams);
        mutableParams[0] = String.class;
        mutableParams[1] = Object.class;
        eq(MemberDescriptor.from(m2), fromClassesM2);
        eq(MemberDescriptor.from(f), MemberDescriptor.fromClasses(
                MemberKind.FIELD, PublicSub.class, "secretField", int.class));
        eq(MemberDescriptor.from(PublicSub.class.getDeclaredConstructor()), MemberDescriptor.fromClasses(
                MemberKind.CONSTRUCTOR, PublicSub.class, "<init>", void.class));
        eq(MemberDescriptor.from(m2), new MethodSchema(m2).descriptor());
        expect(IllegalArgumentException.class, () -> MemberDescriptor.fromClasses(MemberKind.METHOD, int.class, "m", void.class));
        expect(IllegalArgumentException.class, () -> MemberDescriptor.fromClasses(MemberKind.METHOD, String[].class, "m", void.class));
        expect(NullPointerException.class, () -> MemberDescriptor.fromClasses(MemberKind.METHOD, PublicSub.class, "m", void.class, (Class<?>[]) null));

        // Provider validating 5 candidates must count as 1 lookup, not 6!
        List<MemberDescriptor> batch = Arrays.asList(
                MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m0")),
                MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m1", int.class)),
                MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m2", int.class, int.class)),
                MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m3", int.class, int.class, int.class)),
                MemberDescriptor.from(PublicSub.class.getDeclaredMethod("m4", int.class, int.class, int.class, int.class))
        );
        CandidateProvider provider = new CandidateProvider() {
            @Override public ProviderDescriptor descriptor() {
                return new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList());
            }
            @Override public CandidateBatch discover(CandidateRequest request) {
                return new CandidateBatch(batch, request.codeFingerprint(), "fixture", false);
            }
            @Override public void close() { }
        };
        try (CodeScope scope = CodeScope.open(LOADER)) {
            scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY_V1);
            QuerySpec q = QuerySpec.builder(PublicSub.class, MemberKind.METHOD)
                    .selection(Selection.ALL).provider("p").build();
            ResolutionResult result = scope.resolve(q);
            eq(ResolutionStatus.PARTIAL, result.status());
            eq(5, result.members().size());
            eq(1L, scope.diagnostics().get("lookups"));
        }
    }

    private static void rawNegativeCacheIsolationAndSuppressEmptyHit() throws Exception {
        CodeScope.Options opts = CodeScope.Options.defaults()
                .withAccessPolicy(AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS)
                .withCapacity(16)
                .withNegativeCache(true)
                .withNegativeCacheCapacity(3)
                .withRawCache(true);
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, opts)) {
            // Positive raw entries must never be evicted by flooding negative raw probes.
            List<QuerySpec> posQueries = Arrays.asList(
                    QuerySpec.exactMethod(PublicSub.class, "m0", int.class),
                    QuerySpec.exactMethod(PublicSub.class, "m1", int.class, int.class),
                    QuerySpec.exactMethod(PublicSub.class, "secretValue", int.class));
            List<RawResolution> posRaws = new ArrayList<>();
            for (QuerySpec q : posQueries) {
                RawResolution r = scope.resolveRaw(q);
                eq(ResolutionStatus.RESOLVED, r.status());
                posRaws.add(r);
            }

            // Negative token hit under TRY_SUPPRESS_JAVA_CHECKS skips prepareAccess and caches directly in rawNegativeCacheMap.
            QuerySpec tokenMiss = QuerySpec.exactMethod(PublicSub.class, "absentFromToken", void.class);
            ResolutionResult tokenRes = scope.resolve(tokenMiss);
            eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, tokenRes.status());
            RawResolution rawFromToken1 = scope.resolveRaw(tokenMiss);
            eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, rawFromToken1.status());
            RawResolution rawFromToken2 = scope.resolveRaw(tokenMiss);
            check(rawFromToken1 == rawFromToken2, "TRY_SUPPRESS negative token hit populates rawNegativeCacheMap");

            // Flood 6 direct negative raw misses (exceeds negativeCacheCapacity=3).
            List<QuerySpec> rawMisses = new ArrayList<>();
            List<RawResolution> rawMissResults = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                QuerySpec q = QuerySpec.exactMethod(PublicSub.class, "rawMissing_" + i, void.class);
                rawMisses.add(q);
                RawResolution r = scope.resolveRaw(q);
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, r.status());
                rawMissResults.add(r);
            }

            // All positive raw entries are still intact (exact same instances, zero lookups).
            long lookupsBeforePos = scope.diagnostics().get("lookups");
            for (int i = 0; i < posQueries.size(); i++) {
                check(scope.resolveRaw(posQueries.get(i)) == posRaws.get(i), "positive raw preserved " + i);
            }
            eq(lookupsBeforePos, scope.diagnostics().get("lookups"));

            // Last 3 negative raw misses hit rawNegativeCacheMap; oldest was evicted.
            long lookupsBeforeNeg = scope.diagnostics().get("lookups");
            for (int i = 3; i < 6; i++) {
                check(scope.resolveRaw(rawMisses.get(i)) == rawMissResults.get(i), "recent raw negative cached " + i);
            }
            eq(lookupsBeforeNeg, scope.diagnostics().get("lookups"));
            check(scope.resolveRaw(rawMisses.get(0)) != rawMissResults.get(0), "oldest raw negative evicted");

            scope.advanceCodeEpoch("clear raw negative");
            eq(0L, scope.diagnostics().get("cachedQueries"));
        }
    }

    private static void concurrentSchemaAndCloseNoRepopulation() throws Exception {
        Path root = Files.createTempDirectory("meguviz-schema-retire-");
        try {
            Path pkg = root.resolve("fixture");
            Files.createDirectories(pkg);
            Path paramSrc = pkg.resolve("RetireParam.java");
            Path ownerSrc = pkg.resolve("RetireOwner.java");
            Files.writeString(paramSrc, "package fixture; public final class RetireParam {}\n");
            Files.writeString(ownerSrc, "package fixture; public final class RetireOwner { public void run(RetireParam p) {} }\n");
            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            check(compiler != null, "JDK compiler available");
            eq(0, compiler.run(null, null, null, "-d", root.toString(), paramSrc.toString(), ownerSrc.toString()));

            // 1. Direct ReflectionResolver.retire() during blocked concurrent resolution leaves schemas/tables/loaded empty.
            CountDownLatch enteredLoad = new CountDownLatch(1);
            CountDownLatch allowResume = new CountDownLatch(1);
            try (URLClassLoader loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, null) {
                @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if ("fixture.RetireParam".equals(name)) {
                        enteredLoad.countDown();
                        try { allowResume.await(5, TimeUnit.SECONDS); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    }
                    return super.loadClass(name, resolve);
                }
            }) {
                Class<?> owner = Class.forName("fixture.RetireOwner", false, loader);
                CodeScope scope = CodeScope.open(loader);
                QuerySpec q = QuerySpec.builder(owner, MemberKind.METHOD).name("run").parameterCount(1).build();
                ExecutorService pool = Executors.newSingleThreadExecutor();
                try {
                    Future<ResolutionResult> future = pool.submit(() -> scope.resolve(q));
                    check(enteredLoad.await(5, TimeUnit.SECONDS), "in-flight thread entered ClassLoader.loadClass");
                    // Close scope while in-flight thread is inside lock-split resolution.
                    scope.close();
                    eq(CodeScope.State.RETIRING, scope.state());
                    allowResume.countDown();
                    ResolutionResult res = future.get(5, TimeUnit.SECONDS);
                    eq(ResolutionStatus.STALE, res.status());
                    eq(CodeScope.State.CLOSED, scope.state());
                    eq(0L, scope.diagnostics().get("schemas"));
                    eq(0, memberTables(scope));
                    eq(0L, scope.diagnostics().get("inFlight"));
                    check(scope.diagnostics().get("parameterReads") >= 1L, "retire preserves diagnostic counters");
                } finally {
                    allowResume.countDown();
                    scope.close();
                    pool.shutdownNow();
                    check(pool.awaitTermination(5, TimeUnit.SECONDS), "worker stopped");
                }
            }

            // 2. Direct ReflectionResolver.retire() also prevents subsequent schema/table/type caching standalone.
            ReflectionResolver standalone = new ReflectionResolver(16);
            standalone.retire();
            ReflectionResolver.Outcome out = standalone.resolve(
                    QuerySpec.builder(PublicSub.class, MemberKind.METHOD).name("m1").parameterCount(1).build(),
                    LOADER, null, null);
            eq(ResolutionStatus.RESOLVED, out.status);
            eq(0, standalone.schemaSize());
            eq(0, field(ReflectionResolver.class, "tableMembers").getInt(standalone));
            eq(null, field(ReflectionResolver.class, "lastTable").get(standalone));
            eq(null, field(ReflectionResolver.class, "loaded").get(standalone));
        } finally {
            deleteTree(root);
        }
    }

    private static int memberTables(CodeScope scope) throws ReflectiveOperationException {
        Object resolver = field(CodeScope.class, "resolver").get(scope);
        if (resolver == null) return 0;
        Field members = field(ReflectionResolver.class, "tableMembers");
        synchronized (resolver) { return members.getInt(resolver); }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var stream = Files.walk(root)) {
            List<Path> paths = new ArrayList<>();
            stream.forEach(paths::add);
            Collections.reverse(paths);
            for (Path p : paths) Files.deleteIfExists(p);
        }
    }

    private interface Check { void run() throws Exception; }

    private static void test(String name, Check body) {
        tests++;
        try {
            body.run();
            System.out.println("PASS " + name);
        } catch (Throwable t) {
            failures++;
            System.out.println("FAIL " + name);
            t.printStackTrace(System.out);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void eq(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("expected=" + expected + " actual=" + actual);
        }
    }

    private static <T extends Throwable> T expect(Class<T> type, Check action) {
        try { action.run(); }
        catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getName() + " got " + t, t);
        }
        throw new AssertionError("expected " + type.getName());
    }
}
