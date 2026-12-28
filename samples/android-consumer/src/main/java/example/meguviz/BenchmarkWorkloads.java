// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package example.meguviz;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.query.AccessPolicy;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.runtime.invoke.MethodPlan;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import java.lang.reflect.Method;

/**
 * Measured loops for the benchmark instrumentation. They live in the application APK, next to the library, because a
 * call from the separately compiled test APK adds its own cross-APK cost to every operation.
 */
public final class BenchmarkWorkloads {
    private BenchmarkWorkloads() { }
    public static int invokeDirect(Method method, Object receiver, Object[] arguments, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += (Integer) method.invoke(receiver, arguments);
        return sum;
    }
    public static int invokePlan(MethodPlan plan, Object receiver, Object[] arguments, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += (Integer) plan.invoke(receiver, arguments);
        return sum;
    }
    public static int resolve(CodeScope scope, QuerySpec query, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += scope.resolve(query).requireSingle().descriptor().name().length();
        return sum;
    }
    public static int resolveInFreshScope(ClassLoader loader, QuerySpec query, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) try (CodeScope scope = CodeScope.open(loader)) { sum += resolve(scope, query, 1); }
        return sum;
    }
    public static int resolveRawInFreshScope(ClassLoader loader, QuerySpec query, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) try (CodeScope scope = CodeScope.open(loader)) { sum += scope.resolveRaw(query).members().size(); }
        return sum;
    }
    public static int lookupDirect(Class<?> owner, String name, Class<?>[] parameters, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += owner.getDeclaredMethod(name, parameters).getName().length();
        return sum;
    }
    /** One query built and resolved per operation; resolveRaw keeps no result, so every operation is a real lookup. */
    public static int lookup(CodeScope scope, Class<?> owner, String name, Class<?>[] parameters, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) {
            QuerySpec query = QuerySpec.builder(owner, MemberKind.METHOD).name(name).parameters(parameters).selection(Selection.FIRST).bridge(false).build();
            sum += scope.resolveRaw(query).members().get(0).getName().length();
        }
        return sum;
    }
    public static int lookupInFreshScope(ClassLoader loader, Class<?> owner, String name, Class<?>[] parameters, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) try (CodeScope scope = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) { sum += lookup(scope, owner, name, parameters, 1); }
        return sum;
    }
    public static int enumerateDirect(Class<?> owner, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += owner.getDeclaredMethods().length;
        return sum;
    }
    public static int enumerate(CodeScope scope, Class<?> owner, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += scope.resolveRaw(QuerySpec.builder(owner, MemberKind.METHOD).selection(Selection.ALL).resultLimit(16384).build()).members().size();
        return sum;
    }
    public static int enumerateInFreshScope(ClassLoader loader, Class<?> owner, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) try (CodeScope scope = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) { sum += enumerate(scope, owner, 1); }
        return sum;
    }
    /** Declared method and field tables of every owner, each read once per pass: the consumer keeps the tables itself. */
    public static int tablesDirect(Class<?>[] owners, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) for (Class<?> owner : owners) sum += owner.getDeclaredMethods().length + owner.getDeclaredFields().length;
        return sum;
    }
    public static int tablesInFreshScopes(ClassLoader loader, Class<?>[] owners, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) for (Class<?> owner : owners) {
            try (CodeScope scope = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) { sum += table(scope, owner, MemberKind.METHOD); }
            try (CodeScope scope = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) { sum += table(scope, owner, MemberKind.FIELD); }
        }
        return sum;
    }
    public static int tablesInBatchScope(ClassLoader loader, Class<?>[] owners, int n) throws Exception {
        int sum = 0;
        for (int i = 0; i < n; i++) try (CodeScope scope = CodeScope.open(loader, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) {
            for (Class<?> owner : owners) sum += table(scope, owner, MemberKind.METHOD) + table(scope, owner, MemberKind.FIELD);
        }
        return sum;
    }
    private static int table(CodeScope scope, Class<?> owner, MemberKind kind) throws Exception {
        var result = scope.resolveRaw(QuerySpec.builder(owner, kind).selection(Selection.ALL).resultLimit(16384).build());
        if (!result.receipt().coverage().complete()) throw new AssertionError("incomplete table: " + owner.getName());
        return result.members().size();
    }
}
