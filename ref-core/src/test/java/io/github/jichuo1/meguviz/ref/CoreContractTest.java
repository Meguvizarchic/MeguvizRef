// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref;

import io.github.jichuo1.meguviz.ref.api.descriptor.*;
import io.github.jichuo1.meguviz.ref.api.evidence.*;
import io.github.jichuo1.meguviz.ref.api.query.*;
import io.github.jichuo1.meguviz.ref.api.result.*;
import io.github.jichuo1.meguviz.ref.runtime.invoke.*;
import io.github.jichuo1.meguviz.ref.runtime.resolve.*;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.scope.RawResolution;
import io.github.jichuo1.meguviz.ref.spi.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;
import javax.tools.ToolProvider;

/** Dependency-free, executable contracts with handwritten expected descriptors and standard-reflection oracles. */
public final class CoreContractTest {
    private static final List<String> xml = new ArrayList<>();
    private static int count, failures;
    private static Path fixtures, missing;
    private static final ClassLoader LOADER = CoreContractTest.class.getClassLoader();
    private static final CodeIdentity IDENTITY = CodeIdentity.strong(Collections.singletonMap("fixture", "a".repeat(64)), "parent-first-fixture", QuerySpec.RULE_VERSION);
    public static void main(String[] args) throws Exception {
        prepareFixtures();
        descriptorContracts();
        exactAndInvocationContracts();
        structuralContracts();
        lifecycleAndLoaderContracts();
        providerContracts();
        providerArityContracts();
        concurrencyContracts();
        scopeFastPathContracts();
        stripedAdmissionContracts();
        memberTableContracts();
        recentHitContracts();
        descriptorFastPathContracts();
        apiAdditionContracts();
        hardeningContracts();
        v123Contracts();
        if (args.length > 0) {
            Path output = Path.of(args[0]); Files.createDirectories(output.toAbsolutePath().getParent());
            Files.writeString(output, "<?xml version=\"1.0\" encoding=\"UTF-8\"?><testsuite name=\"MeguvizRef.CoreContracts\" tests=\"" + count + "\" failures=\"" + failures + "\">" + String.join("", xml) + "</testsuite>");
        }
        System.out.println("TESTS=" + count + " FAILURES=" + failures);
        if (count == 0 || failures != 0) throw new AssertionError("contract failures=" + failures);
    }
    private static void descriptorContracts() {
        for (String invalid : new String[]{"", "[V", "VV", "L;", "Lfoo.bar;", "L/a;", "La//b;", "(I)V", "["}) {
            test("invalid-type-" + invalid, () -> expect(IllegalArgumentException.class, () -> TypeDescriptor.of(invalid)));
        }
        test("array-bound", () -> expect(IllegalArgumentException.class, () -> TypeDescriptor.of("[".repeat(256) + "I")));
        test("descriptor-limit", () -> expect(IllegalArgumentException.class, () -> TypeDescriptor.of("L" + "a".repeat(4096) + ";")));
        test("void-parameter", () -> expect(IllegalArgumentException.class, () -> MemberDescriptor.method("X", "f", "V", "V")));
        test("void-field", () -> expect(IllegalArgumentException.class, () -> MemberDescriptor.field("X", "f", "V")));
        test("constructor-name", () -> expect(IllegalArgumentException.class, () -> MemberDescriptor.create(MemberKind.CONSTRUCTOR, "X", "wrong", "V")));
        test("method-special-name", () -> expect(IllegalArgumentException.class, () -> MemberDescriptor.method("X", "<init>", "V")));
        test("method-special-name-after-newline", () -> expect(IllegalArgumentException.class, () -> MemberDescriptor.method("X", "before\n<invalid>", "V")));
        test("portable-complete-signature", () -> eq("java.lang.String#substring(II)Ljava/lang/String;", MemberDescriptor.method("java.lang.String", "substring", "Ljava/lang/String;", "I", "I").signature()));
        test("return-in-identity", () -> check(!MemberDescriptor.method("X", "f", "I").equals(MemberDescriptor.method("X", "f", "J")), "return included"));
        test("descriptor-list-immutable", () -> {
            expect(UnsupportedOperationException.class, () -> MemberDescriptor.method("X", "f", "V", "I").parameters().clear());
            for (String[] types : new String[][]{{"I", "I"}, {"Ljava/lang/String;", "I"},
                    {"[[I", "Ljava/lang/String;"}, {"[C", "I", "I"}, {"J", "Ljava/lang/String;", "[I"},
                    {"I", "J", "F", "D"}, {"I", "Ljava/lang/String;", "[I", "J", "Ljava/lang/Object;", "[Ljava/lang/String;", "D", "[B"}}) {
                String[] input = types.clone();
                MemberDescriptor descriptor = MemberDescriptor.method("X", "f", "V", input);
                List<TypeDescriptor> expected = new ArrayList<>();
                for (String type : types) expected.add(TypeDescriptor.of(type));
                List<TypeDescriptor> actual = descriptor.parameters();
                String signature = descriptor.signature();
                int hash = descriptor.hashCode();
                input[0] = "Z";
                check(actual instanceof java.util.RandomAccess, "indexed parameter list");
                eq(expected, actual); eq(actual, expected); eq(expected.hashCode(), actual.hashCode());
                List<TypeDescriptor> sequential = new LinkedList<>(expected);
                eq(actual, sequential); eq(sequential, actual);
                eq(actual.hashCode(), sequential.hashCode());
                sequential.set(sequential.size() - 1, TypeDescriptor.of("Z"));
                check(!actual.equals(sequential) && !sequential.equals(actual), "sequential last parameter differs");
                sequential.remove(sequential.size() - 1);
                check(!actual.equals(sequential) && !sequential.equals(actual), "sequential prefix differs");
                check(!actual.equals(null) && !actual.equals(new Object()), "non-list comparison");
                eq(expected.toString(), actual.toString());
                check(!actual.contains(null), "null is not a parameter");
                eq(-1, actual.indexOf(null)); eq(-1, actual.lastIndexOf(null));
                eq(expected.indexOf(expected.get(0)), actual.indexOf(expected.get(0)));
                eq(expected.lastIndexOf(expected.get(0)), actual.lastIndexOf(expected.get(0)));
                expect(IndexOutOfBoundsException.class, () -> actual.get(-1));
                expect(IndexOutOfBoundsException.class, () -> actual.get(actual.size()));
                TypeDescriptor replacement = TypeDescriptor.of("Z");
                expect(UnsupportedOperationException.class, () -> actual.set(0, replacement));
                expect(UnsupportedOperationException.class, () -> actual.add(replacement));
                expect(UnsupportedOperationException.class, () -> actual.addAll(Collections.emptyList()));
                expect(UnsupportedOperationException.class, () -> actual.remove(replacement));
                expect(UnsupportedOperationException.class, () -> actual.removeAll(Collections.emptyList()));
                expect(UnsupportedOperationException.class, () -> actual.retainAll(expected));
                expect(UnsupportedOperationException.class, () -> actual.removeIf(v -> false));
                expect(UnsupportedOperationException.class, () -> actual.replaceAll(v -> v));
                expect(UnsupportedOperationException.class, () -> actual.sort((a, b) -> 0));
                expect(UnsupportedOperationException.class, () -> actual.removeIf(v -> { throw new AssertionError("predicate called"); }));
                expect(UnsupportedOperationException.class, () -> actual.replaceAll(v -> { throw new AssertionError("operator called"); }));
                expect(UnsupportedOperationException.class, () -> actual.sort((a, b) -> { throw new AssertionError("comparator called"); }));
                expect(IndexOutOfBoundsException.class, () -> actual.subList(-1, 0));
                expect(IndexOutOfBoundsException.class, () -> actual.subList(0, actual.size() + 1));
                expect(IllegalArgumentException.class, () -> actual.subList(1, 0));
                expect(UnsupportedOperationException.class, actual::clear);
                expect(UnsupportedOperationException.class, () -> actual.subList(0, 0).clear());
                expect(UnsupportedOperationException.class, () -> actual.subList(0, 1).set(0, replacement));
                expect(UnsupportedOperationException.class, () -> actual.subList(0, 1).removeIf(v -> false));
                expect(UnsupportedOperationException.class, () -> actual.subList(0, actual.size()).subList(1, 1).clear());
                expect(UnsupportedOperationException.class, () -> actual.iterator().remove());
                expect(UnsupportedOperationException.class, () -> actual.listIterator().set(replacement));
                java.util.ListIterator<TypeDescriptor> iterator = actual.listIterator();
                eq(expected.get(0), iterator.next());
                expect(UnsupportedOperationException.class, iterator::remove);
                expect(UnsupportedOperationException.class, () -> iterator.set(replacement));
                expect(UnsupportedOperationException.class, () -> iterator.add(replacement));
                Object[] plain = actual.toArray();
                TypeDescriptor[] typed = actual.toArray(new TypeDescriptor[0]);
                check(Arrays.equals(expected.toArray(), plain) && Arrays.equals(plain, typed), "parameter array order");
                plain[0] = null; typed[0] = replacement;
                eq(expected, actual); eq(signature, descriptor.signature()); eq(hash, descriptor.hashCode());
                MemberDescriptor equivalent = MemberDescriptor.method("X", "f", "V", types);
                eq(descriptor, equivalent); eq(equivalent, descriptor);
                Map<MemberDescriptor, String> index = new HashMap<>();
                index.put(descriptor, "original");
                eq("original", index.get(equivalent));
                String[] changed = types.clone();
                changed[changed.length - 1] = "Z";
                MemberDescriptor different = MemberDescriptor.method("X", "f", "V", changed);
                check(!different.equals(descriptor) && !descriptor.equals(different), "last parameter matters");
                check(!index.containsKey(different), "different descriptor key");
            }
            MemberDescriptor pair = MemberDescriptor.from(String.class.getDeclaredMethod("indexOf", String.class, int.class));
            MemberDescriptor triple = MemberDescriptor.from(String.class.getDeclaredConstructor(char[].class, int.class, int.class));
            List<TypeDescriptor> prefixPair = MemberDescriptor.method("X", "f", "V", "I", "J").parameters();
            List<TypeDescriptor> longerTriple = MemberDescriptor.method("X", "f", "V", "I", "J", "D").parameters();
            check(!prefixPair.equals(longerTriple) && !longerTriple.equals(prefixPair), "equal prefix with different arity");
            eq(prefixPair, longerTriple.subList(0, 2));
            eq(longerTriple.subList(0, 2), prefixPair);
            eq("java.lang.String#indexOf(Ljava/lang/String;I)I", pair.signature());
            eq("java.lang.String#<init>([CII)V", triple.signature());
            eq(MemberDescriptor.method("java.lang.String", "indexOf", "I", "Ljava/lang/String;", "I"), pair);
            eq(MemberDescriptor.constructor("java.lang.String", "[C", "I", "I"), triple);
            for (MemberDescriptor reflected : Arrays.asList(pair, triple)) {
                List<TypeDescriptor> parameters = reflected.parameters();
                check(parameters instanceof RandomAccess, "reflected parameter list supports indexed access");
                expect(UnsupportedOperationException.class, () -> parameters.removeIf(value -> false));
                expect(UnsupportedOperationException.class, () -> parameters.subList(0, 0).clear());
                expect(UnsupportedOperationException.class, () -> parameters.set(0, TypeDescriptor.of("Z")));
                eq(parameters, new ArrayList<>(parameters));
            }
            String[] maximum = new String[255];
            Arrays.fill(maximum, "I");
            MemberDescriptor large = MemberDescriptor.method("X", "f", "V", maximum);
            eq(255, large.parameters().size()); eq("X#f(" + "I".repeat(255) + ")V", large.signature());
            maximum[254] = "Z";
            eq(TypeDescriptor.of("I"), large.parameters().get(254));
            String[] excessive = Arrays.copyOf(maximum, 256);
            excessive[255] = "I";
            eq("parameter count", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("X", "f", "V", excessive)).getMessage());
            excessive[255] = "X";
            eq("invalid descriptor: X", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("X", "f", "V", excessive)).getMessage());
            expect(NullPointerException.class, () -> MemberDescriptor.method("X", "f", "V", (String[]) null));
            expect(NullPointerException.class, () -> MemberDescriptor.method(null, "f", "V", "I", "J"));
            expect(NullPointerException.class, () -> MemberDescriptor.method("X", null, "V", "I", "J", "D"));
            expect(NullPointerException.class, () -> MemberDescriptor.method("X", "f", null, "I", "J"));
            eq("void parameter", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("X", "f", "I", "J", "V", "[I")).getMessage());
            eq("invalid descriptor: X", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("a..b", "f", "V", "V", "X")).getMessage());
            eq("invalid descriptor: X", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("a..b", "f", "X", "I", "V", "J")).getMessage());
            eq("reference name", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("a..b", "f", "I", "V", "I")).getMessage());
            expect(NullPointerException.class, () -> MemberDescriptor.method("X", "f", "V", "I", null, "J"));
        });
        test("type-bind-arrays", () -> eq(String[][].class, TypeDescriptor.of("[[Ljava/lang/String;").resolve(null)));
        test("runtime-query-not-portable", () -> check(!QuerySpec.builder(Target.class, MemberKind.METHOD).build().portable(), "runtime Class"));
        test("diagnostic-delimiter-collision-is-not-cache-identity", () -> {
            QuerySpec a = QuerySpec.builder("a:b",MemberKind.METHOD).name("c").build();
            QuerySpec b = QuerySpec.builder("a",MemberKind.METHOD).name("b:c").build();
            eq(a.summary(),b.summary()); check(!a.equals(b),"structural identity");
            Map<QuerySpec,String> cache=new HashMap<>();cache.put(a,"first");cache.put(b,"second");eq(2,cache.size());eq("first",cache.get(a));eq("second",cache.get(b));
        });
        test("exact-query-portable", () -> check(QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I")).portable(), "literal"));
        test("query-snapshot-arrays", () -> {
            Class<?>[] values = {int.class}; QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).parameters(values).build();
            values[0] = String.class; Class<?>[] read = query.parameterClasses(); read[0] = long.class; eq(int.class, query.parameterClasses()[0]);
            QuerySpec.Builder builder = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick");
            QuerySpec unspecified = builder.build();
            eq(null, unspecified.argumentClasses()); eq(null, unspecified.compatibility());
            QuerySpec empty = builder.arguments(CompatibilityPolicy.JAVA_INVOCATION).build();
            eq(0, empty.argumentClasses().length); eq(0, empty.parameterCount());
            eq(CompatibilityPolicy.JAVA_INVOCATION, empty.compatibility());
            Object[] arguments = {"text", null};
            QuerySpec original = builder.arguments(CompatibilityPolicy.LEGACY_BIL, arguments).build();
            String summary = original.summary(); int hash = original.hashCode();
            arguments[0] = 123; arguments[1] = new Object();
            Class<?>[] returned = original.argumentClasses();
            returned[0] = Object.class; returned[1] = int.class;
            QuerySpec reused = builder.arguments(CompatibilityPolicy.JAVA_INVOCATION, 123).build();
            eq(2, original.parameterCount()); eq(String.class, original.argumentClasses()[0]);
            eq(null, original.argumentClasses()[1]); eq(CompatibilityPolicy.LEGACY_BIL, original.compatibility());
            eq(summary, original.summary()); eq(hash, original.hashCode());
            eq(original, QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick")
                    .arguments(CompatibilityPolicy.LEGACY_BIL, "other", null).build());
            eq(1, reused.parameterCount()); eq(Integer.class, reused.argumentClasses()[0]);
            eq(CompatibilityPolicy.JAVA_INVOCATION, reused.compatibility());
            eq(0, empty.argumentClasses().length); eq(null, unspecified.argumentClasses());
        });
        test("constructors-not-inherited", () -> expect(IllegalArgumentException.class, () -> QuerySpec.builder(Target.class, MemberKind.CONSTRUCTOR).hierarchy(Hierarchy.SUPERCLASSES).build()));
        test("incomplete-exact-rejected", () -> expect(IllegalArgumentException.class, () -> QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.EXACT).build()));
    }
    private static void exactAndInvocationContracts() {
        test("vertical-slice-lookup-invoke-close", () -> {
            CodeScope scope = CodeScope.open(LOADER);
            ResolutionResult result = scope.resolve(QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I")));
            eq(ResolutionStatus.RESOLVED, result.status()); check(result.receipt().coverage().complete(), "exact coverage");
            MethodPlan plan = scope.bindMethod(result.requireSingle()); eq(10, plan.invoke(new Target(), new Object[]{1, 2, 3, 4}));
            scope.close(); scope.close(); eq(CodeScope.State.CLOSED, scope.state()); expect(StalePlanException.class, () -> plan.invoke(new Target(), new Object[]{1, 2, 3, 4}));
            eq(ResolutionStatus.STALE, scope.resolve(QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I"))).status());
        });
        test("exact-no-full-schema", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) { scope.resolve(QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I"))).requireSingle(); eq(0L, scope.diagnostics().get("schemas")); }
        });
        test("exact-missing-unavailable-not-physical-proof", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) { ResolutionResult result = scope.resolve(QuerySpec.exact(descriptor("missing", "I"))); eq(ResolutionStatus.UNAVAILABLE, result.status()); eq("not_found_or_filtered", result.receipt().reason()); }
        });
        test("exact-wrong-return", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.UNAVAILABLE, scope.resolve(QuerySpec.exact(descriptor("four", "J", "I", "I", "I", "I"))).status()); } });
        test("exact-covariant-bridge-return", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                Method bridge = (Method) scope.exportRaw(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Child.class.getName(), "covariant", "Ljava/lang/Object;"))).requireSingle());
                check(bridge.isBridge() && bridge.isSynthetic(), "compiler bridge");
                Method actual = (Method) scope.exportRaw(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Child.class.getName(), "covariant", "Ljava/lang/String;"))).requireSingle());
                check(!actual.isBridge(), "actual return");
            }
        });
        test("field-read-write", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                Target target = new Target(); FieldPlan plan = scope.bindField(scope.resolve(QuerySpec.exact(MemberDescriptor.field(Target.class.getName(), "number", "I"))).requireSingle());
                plan.set(target, (byte) 7); eq(7, plan.get(target)); expect(IllegalArgumentException.class, () -> plan.set(target, 9L));
            }
        });
        test("constructor-call", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { Target target = (Target) scope.bindConstructor(scope.resolve(QuerySpec.exact(MemberDescriptor.constructor(Target.class.getName(), "I"))).requireSingle()).newInstance(new Object[]{23}); eq(23, target.number); } });
        test("constructor-throws-wrapper", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { InvocationTargetException failure = expect(InvocationTargetException.class, () -> scope.bindConstructor(scope.resolve(QuerySpec.exact(MemberDescriptor.constructor(Target.class.getName(), "I"))).requireSingle()).newInstance(new Object[]{-1})); check(failure.getCause() instanceof IllegalArgumentException, "cause"); } });
        test("target-exception-no-retry", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                Target target = new Target(); MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("throwOnce", "V"))).requireSingle());
                InvocationTargetException error = expect(InvocationTargetException.class, () -> plan.invoke(target, new Object[0]));
                check(error.getCause() instanceof IllegalStateException, "original cause"); eq(1, target.calls);
            }
        });
        test("target-null-distinct-from-lookup-failure", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(null, scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("nullable", "Ljava/lang/Object;"))).requireSingle()).invoke(new Target(), new Object[0])); } });
        test("wrong-receiver-arity-type", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I"))).requireSingle());
                expect(IllegalArgumentException.class, () -> plan.invoke("wrong", new Object[]{1, 2, 3, 4}));
                expect(IllegalArgumentException.class, () -> plan.invoke(new Target(), new Object[]{1}));
                expect(IllegalArgumentException.class, () -> plan.invoke(new Target(), new Object[]{"1", 2, 3, 4}));
            }
        });
        test("reflection-widening-executes", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(3L, scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("wide", "J", "J"))).requireSingle()).invoke(new Target(), new Object[]{3})); } });
        test("preserve-access-default", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("privateValue", "I"))).requireSingle()); expect(IllegalAccessException.class, () -> plan.invoke(new Target(), new Object[0])); } });
        test("explicit-suppress-access", () -> { try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS, 128)) { eq(42, scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("privateValue", "I"))).requireSingle()).invoke(new Target(), new Object[0])); } });
        test("access-policy-scopes-isolated", () -> {
            try (CodeScope open = CodeScope.open(LOADER, AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS, 128); CodeScope preserve = CodeScope.open(LOADER)) {
                QuerySpec query = QuerySpec.exact(descriptor("privateValue", "I")); open.bindMethod(open.resolve(query).requireSingle());
                expect(IllegalAccessException.class, () -> preserve.bindMethod(preserve.resolve(query).requireSingle()).invoke(new Target(), new Object[0]));
            }
        });
        test("virtual-dispatch", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq("child", scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Parent.class.getName(), "covariant", "Ljava/lang/Object;"))).requireSingle()).invoke(new Child(), new Object[0])); } });
        test("public-java-lookup", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { ResolutionResult result = scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("toString").parameters().hierarchy(Hierarchy.JAVA_PUBLIC).build()); eq(Object.class, scope.exportRaw(result.requireSingle()).getDeclaringClass()); } });
    }
    private static void structuralContracts() {
        test("unique-null-overloads-ambiguous", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.AMBIGUOUS, scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").arguments(CompatibilityPolicy.LEGACY_BIL, new Object[]{null}).build()).status()); } });
        test("first-preserves-reflection-order", () -> {
            Method expected = Arrays.stream(Target.class.getDeclaredMethods()).filter(m -> m.getName().equals("pick")).findFirst().orElseThrow();
            try (CodeScope scope = CodeScope.open(LOADER)) { ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).build()); eq(expected, scope.exportRaw(result.requireSingle())); eq(Selection.FIRST, result.receipt().selection()); check(!result.receipt().coverage().complete(), "first not unique proof"); }
        });
        test("all-order-and-count", () -> {
            List<Method> expected = new ArrayList<>(); for (Method m : Target.class.getDeclaredMethods()) if (m.getName().equals("pick")) expected.add(m);
            try (CodeScope scope = CodeScope.open(LOADER)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build()); eq(ResolutionStatus.ALL_MATCHES, result.status()); eq(2, result.members().size());
                for (int i = 0; i < expected.size(); i++) eq(expected.get(i), scope.exportRaw(result.members().get(i)));
            }
        });
        test("all-limit-partial", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.PARTIAL, scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).resultLimit(1).build()).status()); } });
        test("budget-not-negative-proof", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod").candidateBudget(1).build()); eq(ResolutionStatus.PARTIAL, result.status()); eq(1, result.receipt().coverage().inspected()); } });
        test("complete-visible-not-found", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod").build()); eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, result.status()); check(result.receipt().coverage().complete(), "visible complete"); } });
        test("field-shadowing-unique-ambiguous", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.AMBIGUOUS, scope.resolve(QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).build()).status()); } });
        test("field-nearest-explicit-first", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(Child.class, scope.exportRaw(scope.resolve(QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).build()).requireSingle()).getDeclaringClass()); } });
        test("hierarchy-includes-object", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(Object.class, scope.exportRaw(scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("hashCode").parameters().hierarchy(Hierarchy.SUPERCLASSES).build()).requireSingle()).getDeclaringClass()); } });
        test("bounded-hierarchy-partial", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.PARTIAL, scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("hashCode").hierarchy(Hierarchy.SUPERCLASSES).depthLimit(1).build()).status()); } });
        test("bridge-filter", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { Method method = (Method) scope.exportRaw(scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("covariant").bridge(false).build()).requireSingle()); eq(String.class, method.getReturnType()); } });
        test("legacy-no-widening", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("wide").arguments(CompatibilityPolicy.LEGACY_BIL, 1).build()).status()); } });
        test("java-invocation-widening-query", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("wide").arguments(CompatibilityPolicy.JAVA_INVOCATION, 1).build()).requireSingle(); } });
        Class<?>[] primitives = {boolean.class, byte.class, short.class, char.class, int.class, long.class, float.class, double.class};
        Class<?>[] boxes = {Boolean.class, Byte.class, Short.class, Character.class, Integer.class, Long.class, Float.class, Double.class};
        boolean[][] widening = {{true,false,false,false,false,false,false,false},{false,true,false,false,false,false,false,false},{false,true,true,false,false,false,false,false},{false,false,false,true,false,false,false,false},{false,true,true,true,true,false,false,false},{false,true,true,true,true,true,false,false},{false,true,true,true,true,true,true,false},{false,true,true,true,true,true,true,true}};
        test("primitive-conversion-matrix-64", () -> { for (int p = 0; p < 8; p++) for (int a = 0; a < 8; a++) { eq(widening[p][a], CompatibilityPolicy.JAVA_INVOCATION.accepts(primitives[p], boxes[a])); eq(p == a, CompatibilityPolicy.LEGACY_BIL.accepts(primitives[p], boxes[a])); } });
        test("null-primitive-reference", () -> { check(!CompatibilityPolicy.LEGACY_BIL.accepts(int.class, null), "primitive rejects null"); check(CompatibilityPolicy.LEGACY_BIL.accepts(String.class, null), "reference accepts null"); });
        test("varargs-no-implicit-pack", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("varargs").arguments(CompatibilityPolicy.JAVA_INVOCATION, "a", "b").build()).status());
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("varargs").arguments(CompatibilityPolicy.JAVA_INVOCATION, (Object) new String[]{"a", "b"}).build()).requireSingle();
            }
        });
        for (String name : new String[]{"zero", "one", "four", "eight"}) test("single-parameter-snapshot-" + name, () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name(name).selection(Selection.FIRST).build();
                scope.resolve(query).requireSingle(); eq(1L, scope.diagnostics().get("parameterReads"));
                scope.resolve(query).requireSingle(); eq(1L, scope.diagnostics().get("parameterReads"));
            }
        });
        test("name-static-arity-early-exit-no-parameter-read", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("nonexistent").build());
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").staticOnly(true).build());
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").parameterCount(3).build());
                eq(0L, scope.diagnostics().get("parameterReads"));
            }
        });
        test("legacy-fixed-oracle-differential", () -> {
            Object[][] cases = {{1,2,3,4},{null,2,3,4},{1L,2,3,4},{1,"2",3,4}};
            for (Object[] arguments : cases) {
                Method expected = oldBilMatch(Target.class, "four", arguments);
                try (CodeScope scope = CodeScope.open(LOADER)) {
                    ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").arguments(CompatibilityPolicy.LEGACY_BIL, arguments).selection(Selection.FIRST).build());
                    if (expected == null) eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, result.status()); else eq(expected, scope.exportRaw(result.requireSingle()));
                }
            }
        });
    }
    private static void lifecycleAndLoaderContracts() {
        test("code-epoch-invalidates-plans", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle()); scope.advanceCodeEpoch("test code replacement"); expect(StalePlanException.class, () -> plan.invoke(new Target(), new Object[0])); eq(1L, scope.codeEpoch()); eq(0L, scope.diagnostics().get("bindings")); } });
        test("epoch-overflow-new-identity", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                Field epoch = CodeScope.class.getDeclaredField("codeEpoch"); epoch.setAccessible(true); epoch.setLong(scope, Long.MAX_VALUE);
                String before = scope.identity(); scope.advanceCodeEpoch("overflow fixture"); check(!before.equals(scope.identity()), "new identity"); eq(0L, scope.codeEpoch());
            }
        });
        test("identity-created-on-first-use", () -> { try (CodeScope scope = CodeScope.open(LOADER); CodeScope other = CodeScope.open(LOADER)) {
            Field identity = CodeScope.class.getDeclaredField("identity"); identity.setAccessible(true);
            QuerySpec query = QuerySpec.exact(descriptor("zero", "I"));
            ResolvedMember foreign = other.resolve(query).requireSingle();
            scope.resolveRaw(query); eq(null, identity.get(scope)); check(!scope.isCurrent(LOADER, null, 0L), "no identity");
            expect(StalePlanException.class, () -> scope.exportRaw(foreign));
            scope.advanceCodeEpoch("before identity");
            ResolvedMember own = scope.resolve(query).requireSingle();
            eq(scope.identity(), own.scopeId()); eq(1L, own.codeEpoch()); scope.exportRaw(own);
        } });
        test("identity-first-use-takes-scope-lock", () -> { try (CodeScope scope = CodeScope.open(LOADER)) {
            Field lock = CodeScope.class.getDeclaredField("lock"); lock.setAccessible(true);
            boolean blocked;
            try (Workers workers = new Workers(5000, null)) {
                synchronized (lock.get(scope)) {
                    Thread reader = workers.start(scope::identity);
                    long deadline = System.nanoTime() + 5_000_000_000L;
                    while (reader.getState() != Thread.State.BLOCKED && reader.isAlive() && System.nanoTime() < deadline) Thread.onSpinWait();
                    blocked = reader.getState() == Thread.State.BLOCKED;
                }
            }
            check(blocked, "identity() skipped the scope lock");
        } });
        test("resolution-racing-a-wrapped-epoch-is-stale", () -> {
            AtomicReference<CodeScope> ref = new AtomicReference<>();
            Field epoch = CodeScope.class.getDeclaredField("codeEpoch"); epoch.setAccessible(true);
            ClassLoader hook = new ClassLoader(LOADER) {
                @Override protected Class<?> loadClass(String name, boolean link) throws ClassNotFoundException {
                    CodeScope target = ref.getAndSet(null);
                    if (target != null) { target.advanceCodeEpoch("during"); try { epoch.setLong(target, 0); } catch (IllegalAccessException e) { throw new AssertionError(e); } }
                    return super.loadClass(name, link);
                }
            };
            try (CodeScope scope = CodeScope.open(hook)) {
                ref.set(scope);
                eq(ResolutionStatus.STALE, scope.resolve(QuerySpec.builder("java.lang.String", MemberKind.METHOD).name("trim").parameters().returns(String.class).build()).status());
            }
        });
        test("single-flight-recovers-when-cleanup-fails", () -> {
            class Key {
                final int hash; boolean fail;
                Key(int hash) { this.hash = hash; }
                @Override public int hashCode() { if (fail) { fail = false; throw new StackOverflowError("injected"); } return hash; }
            }
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                for (boolean workFails : new boolean[] {false, true}) for (int retry = 0; retry < 3; retry++) {
                    QueryCoordinator<Key, String> coordinator = new QueryCoordinator<>(1); Key key = new Key(1);
                    expect(StackOverflowError.class, () -> coordinator.execute(key, () -> { key.fail = true; if (workFails) throw new IllegalStateException("work"); return "lost"; }, 1000));
                    if (retry == 0) eq("same-thread", coordinator.execute(key, () -> "same-thread", 1000));
                    else if (retry == 1) eq("other-thread", executor.submit(() -> coordinator.execute(key, () -> "other-thread", 1000)).get(5, TimeUnit.SECONDS));
                    else eq("other-key", coordinator.execute(new Key(2), () -> "other-key", 1000));
                }
            } finally { executor.shutdownNow(); }
        });
        test("single-flight-releases-waiters-when-completion-fails", () -> {
            class FailingFuture extends CompletableFuture<String> {
                private boolean fail = true;
                private void failOnce() { if (fail) { fail = false; throw new StackOverflowError("injected"); } }
                @Override public boolean complete(String value) { failOnce(); return super.complete(value); }
                @Override public boolean completeExceptionally(Throwable failure) { failOnce(); return super.completeExceptionally(failure); }
            }
            Field flights = field(QueryCoordinator.class, "flights");
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Thread waiterThread = executor.submit(Thread::currentThread).get(5, TimeUnit.SECONDS);
                for (boolean workFails : new boolean[] {false, true}) for (int next = 0; next < 3; next++) {
                    QueryCoordinator<String, String> coordinator = new QueryCoordinator<>(1); AtomicReference<Future<String>> waiter = new AtomicReference<>();
                    expect(StackOverflowError.class, () -> coordinator.execute("key", () -> {
                        try {
                            synchronized (coordinator) {
                                Object flight = ((Map<?, ?>) flights.get(coordinator)).get("key");
                                field(flight.getClass(), "future").set(flight, new FailingFuture());
                            }
                        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                        waiter.set(executor.submit(() -> coordinator.execute("key", () -> "unexpected", 30000)));
                        awaitCoordinatorWait(coordinator, waiterThread, Thread.currentThread());
                        if (workFails) throw new IllegalStateException("work");
                        return "lost";
                    }, 1000));
                    if (next == 0) eq("same-key", coordinator.execute("key", () -> "same-key", 1000));
                    else if (next == 1) eq("other-key", coordinator.execute("other", () -> "other-key", 1000));
                    else coordinator.close();
                    try { waiter.get().get(5, TimeUnit.SECONDS); throw new AssertionError("waiter outcome"); }
                    catch (ExecutionException failure) { eq(next == 2 ? CancellationException.class : StackOverflowError.class, failure.getCause().getClass()); }
                }
            } finally { executor.shutdownNow(); }
        });
        test("different-scopes-reject-token", () -> { try (CodeScope one = CodeScope.open(LOADER); CodeScope two = CodeScope.open(LOADER)) { ResolvedMember member = one.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle(); expect(StalePlanException.class, () -> two.bindMethod(member)); } });
        test("raw-member-outlives-close", () -> { CodeScope scope = CodeScope.open(LOADER); Method raw = (Method) scope.exportRaw(scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle()); scope.close(); eq(0, raw.invoke(new Target())); });
        test("cache-only-complete-success", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { QuerySpec success = QuerySpec.exact(descriptor("zero", "I")); scope.resolve(success); scope.resolve(success); eq(1L, scope.diagnostics().get("cacheHits")); QuerySpec partial = QuerySpec.builder(Target.class, MemberKind.METHOD).name("missing").candidateBudget(1).build(); scope.resolve(partial); scope.resolve(partial); eq(1L, scope.diagnostics().get("cachedQueries")); } });
        test("bounded-live-bindings-explicit-partial", () -> { try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) { MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle()); eq(ResolutionStatus.PARTIAL, scope.resolve(QuerySpec.exact(descriptor("one", "I", "I"))).status()); eq(0, plan.invoke(new Target(), new Object[0])); eq(1L, scope.diagnostics().get("bindings")); } });
        test("mixed-existing-and-new-bindings-capacity", () -> {
            MemberDescriptor stringPick = descriptor("pick", "Ljava/lang/String;", "Ljava/lang/String;");
            MemberDescriptor numberPick = descriptor("pick", "Ljava/lang/String;", "Ljava/lang/Number;");
            QuerySpec both = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build();
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                ResolvedMember prior = scope.resolve(QuerySpec.exact(stringPick)).requireSingle();
                MethodPlan existing = scope.bindMethod(prior); ResolutionResult full = scope.resolve(both);
                eq(ResolutionStatus.ALL_MATCHES, full.status()); check(full.receipt().coverage().complete(), "complete mixed result");
                eq(new HashSet<>(Arrays.asList(stringPick, numberPick)), new HashSet<>(full.receipt().descriptors()));
                eq(2, full.members().size()); eq(2L, scope.diagnostics().get("bindings"));
                ResolvedMember number = null;
                for (ResolvedMember token : full.members()) {
                    if (token.descriptor().equals(stringPick)) eq(prior.slot(), token.slot());
                    if (token.descriptor().equals(numberPick)) number = token;
                }
                check(number != null, "new member bound"); eq("string", existing.invoke(new Target(), new Object[]{"x"}));
                eq("number", scope.bindMethod(number).invoke(new Target(), new Object[]{1}));
            }
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                MethodPlan existing = scope.bindMethod(scope.resolve(QuerySpec.exact(stringPick)).requireSingle());
                MethodPlan other = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle());
                ResolutionResult overflow = scope.resolve(both);
                eq(ResolutionStatus.PARTIAL, overflow.status()); eq("binding_capacity", overflow.receipt().reason());
                check(overflow.members().isEmpty() && overflow.receipt().descriptors().isEmpty(), "over-capacity result has no new bindings");
                eq(2L, scope.diagnostics().get("bindings")); eq("string", existing.invoke(new Target(), new Object[]{"x"}));
                eq(0, other.invoke(new Target(), new Object[0]));
            }
        });
        test("bounded-query-cache-eviction", () -> { try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) { scope.resolve(QuerySpec.exact(descriptor("zero", "I"))); scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").parameters().build()); eq(1L, scope.diagnostics().get("cachedQueries")); } });
        test("query-lru-access-order-baseline", () -> {
            CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2);
            try {
                QuerySpec a = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).candidateBudget(127).build();
                QuerySpec b = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).candidateBudget(128).build();
                QuerySpec c = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).candidateBudget(256).build();
                ResolutionResult first = scope.resolve(a); eq(ResolutionStatus.ALL_MATCHES, first.status()); eq(1L, scope.diagnostics().get("lookups"));
                eq(ResolutionStatus.ALL_MATCHES, scope.resolve(b).status()); eq(2L, scope.diagnostics().get("lookups"));
                eq(first, scope.resolve(a)); eq(1L, scope.diagnostics().get("cacheHits")); eq(2L, scope.diagnostics().get("lookups"));
                eq(ResolutionStatus.ALL_MATCHES, scope.resolve(c).status()); eq(3L, scope.diagnostics().get("lookups"));
                eq(ResolutionStatus.ALL_MATCHES, scope.resolve(b).status()); eq(4L, scope.diagnostics().get("lookups"));
                eq(1L, scope.diagnostics().get("cacheHits")); eq(2L, scope.diagnostics().get("cachedQueries"));
                eq(1L, scope.diagnostics().get("bindings")); MethodPlan plan = scope.bindMethod(first.members().get(0)); eq(0, plan.invoke(new Target(), new Object[0]));
                scope.advanceCodeEpoch("lru baseline"); eq(0L, scope.diagnostics().get("cachedQueries")); eq(0L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("bindings"));
                expect(StalePlanException.class, () -> plan.invoke(new Target(), new Object[0]));
            } finally { scope.close(); }
            eq(0L, scope.diagnostics().get("cachedQueries")); eq(0L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("bindings"));
        });
        test("schema-lru-access-order-baseline", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec a = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").returns(String.class).selection(Selection.ALL).build();
                QuerySpec b = QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").returns(String.class).selection(Selection.ALL).build();
                QuerySpec c = QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").returns(String.class).selection(Selection.ALL).build();
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(a).status()); eq(1L, scope.diagnostics().get("parameterReads"));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(b).status()); eq(2L, scope.diagnostics().get("parameterReads"));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(a).status()); eq(2L, scope.diagnostics().get("parameterReads"));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(c).status()); eq(3L, scope.diagnostics().get("parameterReads"));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(b).status()); eq(4L, scope.diagnostics().get("parameterReads"));
                eq(2L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("cachedQueries")); eq(0L, scope.diagnostics().get("bindings"));
                scope.advanceCodeEpoch("schema lru baseline"); eq(0L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("parameterReads"));
            }
        });
        test("whole-table-schemas-from-second-read", () -> {
            for (MemberKind kind : MemberKind.values()) try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 16384)) {
                QuerySpec table = QuerySpec.builder(Target.class, kind).selection(Selection.ALL).resultLimit(16384).build();
                RawResolution first = scope.resolveRaw(table);
                long count = first.members().size(), reads = kind == MemberKind.FIELD ? 0L : count;
                check(count > 0 && first.receipt().coverage().complete(), "whole table " + kind);
                eq(0L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("parameterReads"));
                List<MemberDescriptor> expected = new ArrayList<>();
                for (Member member : first.members()) expected.add(MemberDescriptor.from(member));
                eq(expected, first.receipt().descriptors());
                for (int read = 2; read <= 3; read++) {
                    RawResolution again = scope.resolveRaw(table);
                    eq(first.members(), again.members()); eq(expected, again.receipt().descriptors()); eq(first.status(), again.status());
                    eq(count, scope.diagnostics().get("schemas")); eq(reads, scope.diagnostics().get("parameterReads"));
                }
            }
        });
        test("unnamed-all-query-applies-type-conditions-on-first-read", () -> {
            Method[] declared = ArrayList.class.getDeclaredMethods();
            for (String condition : new String[]{"returns", "assignable", "parameters", "arguments"}) try (CodeScope scope = CodeScope.open(LOADER)) {
                QuerySpec.Builder builder = QuerySpec.builder(ArrayList.class, MemberKind.METHOD).selection(Selection.ALL).resultLimit(16384);
                List<Member> expected = new ArrayList<>();
                for (Method method : declared) {
                    Class<?>[] types = method.getParameterTypes();
                    boolean accepted;
                    switch (condition) {
                        case "returns": accepted = method.getReturnType() == boolean.class; break;
                        case "assignable": accepted = Collection.class.isAssignableFrom(method.getReturnType()); break;
                        case "parameters": accepted = Arrays.equals(types, new Class<?>[]{int.class}); break;
                        default: accepted = types.length == 1 && CompatibilityPolicy.JAVA_INVOCATION.accepts(types[0], String.class);
                    }
                    if (accepted) expected.add(method);
                }
                switch (condition) {
                    case "returns": builder.returns(boolean.class); break;
                    case "assignable": builder.returnAssignableTo(Collection.class); break;
                    case "parameters": builder.parameters(int.class); break;
                    default: builder.arguments(CompatibilityPolicy.JAVA_INVOCATION, "a");
                }
                QuerySpec query = builder.build();
                check(!expected.isEmpty() && expected.size() < declared.length, "selective condition " + condition);
                eq(new HashSet<>(expected), new HashSet<>(scope.resolveRaw(query).members()));
                eq(new HashSet<>(expected), new HashSet<>(scope.resolveRaw(query).members()));
            }
        });
        test("close-releases-owned-graphs", () -> { CodeScope scope = CodeScope.open(LOADER); scope.resolve(QuerySpec.exact(descriptor("zero", "I"))); scope.close(); eq(0L, scope.diagnostics().get("bindings")); eq(0L, scope.diagnostics().get("schemas")); eq(0L, scope.diagnostics().get("cachedQueries")); check(!scope.usesLoader(LOADER), "closed identity"); Field loader = CodeScope.class.getDeclaredField("loader"); loader.setAccessible(true); eq(null, loader.get(scope)); });
        test("MVX-L03-two-loader-identity", () -> {
            try (URLClassLoader a = isolated(fixtures); URLClassLoader b = isolated(fixtures); CodeScope one = CodeScope.open(a); CodeScope two = CodeScope.open(b)) {
                Class<?> ac = Class.forName("fixture.LoaderFixture", false, a), bc = Class.forName("fixture.LoaderFixture", false, b); check(ac != bc, "distinct Class");
                QuerySpec portable = QuerySpec.exact(MemberDescriptor.method("fixture.LoaderFixture", "echo", "Lfixture/LoaderFixture;", "Lfixture/LoaderFixture;"));
                eq(ac, one.exportRaw(one.resolve(portable).requireSingle()).getDeclaringClass()); eq(bc, two.exportRaw(two.resolve(portable).requireSingle()).getDeclaringClass());
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, one.resolve(QuerySpec.builder(ac, MemberKind.METHOD).name("echo").parameters(bc).build()).status());
            }
        });
        test("same-name-members-from-two-loaders-use-distinct-binding-slots", () -> {
            try (URLClassLoader a = isolated(fixtures); URLClassLoader b = isolated(fixtures);
                 CodeScope scope = CodeScope.open(a, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                Class<?> first = Class.forName("fixture.LoaderFixture", false, a), second = Class.forName("fixture.LoaderFixture", false, b);
                check(first != second && first.getName().equals(second.getName()), "distinct loader identities");
                ResolutionResult ar = scope.resolve(QuerySpec.builder(first, MemberKind.METHOD).name("value").selection(Selection.ALL).build());
                ResolutionResult br = scope.resolve(QuerySpec.builder(second, MemberKind.METHOD).name("value").selection(Selection.ALL).build());
                eq(ResolutionStatus.ALL_MATCHES, ar.status()); eq(ResolutionStatus.ALL_MATCHES, br.status());
                ResolvedMember at = ar.members().get(0), bt = br.members().get(0);
                eq(at.descriptor(), bt.descriptor()); check(at.slot() != bt.slot(), "same descriptor does not merge Class identities");
                eq(first, scope.exportRaw(at).getDeclaringClass()); eq(second, scope.exportRaw(bt).getDeclaringClass());
                eq(2L, scope.diagnostics().get("bindings"));
                ResolutionResult overflow = scope.resolve(QuerySpec.builder(first, MemberKind.METHOD).name("echo").selection(Selection.ALL).build());
                eq(ResolutionStatus.PARTIAL, overflow.status()); eq("binding_capacity", overflow.receipt().reason());
                eq(first, scope.exportRaw(at).getDeclaringClass()); eq(second, scope.exportRaw(bt).getDeclaringClass());
                eq(2L, scope.diagnostics().get("bindings"));
            }
        });
        test("exact-type-cache-keyed-by-initiating-loader", () -> {
            try (URLClassLoader parent = isolated(fixtures); ChildFirstLoader mixed = new ChildFirstLoader(fixtures.toUri().toURL(), parent, "fixture.ShadowParam", "fixture.ShadowPeer")) {
                Class<?> parentOwner = Class.forName("fixture.ShadowOwner", false, mixed), peer = Class.forName("fixture.ShadowPeer", false, mixed);
                Class<?> parentParam = Class.forName("fixture.ShadowParam", false, parent), childParam = Class.forName("fixture.ShadowParam", false, mixed);
                check(parentOwner.getClassLoader() == parent && peer.getClassLoader() == mixed && parentParam != childParam, "fixture arrangement");
                MemberDescriptor ownerMethod = MemberDescriptor.method("fixture.ShadowOwner", "method", "Lfixture/ShadowParam;", "Lfixture/ShadowParam;");
                MemberDescriptor peerMethod = MemberDescriptor.method("fixture.ShadowPeer", "method", "Lfixture/ShadowParam;", "Lfixture/ShadowParam;");
                for (boolean ownerFirst : new boolean[]{true, false}) {
                    try (CodeScope scope = CodeScope.open(mixed)) {
                        for (int round = 0; round < 3; round++) for (int i = 0; i < 2; i++) {
                            boolean owner = (i == 0) == ownerFirst;
                            RawResolution raw = scope.resolveRaw(QuerySpec.exact(owner ? ownerMethod : peerMethod));
                            eq(ResolutionStatus.RESOLVED, raw.status()); Method method = (Method) raw.members().get(0);
                            eq(owner ? parentOwner : peer, method.getDeclaringClass());
                            eq(owner ? parentParam : childParam, method.getParameterTypes()[0]); eq(owner ? parentParam : childParam, method.getReturnType());
                        }
                        Map<?, ?> cache = loadedTypes(scope); eq(2, cache.size()); check(cache.containsKey(parent) && cache.containsKey(mixed), "one entry set per initiating loader");
                        eq(parentParam, ((Map<?, ?>) cache.get(parent)).get("Lfixture/ShadowParam;")); eq(childParam, ((Map<?, ?>) cache.get(mixed)).get("Lfixture/ShadowParam;"));
                        eq(parentOwner, ((Map<?, ?>) cache.get(mixed)).get("fixture.ShadowOwner")); eq(peer, ((Map<?, ?>) cache.get(mixed)).get("fixture.ShadowPeer"));
                        scope.advanceCodeEpoch("types"); eq(null, loadedTypes(scope));
                        eq(ResolutionStatus.RESOLVED, scope.resolveRaw(QuerySpec.exact(peerMethod)).status()); eq(null, loadedTypes(scope)); // first lookup of a resolver is uncached
                        eq(ResolutionStatus.RESOLVED, scope.resolveRaw(QuerySpec.exact(peerMethod)).status()); eq(1, loadedTypes(scope).size());
                        scope.close(); eq(null, loadedTypes(scope));
                    }
                }
            }
        });
        test("loaded-type-cache-bootstrap-owner-and-epoch", () -> {
            QuerySpec length = QuerySpec.exact(MemberDescriptor.method("java.lang.String", "length", "I"));
            try (CodeScope scope = CodeScope.open(null)) {
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(length).status());
                eq(null, loadedTypes(scope));
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(length).status());
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(length).status());
                Map<?, ?> snapshot = loadedTypes(scope);
                eq(1, snapshot.size());
                Map<?, ?> names = (Map<?, ?>) snapshot.get(null);
                eq(1, names.size());
                eq(String.class, names.get("java.lang.String"));
                scope.advanceCodeEpoch("bootstrap");
                eq(null, loadedTypes(scope));
            }
        });
        test("loaded-type-cache-refreshes-global-lru-across-loaders", () -> {
            QuerySpec length = QuerySpec.exact(MemberDescriptor.method("java.lang.String", "length", "I"));
            QuerySpec substring = QuerySpec.exact(MemberDescriptor.method("java.lang.String", "substring", "Ljava/lang/String;", "I"));
            QuerySpec intValue = QuerySpec.exact(MemberDescriptor.method("java.lang.Integer", "intValue", "I"));
            ClassLoader defining = String.class.getClassLoader();
            check(LOADER != defining, "test needs two distinct initiating loaders");
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(length).status()); // first lookup bypasses the cache
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(substring).status());
                Map<?, ?> filled = loadedTypes(scope);
                eq(2, filled.size());
                eq(String.class, ((Map<?, ?>) filled.get(LOADER)).get("java.lang.String"));
                eq(String.class, ((Map<?, ?>) filled.get(defining)).get("Ljava/lang/String;"));
                // Touch only the owner. The return descriptor in the other partition is now the global eldest.
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(length).status());
                eq(ResolutionStatus.RESOLVED, scope.resolveRaw(intValue).status());
                Map<?, ?> after = loadedTypes(scope);
                eq(1, after.size());
                check(!after.containsKey(defining), "empty loader partition must be removed");
                Map<?, ?> names = (Map<?, ?>) after.get(LOADER);
                eq(2, names.size());
                eq(String.class, names.get("java.lang.String"));
                eq(Integer.class, names.get("java.lang.Integer"));
            }
        });
        test("exact-type-cache-has-no-negative-entries-and-is-bounded", () -> {
            try (URLClassLoader parent = isolated(fixtures); FlakyLoader flaky = new FlakyLoader(fixtures.toUri().toURL(), parent, "fixture.ShadowParam")) {
                MemberDescriptor peerMethod = MemberDescriptor.method("fixture.ShadowPeer", "method", "Lfixture/ShadowParam;", "Lfixture/ShadowParam;");
                try (CodeScope scope = CodeScope.open(flaky)) {
                    ResolutionResult first = scope.resolve(QuerySpec.exact(peerMethod));
                    eq(ResolutionStatus.UNAVAILABLE, first.status()); eq("owner_type_unavailable", first.receipt().reason()); eq(1, flaky.failures.get());
                    eq(ResolutionStatus.RESOLVED, scope.resolve(QuerySpec.exact(peerMethod)).status()); // the failure was not cached
                }
            }
            // The same failure on the cached path: an unrelated first lookup makes the failing one the resolver's second.
            try (URLClassLoader parent = isolated(fixtures); FlakyLoader flaky = new FlakyLoader(fixtures.toUri().toURL(), parent, "fixture.ShadowParam")) {
                MemberDescriptor peerMethod = MemberDescriptor.method("fixture.ShadowPeer", "method", "Lfixture/ShadowParam;", "Lfixture/ShadowParam;");
                Class<?> parentParam = Class.forName("fixture.ShadowParam", false, parent);
                try (CodeScope scope = CodeScope.open(flaky)) {
                    eq(ResolutionStatus.RESOLVED, scope.resolveRaw(QuerySpec.exact(MemberDescriptor.method("java.lang.String", "length", "I"))).status());
                    eq(null, loadedTypes(scope)); eq(0, flaky.failures.get());
                    ResolutionResult failed = scope.resolve(QuerySpec.exact(peerMethod));
                    eq(ResolutionStatus.UNAVAILABLE, failed.status()); eq("owner_type_unavailable", failed.receipt().reason()); eq(1, flaky.failures.get());
                    Map<?, ?> names = (Map<?, ?>) loadedTypes(scope).get(flaky);
                    check(names.containsKey("fixture.ShadowPeer") && !names.containsKey("Lfixture/ShadowParam;"), "only the successful owner lookup is cached: " + names.keySet());
                    RawResolution resolved = scope.resolveRaw(QuerySpec.exact(peerMethod));
                    eq(ResolutionStatus.RESOLVED, resolved.status()); eq(parentParam, ((Method) resolved.members().get(0)).getParameterTypes()[0]);
                    eq(parentParam, ((Map<?, ?>) loadedTypes(scope).get(flaky)).get("Lfixture/ShadowParam;"));
                }
            }
            try (CodeScope small = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 3)) {
                for (Method method : String.class.getDeclaredMethods()) if (Modifier.isPublic(method.getModifiers())) small.resolveRaw(QuerySpec.exact(MemberDescriptor.from(method)));
                int entries = 0; for (Object names : loadedTypes(small).values()) entries += ((Map<?, ?>) names).size();
                eq(3, entries);
            }
        });
        test("loader-shadow-exact-provider-and-structural-use-owner-signature-identity", () -> {
            try (URLClassLoader parent = isolated(fixtures);
                 ShadowLoader parentOwner = new ShadowLoader(fixtures.toUri().toURL(), parent, false);
                 ShadowLoader childOwner = new ShadowLoader(fixtures.toUri().toURL(), parent, true)) {
                Class<?> parentType = Class.forName("fixture.ShadowParam", false, parent);
                Class<?> parentDefinedOwner = Class.forName("fixture.ShadowOwner", false, parent);
                Class<?> parentShadow = Class.forName("fixture.ShadowParam", false, parentOwner);
                Class<?> childType = Class.forName("fixture.ShadowParam", false, childOwner);
                Class<?> childDefinedOwner = Class.forName("fixture.ShadowOwner", false, childOwner);
                check(parentType != parentShadow && parentType != childType && parentShadow != childType, "same binary name has distinct class identities");
                check(Class.forName("fixture.ShadowOwner", false, parentOwner) == parentDefinedOwner, "owner delegated to parent");
                check(childDefinedOwner.getClassLoader() == childOwner, "owner defined by child");
                verifyShadowMembers(parentOwner, parentDefinedOwner, parentType);
                verifyShadowMembers(childOwner, childDefinedOwner, childType);
            }
        });
        test("lookup-does-not-initialize", () -> {
            System.clearProperty("meguviz.fixture.initialized");
            try (URLClassLoader loader = isolated(fixtures); CodeScope scope = CodeScope.open(loader)) {
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method("fixture.LoaderFixture", "value", "Ljava/lang/String;"))).requireSingle());
                eq(null, System.getProperty("meguviz.fixture.initialized")); eq("fixture", plan.invoke(null, new Object[0])); eq("yes", System.getProperty("meguviz.fixture.initialized"));
            } finally { System.clearProperty("meguviz.fixture.initialized"); }
        });
        test("missing-signature-no-false-unique", () -> {
            try (URLClassLoader loader = isolated(missing); CodeScope scope = CodeScope.open(loader)) {
                ResolutionResult structural = scope.resolve(QuerySpec.builder("fixture.MissingSignatureFixture", MemberKind.METHOD).name("available").build());
                eq(ResolutionStatus.PARTIAL, structural.status()); check(!structural.receipt().coverage().complete(), "unknown signature");
                ResolutionResult exact = scope.resolve(QuerySpec.exact(MemberDescriptor.method("fixture.MissingSignatureFixture", "available", "Ljava/lang/String;")));
                check(exact.status() == ResolutionStatus.PARTIAL || exact.status() == ResolutionStatus.RESOLVED, "VM-dependent exact reflection surface");
            }
        });
        test("retained-plan-does-not-retain-loader-after-close", () -> {
            Object[] retained = closedPlan(); WeakReference<?> weak = (WeakReference<?>) retained[0];
            for (int i = 0; i < 30 && weak.get() != null; i++) { System.gc(); Thread.sleep(10); }
            System.out.println("GC_OBSERVATION loaderCollected=" + (weak.get() == null) + " (observation, no immediate-GC guarantee)");
            expect(StalePlanException.class, () -> ((MethodPlan) retained[1]).invoke(null, new Object[0]));
        });
    }
    private static void providerContracts() {
        test("MVX-X01-conflicting-provider", () -> expect(IllegalArgumentException.class, () -> ProviderRegistry.create(Arrays.asList(new Provider("a", "same"), new Provider("b", "same")))));
        test("duplicate-provider-id", () -> expect(IllegalArgumentException.class, () -> ProviderRegistry.create(Arrays.asList(new Provider("a", ""), new Provider("a", "")))));
        test("MVX-V01-unknown-spi-major", () -> { Provider provider = new Provider("new", ""); provider.major = 2; expect(IllegalArgumentException.class, () -> ProviderRegistry.create(Collections.singletonList(provider))); });
        test("provider-dependency-cycle", () -> { Provider a = new Provider("a", ""), b = new Provider("b", ""); a.dependencies = Collections.singletonList("b"); b.dependencies = Collections.singletonList("a"); expect(IllegalArgumentException.class, () -> ProviderRegistry.create(Arrays.asList(a,b))); });
        test("provider-deterministic-install-order", () -> { Provider a = new Provider("a", ""), b = new Provider("b", ""); b.dependencies = Collections.singletonList("a"); try (ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(b,a))) { eq(Arrays.asList("a","b"), registry.installationOrder()); } });
        test("provider-explicit-conflict-owner", () -> { try (ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(new Provider("a","cap"),new Provider("b","cap")), Collections.singletonMap("cap","b"))) { eq(Collections.singletonList("b"), registry.installationOrder()); } });
        test("provider-registry-checked-close-continues-reverse-order", () -> {
            IOException original = new IOException("checked cleanup"); List<String> order = new ArrayList<>();
            Provider a = new Provider("a", ""), b = new Provider("b", ""); a.closeOrder = order; b.closeOrder = order; b.closeFailure = original;
            ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(a, b));
            IOException caught = expect(IOException.class, registry::close);
            check(caught == original, "checked cleanup throwable preserved"); eq(Arrays.asList("b", "a"), order); eq(1, a.closes.get()); eq(1, b.closes.get());
            registry.close(); eq(1, a.closes.get()); eq(1, b.closes.get());
        });
        test("scope-explicit-close-propagates-original-checked-failure", () -> {
            IOException original = new IOException("checked cleanup"); Provider provider = new Provider("p", ""); provider.closeFailure = original;
            CodeScope scope = providerScope(provider); IOException caught = expect(IOException.class, scope::close);
            check(caught == original, "explicit close preserves checked throwable"); eq(IOException.class.getName(), scope.closeFailureType());
            eq(CodeScope.State.CLOSED, scope.state()); eq(1, provider.closes.get()); scope.close();
        });
        test("scope-explicit-close-interruption-preserves-flag", () -> {
            InterruptedException original = new InterruptedException("checked cleanup"); Provider provider = new Provider("p", ""); provider.closeFailure = original;
            try {
                CodeScope scope = providerScope(provider); InterruptedException caught = expect(InterruptedException.class, scope::close);
                check(caught == original, "explicit close preserves interrupted throwable"); check(Thread.currentThread().isInterrupted(), "close interruption preserved");
                eq(InterruptedException.class.getName(), scope.closeFailureType()); eq(CodeScope.State.CLOSED, scope.state());
            } finally { Thread.interrupted(); }
        });
        test("provider-close-later-provider-cannot-clear-interrupted-failure", () -> {
            InterruptedException original = new InterruptedException("first cleanup"); List<String> order = new ArrayList<>();
            Provider a = new Provider("a", ""), b = new Provider("b", ""); a.closeOrder = order; b.closeOrder = order;
            a.clearInterruptOnClose = true; b.closeFailure = original;
            try {
                ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(a, b));
                InterruptedException caught = expect(InterruptedException.class, registry::close);
                check(caught == original, "checked cleanup throwable preserved"); eq(Arrays.asList("b", "a"), order);
                check(a.closeSawInterrupt.get(), "later provider saw and cleared interrupt");
                check(Thread.currentThread().isInterrupted(), "later provider cannot erase observed interruption");
            } finally { Thread.interrupted(); }
        });
        test("provider-close-fatal-path-restores-observed-interrupt", () -> {
            InterruptedException interrupted = new InterruptedException("first cleanup"); SyntheticFatal fatal = new SyntheticFatal();
            List<String> order = new ArrayList<>(); Provider a = new Provider("a", ""), b = new Provider("b", "");
            a.closeOrder = order; b.closeOrder = order; a.clearInterruptOnClose = true; a.closeFailure = fatal; b.closeFailure = interrupted;
            try {
                ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(a, b));
                check(expect(SyntheticFatal.class, registry::close) == fatal, "fatal cleanup propagates");
                eq(Arrays.asList("b", "a"), order); check(a.closeSawInterrupt.get(), "fatal provider cleared observed interruption");
                check(Thread.currentThread().isInterrupted(), "fatal path preserves observed interruption");
            } finally { Thread.interrupted(); }
        });
        test("scope-explicit-close-does-not-swallow-fatal", () -> {
            SyntheticFatal original = new SyntheticFatal(); Provider provider = new Provider("p", ""); provider.closeFailure = original;
            CodeScope scope = providerScope(provider); SyntheticFatal caught = expect(SyntheticFatal.class, scope::close);
            check(caught == original, "fatal cleanup propagates"); eq(CodeScope.State.CLOSED, scope.state());
        });
        test("provider-partial-unique-stays-partial", () -> { Provider provider = new Provider("p", ""); provider.complete = false; try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.PARTIAL, scope.resolve(providerQuery()).status()); } });
        test("provider-wrong-identity-stale", () -> { Provider provider = new Provider("p", ""); provider.fingerprint = "wrong"; try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.STALE, scope.resolve(providerQuery()).status()); } });
        test("provider-runtime-filtered-partial", () -> { Provider provider = new Provider("p", ""); provider.candidates = Arrays.asList(descriptor("zero","I"), descriptor("missing","I")); try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.PARTIAL, scope.resolve(providerQuery()).status()); } });
        test("provider-duplicate-runtime-dedup", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = Arrays.asList(descriptor("zero","I"),descriptor("zero","I"));
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                ResolvedMember unique = scope.resolve(providerQuery()).requireSingle();
                ResolutionResult all = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.ALL_MATCHES, all.status()); check(all.receipt().coverage().complete(), "duplicate provider candidates independently verified");
                eq(1, all.members().size()); eq(Collections.singletonList(descriptor("zero", "I")), all.receipt().descriptors());
                eq(unique.slot(), all.members().get(0).slot()); eq(1L, scope.diagnostics().get("bindings"));
            }
        });
        test("provider-partial-dedup-preserves-existing-and-new-bindings", () -> {
            Provider provider = new Provider("p", ""); provider.complete = false;
            provider.candidates = Arrays.asList(descriptor("zero", "I"), descriptor("zero", "I"), descriptor("one", "I", "I"), descriptor("one", "I", "I"));
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                ResolvedMember prior = scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle();
                MethodPlan existing = scope.bindMethod(prior);
                QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.ALL).provider("p").build();
                ResolutionResult partial = scope.resolve(query);
                eq(ResolutionStatus.PARTIAL, partial.status()); check(!partial.receipt().coverage().complete(), "provider partial remains incomplete");
                eq(Arrays.asList(descriptor("zero", "I"), descriptor("one", "I", "I")), partial.receipt().descriptors());
                eq(2, partial.members().size()); eq(prior.slot(), partial.members().get(0).slot()); eq(2L, scope.diagnostics().get("bindings"));
                eq(0, existing.invoke(new Target(), new Object[0])); eq(3, scope.bindMethod(partial.members().get(1)).invoke(new Target(), new Object[]{3}));
                ResolutionResult repeated = scope.resolve(query); eq(ResolutionStatus.PARTIAL, repeated.status()); eq(2, provider.discoveries.get());
                eq(2L, scope.diagnostics().get("bindings")); eq(1L, scope.diagnostics().get("cachedQueries"));
            }
        });
        test("provider-candidate-outside-domain", () -> { Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(MemberDescriptor.method(String.class.getName(),"length","I")); try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.PARTIAL, scope.resolve(providerQuery()).status()); } });
        test("provider-weak-identity-rejected", () -> { try (CodeScope scope = CodeScope.open(LOADER); ProviderRegistry registry = ProviderRegistry.create(Collections.singletonList(new Provider("p","")))) { expect(IllegalArgumentException.class, () -> scope.installProviders(registry, CodeIdentity.unverified("fixture", QuerySpec.RULE_VERSION))); } });
        test("provider-snapshot-owned-and-frozen", () -> { Provider provider = new Provider("p", ""); CodeScope scope = providerScope(provider); scope.resolve(providerQuery()); try (ProviderRegistry registry = ProviderRegistry.create(Collections.singletonList(new Provider("other","")))) { expect(IllegalStateException.class, () -> scope.installProviders(registry, IDENTITY)); } scope.close(); scope.close(); eq(1, provider.closes.get()); });
        test("provider-epoch-requires-new-content-identity", () -> { Provider provider = new Provider("p", ""); try (CodeScope scope = providerScope(provider)) { scope.resolve(providerQuery()).requireSingle(); scope.advanceCodeEpoch("changed code"); eq(ResolutionStatus.UNAVAILABLE, scope.resolve(providerQuery()).status()); } });
        test("MVX-X02-bound-10000-no-candidate-checks", () -> {
            Provider provider = new Provider("p", ""); try (CodeScope scope = providerScope(provider)) {
                MethodPlan plan = scope.bindMethod(scope.resolve(providerQuery()).requireSingle()); long before = scope.diagnostics().get("candidateChecks");
                Target target = new Target(); for (int i = 0; i < 10000; i++) eq(0, plan.invoke(target, new Object[0]));
                eq(before, scope.diagnostics().get("candidateChecks")); eq(1, provider.discoveries.get());
            }
        });
        test("provider-independent-finite-domain-replay", () -> { Provider provider = new Provider("p", ""); try (CodeScope scope = providerScope(provider)) { ResolutionResult result = scope.resolve(providerQuery()); Method expected = Target.class.getDeclaredMethod("zero"); eq(expected, scope.exportRaw(result.requireSingle())); eq(Target.class.getName()+"#zero()I", result.receipt().descriptors().get(0).signature()); } });
        test("provider-complete-claim-does-not-prove-unique", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(descriptor("pick","Ljava/lang/String;","Ljava/lang/String;"));
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class,MemberKind.METHOD).name("pick").provider("p").build());
                eq(ResolutionStatus.PARTIAL,result.status()); eq("provider_coverage_not_proven",result.receipt().reason());
            }
        });
        test("provider-complete-claim-does-not-prove-absence", () -> { Provider provider = new Provider("p", ""); provider.candidates = Collections.emptyList(); try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.PARTIAL,scope.resolve(providerQuery()).status()); } });
        test("provider-first-preserves-declared-and-java-public-order", () -> {
            for (Hierarchy hierarchy : new Hierarchy[]{Hierarchy.DECLARED, Hierarchy.JAVA_PUBLIC}) {
                Method[] domain = hierarchy == Hierarchy.JAVA_PUBLIC ? Target.class.getMethods() : Target.class.getDeclaredMethods();
                List<MemberDescriptor> reversed = new ArrayList<>();
                for (Method method : domain) if (method.getName().equals("pick")) reversed.add(MemberDescriptor.from(method));
                eq(2, reversed.size()); Collections.reverse(reversed);
                Provider provider = new Provider("p", ""); provider.candidates = reversed;
                try (CodeScope scope = providerScope(provider)) {
                    QuerySpec direct = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").hierarchy(hierarchy).selection(Selection.FIRST).build();
                    QuerySpec supplied = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").hierarchy(hierarchy).selection(Selection.FIRST).provider("p").build();
                    ResolutionResult expected = scope.resolve(direct), actual = scope.resolve(supplied);
                    eq(ResolutionStatus.RESOLVED, expected.status()); eq(ResolutionStatus.RESOLVED, actual.status());
                    Method first = (Method) scope.exportRaw(expected.requireSingle()), provided = (Method) scope.exportRaw(actual.requireSingle());
                    Method other = Arrays.stream(domain).filter(method -> MemberDescriptor.from(method).equals(reversed.get(0))).findFirst().orElseThrow();
                    check(!Objects.equals(first.invoke(new Target(), new Object[]{null}), other.invoke(new Target(), new Object[]{null})), "fixture candidates produce different values");
                    check(!reversed.get(0).equals(MemberDescriptor.from(first)), "fixture reverses actual first");
                    eq(first, provided); eq(first.invoke(new Target(), new Object[]{null}), provided.invoke(new Target(), new Object[]{null}));
                }
            }
        });
        test("provider-first-superclasses-preserves-shadowing-order", () -> {
            Field child = Child.class.getDeclaredField("shadow"), parent = Parent.class.getDeclaredField("shadow");
            Provider provider = new Provider("p", ""); provider.candidates = Arrays.asList(MemberDescriptor.from(parent), MemberDescriptor.from(child));
            try (CodeScope scope = providerScope(provider)) {
                QuerySpec direct = QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).build();
                QuerySpec supplied = QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).provider("p").build();
                ResolutionResult expected = scope.resolve(direct), actual = scope.resolve(supplied);
                eq(ResolutionStatus.RESOLVED, expected.status()); eq(ResolutionStatus.RESOLVED, actual.status());
                Field first = (Field) scope.exportRaw(expected.requireSingle()), provided = (Field) scope.exportRaw(actual.requireSingle());
                Child target = new Child(); target.shadow = "child"; ((Parent) target).shadow = 17;
                check(!Objects.equals(child.get(target), parent.get(target)), "hidden fields have different values");
                eq(child, first); eq(first, provided); eq(first.get(target), provided.get(target));
            }
        });
        test("provider-first-incomplete-does-not-claim-success", () -> {
            List<MemberDescriptor> reversed = new ArrayList<>();
            for (Method method : Target.class.getDeclaredMethods()) if (method.getName().equals("pick")) reversed.add(MemberDescriptor.from(method));
            eq(2, reversed.size()); Collections.reverse(reversed);
            for (boolean providerClaimsComplete : new boolean[]{false, true}) {
                Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(reversed.get(0)); provider.complete = providerClaimsComplete;
                try (CodeScope scope = providerScope(provider)) {
                    ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).provider("p").build());
                    eq(ResolutionStatus.PARTIAL, result.status()); check(!result.receipt().coverage().complete(), "incomplete set cannot prove first");
                }
            }
        });
        test("provider-java-public-rejects-private", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(descriptor("privateValue","I"));
            try (CodeScope scope = providerScope(provider)) { eq(ResolutionStatus.PARTIAL,scope.resolve(QuerySpec.builder(Target.class,MemberKind.METHOD).name("privateValue").hierarchy(Hierarchy.JAVA_PUBLIC).provider("p").build()).status()); }
        });
        test("provider-explicit-cancellation-is-distinct", () -> { Provider provider = new Provider("p", ""); provider.cancel=true; try (CodeScope scope=providerScope(provider)) { eq(ResolutionStatus.CANCELLED,scope.resolve(providerQuery()).status()); eq(0L,scope.diagnostics().get("cachedQueries")); } });
        test("provider-empty-result-interrupted-is-not-complete-absence", () -> {
            eq(0, EmptyTarget.class.getDeclaredMethods().length);
            for (Class<?> owner : new Class<?>[]{EmptyTarget.class, Target.class}) {
                Provider provider = new Provider("p", ""); provider.candidates = Collections.emptyList(); provider.interruptBeforeReturn = true;
                try (CodeScope scope = providerScope(provider)) {
                    QuerySpec query = QuerySpec.builder(owner, MemberKind.METHOD).name("missing").selection(Selection.ALL).provider("p").build();
                    ResolutionResult result = scope.resolve(query);
                    eq(ResolutionStatus.CANCELLED, result.status()); check(!result.receipt().coverage().complete(), "interrupted result is incomplete");
                    check(Thread.currentThread().isInterrupted(), "provider interrupt preserved"); eq(0L, scope.diagnostics().get("cachedQueries"));
                    eq(1, provider.discoveries.get());
                } finally { Thread.interrupted(); }
            }
        });
        test("provider-empty-result-without-interruption-is-complete-absence", () -> {
            eq(0, EmptyTarget.class.getDeclaredMethods().length);
            for (Class<?> owner : new Class<?>[]{EmptyTarget.class, Target.class}) {
                Provider provider = new Provider("p", ""); provider.candidates = Collections.emptyList();
                try (CodeScope scope = providerScope(provider)) {
                    QuerySpec query = QuerySpec.builder(owner, MemberKind.METHOD).name("missing").selection(Selection.ALL).provider("p").build();
                    ResolutionResult result = scope.resolve(query);
                    eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, result.status()); check(result.receipt().coverage().complete(), "complete empty domain");
                    check(!Thread.currentThread().isInterrupted(), "thread not interrupted"); eq(0L, scope.diagnostics().get("cachedQueries"));
                }
            }
        });
        test("provider-interruption-with-full-binding-capacity-stays-cancelled", () -> {
            Provider provider = new Provider("p", ""); provider.interruptFlagDescriptorAfterDiscovery = true;
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                MethodPlan existing = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("one", "I", "I"))).requireSingle());
                eq(1L, scope.diagnostics().get("bindings"));
                ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.CANCELLED, result.status()); eq("interrupted", result.receipt().reason());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, result.receipt().interruptionOrigin());
                check(!result.receipt().coverage().complete(), "cancelled coverage incomplete"); check(Thread.currentThread().isInterrupted(), "interrupt preserved");
                check(result.members().isEmpty() && result.receipt().descriptors().isEmpty(), "capacity failure exposes no unbound members");
                eq(1L, scope.diagnostics().get("bindings")); eq(3, existing.invoke(new Target(), new Object[]{3}));
                check(Thread.currentThread().isInterrupted(), "existing plan preserves interrupt");
            } finally { Thread.interrupted(); }
        });
        test("provider-interruption-with-available-capacity-retains-partial-members", () -> {
            Provider provider = new Provider("p", ""); provider.interruptFlagDescriptorAfterDiscovery = true;
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                MethodPlan existing = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("one", "I", "I"))).requireSingle());
                ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.CANCELLED, result.status()); eq("interrupted", result.receipt().reason());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, result.receipt().interruptionOrigin());
                check(!result.receipt().coverage().complete(), "cancelled coverage incomplete"); check(Thread.currentThread().isInterrupted(), "interrupt preserved");
                eq(1, result.members().size()); eq(descriptor("zero", "I"), result.members().get(0).descriptor());
                eq(Collections.singletonList(descriptor("zero", "I")), result.receipt().descriptors());
                eq(Target.class.getDeclaredMethod("zero"), scope.exportRaw(result.members().get(0)));
                eq(2L, scope.diagnostics().get("bindings")); eq(3, existing.invoke(new Target(), new Object[]{3}));
            } finally { Thread.interrupted(); }
        });
        test("provider-noninterrupted-binding-capacity-remains-partial", () -> {
            Provider provider = new Provider("p", "");
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                MethodPlan existing = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("one", "I", "I"))).requireSingle());
                ResolutionResult result = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.PARTIAL, result.status()); eq("binding_capacity", result.receipt().reason());
                eq(1L, scope.diagnostics().get("bindings")); eq(3, existing.invoke(new Target(), new Object[]{3}));
                check(!Thread.currentThread().isInterrupted(), "noninterrupted query");
            }
        });
    }
    private static void providerArityContracts() {
        String owner = ArityFixture.class.getName();
        MemberDescriptor methodInt = MemberDescriptor.method(owner, "choose", "V", "I");
        MemberDescriptor methodString = MemberDescriptor.method(owner, "choose", "V", "Ljava/lang/String;");
        List<MemberDescriptor> methods = Arrays.asList(MemberDescriptor.method(owner, "choose", "V"), methodInt,
                methodString, MemberDescriptor.method(owner, "choose", "V", "I", "I"));
        MemberDescriptor constructorInt = MemberDescriptor.constructor(owner, "I");
        MemberDescriptor constructorString = MemberDescriptor.constructor(owner, "Ljava/lang/String;");
        List<MemberDescriptor> constructors = Arrays.asList(MemberDescriptor.constructor(owner), constructorInt,
                constructorString, MemberDescriptor.constructor(owner, "I", "I"));
        List<MemberDescriptor> fields = Arrays.asList(MemberDescriptor.field(owner, "first", "I"),
                MemberDescriptor.field(owner, "second", "Ljava/lang/String;"));
        test("provider-coverage-mixed-arity-methods", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = methods;
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD)
                        .name("choose").parameterCount(1).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.ALL_MATCHES, result.status());
                check(result.receipt().coverage().complete(), "method domain independently verified");
                eq(new HashSet<>(Arrays.asList(methodInt, methodString)), new HashSet<>(result.receipt().descriptors()));
                eq(4, result.receipt().coverage().inspected());
            }
        });
        test("provider-coverage-mixed-arity-constructors", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = constructors;
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.CONSTRUCTOR)
                        .parameterCount(1).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.ALL_MATCHES, result.status());
                check(result.receipt().coverage().complete(), "constructor domain independently verified");
                eq(new HashSet<>(Arrays.asList(constructorInt, constructorString)), new HashSet<>(result.receipt().descriptors()));
                eq(4, result.receipt().coverage().inspected());
            }
        });
        test("provider-coverage-field-arity-zero-and-nonzero", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = fields;
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult zero = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.FIELD)
                        .parameterCount(0).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.ALL_MATCHES, zero.status()); check(zero.receipt().coverage().complete(), "zero-arity fields complete");
                eq(new HashSet<>(fields), new HashSet<>(zero.receipt().descriptors()));
                ResolutionResult one = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.FIELD)
                        .parameterCount(1).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, one.status());
                check(one.receipt().coverage().complete(), "nonzero-arity fields empty and complete");
                check(one.members().isEmpty(), "no field has parameters");
            }
        });
        test("provider-coverage-arity-missing-candidate-is-partial", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(methodInt);
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD)
                        .name("choose").parameterCount(1).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.PARTIAL, result.status());
                check(!result.receipt().coverage().complete(), "missing same-arity overload cannot prove completeness");
                eq("provider_coverage_not_proven", result.receipt().reason());
            }
        });
        test("provider-coverage-arity-verifier-budget-is-partial", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = Arrays.asList(methodInt, methodString);
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD)
                        .name("choose").parameterCount(1).selection(Selection.ALL).candidateBudget(2).provider("p").build());
                eq(ResolutionStatus.PARTIAL, result.status());
                check(!result.receipt().coverage().complete(), "verifier budget cannot prove completeness");
                eq("provider_coverage_not_proven", result.receipt().reason());
            }
        });
        test("provider-coverage-arity-provider-partial-stays-partial", () -> {
            Provider provider = new Provider("p", ""); provider.candidates = methods; provider.complete = false;
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD)
                        .name("choose").parameterCount(1).selection(Selection.ALL).provider("p").build());
                eq(ResolutionStatus.PARTIAL, result.status());
                check(!result.receipt().coverage().complete(), "provider partial is never upgraded");
            }
        });
    }
    private static void concurrencyContracts() {
        test("close-in-flight-target-nonblocking", () -> {
            CodeScope scope = CodeScope.open(LOADER); Blocking target = new Blocking(); MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Blocking.class.getName(),"run","I"))).requireSingle());
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Object> result = executor.submit(() -> plan.invoke(target, new Object[0])); await(target.entered);
                scope.close(); eq(CodeScope.State.RETIRING, scope.state()); expect(StalePlanException.class, () -> plan.invoke(target, new Object[0]));
                target.exit.countDown(); eq(1, result.get(3, TimeUnit.SECONDS)); eq(CodeScope.State.CLOSED, scope.state());
            } finally { target.exit.countDown(); scope.close(); executor.shutdownNow(); }
        });
        test("interrupted-query-preserves-flag", () -> { try (CodeScope scope = CodeScope.open(LOADER)) { Thread.currentThread().interrupt(); eq(ResolutionStatus.CANCELLED, scope.resolve(QuerySpec.exact(descriptor("zero","I"))).status()); check(Thread.currentThread().isInterrupted(), "interrupt preserved"); } finally { Thread.interrupted(); } });
        test("receipt-legacy-constructor-interruption-origin-unknown", () -> {
            ResolutionReceipt receipt = new ResolutionReceipt("fixture", Selection.UNIQUE, ResolutionStatus.CANCELLED,
                    new Coverage("fixture", false, 0, "wait_interrupted"), Collections.emptyList(), "wait_interrupted", null);
            eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, receipt.interruptionOrigin());
        });
        test("owner-descriptor-sneaky-interrupt-is-not-waiter", () -> {
            Provider provider = new Provider("p", ""); provider.interruptDescriptorAfterDiscovery = true;
            try (CodeScope scope = providerScope(provider)) {
                ResolutionResult result = scope.resolve(providerQuery());
                eq(1, provider.discoveries.get()); eq(ResolutionStatus.CANCELLED, result.status());
                eq("wait_interrupted", result.receipt().reason()); eq(null, result.receipt().causeType());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, result.receipt().interruptionOrigin());
                check(Thread.currentThread().isInterrupted(), "owner interrupt preserved");
            } finally { Thread.interrupted(); }
        });
        test("scope-waiter-interrupt-is-isolated-and-classified", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1);
            ExecutorService executor = Executors.newSingleThreadExecutor(); AtomicReference<ResolutionResult> waiterResult = new AtomicReference<>();
            AtomicBoolean waiterFlag = new AtomicBoolean(); AtomicReference<Throwable> waiterFailure = new AtomicReference<>();
            try (CodeScope scope = providerScope(provider)) {
                Future<ResolutionResult> owner = executor.submit(() -> scope.resolve(providerQuery())); await(provider.entered);
                Thread waiter = new Thread(() -> { try { waiterResult.set(scope.resolve(providerQuery())); waiterFlag.set(Thread.currentThread().isInterrupted()); } catch (Throwable failure) { waiterFailure.set(failure); } });
                waiter.start(); awaitScopeWaiter(scope, waiter); waiter.interrupt(); waiter.join(2000);
                check(!waiter.isAlive(), "waiter finished"); eq(null, waiterFailure.get());
                ResolutionResult result = waiterResult.get(); eq(ResolutionStatus.CANCELLED, result.status()); eq("wait_interrupted", result.receipt().reason());
                eq(ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER, result.receipt().interruptionOrigin()); check(waiterFlag.get(), "waiter interrupt preserved");
                check(!owner.isDone(), "waiter did not cancel owner"); provider.exit.countDown(); owner.get(3, TimeUnit.SECONDS).requireSingle(); eq(1, provider.discoveries.get());
            } finally { provider.exit.countDown(); executor.shutdownNow(); }
        });
        test("shared-owner-descriptor-sneaky-interrupt-preserves-waiter-failure", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1); provider.interruptDescriptorAfterDiscovery = true;
            ExecutorService executor = Executors.newSingleThreadExecutor(); AtomicBoolean ownerFlag = new AtomicBoolean(), waiterFlag = new AtomicBoolean();
            AtomicReference<Throwable> waiterFailure = new AtomicReference<>();
            try (CodeScope scope = providerScope(provider)) {
                Future<ResolutionResult> owner = executor.submit(() -> { ResolutionResult result = scope.resolve(providerQuery()); ownerFlag.set(Thread.currentThread().isInterrupted()); return result; }); await(provider.entered);
                Thread waiter = new Thread(() -> { try { scope.resolve(providerQuery()); waiterFailure.set(new AssertionError("expected owner failure")); } catch (Throwable failure) { waiterFailure.set(failure); } finally { waiterFlag.set(Thread.currentThread().isInterrupted()); } });
                waiter.start(); awaitScopeWaiter(scope, waiter); provider.exit.countDown();
                ResolutionResult result = owner.get(3, TimeUnit.SECONDS); waiter.join(2000); check(!waiter.isAlive(), "waiter finished");
                eq(ResolutionStatus.CANCELLED, result.status()); eq("wait_interrupted", result.receipt().reason());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, result.receipt().interruptionOrigin()); check(ownerFlag.get(), "owner interrupt preserved");
                check(waiterFailure.get() instanceof IllegalStateException, "waiter sees owner failure");
                check(waiterFailure.get().getCause() instanceof InterruptedException, "waiter sees original owner failure as cause");
                check(!waiterFlag.get(), "waiter was not interrupted"); eq(1, provider.discoveries.get());
            } finally { provider.exit.countDown(); executor.shutdownNow(); }
        });
        test("shared-provider-interruption-is-not-waiter-interruption", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1); provider.interruptAfterWait = true;
            ExecutorService executor = Executors.newSingleThreadExecutor(); AtomicBoolean ownerFlag = new AtomicBoolean(), waiterFlag = new AtomicBoolean();
            AtomicReference<ResolutionResult> waiterResult = new AtomicReference<>(); AtomicReference<Throwable> waiterFailure = new AtomicReference<>();
            try (CodeScope scope = providerScope(provider)) {
                Future<ResolutionResult> owner = executor.submit(() -> { ResolutionResult result = scope.resolve(providerQuery()); ownerFlag.set(Thread.currentThread().isInterrupted()); return result; }); await(provider.entered);
                Thread waiter = new Thread(() -> { try { waiterResult.set(scope.resolve(providerQuery())); waiterFlag.set(Thread.currentThread().isInterrupted()); } catch (Throwable failure) { waiterFailure.set(failure); } });
                waiter.start(); awaitScopeWaiter(scope, waiter); provider.exit.countDown();
                ResolutionResult ownerResult = owner.get(3, TimeUnit.SECONDS); waiter.join(2000); check(!waiter.isAlive(), "waiter finished"); eq(null, waiterFailure.get());
                ResolutionResult shared = waiterResult.get(); check(ownerResult == shared, "shared owner result");
                eq(ResolutionStatus.CANCELLED, shared.status()); eq("provider_interrupted", shared.receipt().reason()); eq(InterruptedException.class.getName(), shared.receipt().causeType());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, shared.receipt().interruptionOrigin()); check(ownerFlag.get(), "owner interrupt preserved"); check(!waiterFlag.get(), "waiter was not interrupted"); eq(1, provider.discoveries.get());
            } finally { provider.exit.countDown(); executor.shutdownNow(); }
        });
        test("last-release-provider-close-preserves-query-interruption", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1);
            provider.interruptAfterWait = true; provider.clearInterruptOnClose = true;
            CodeScope scope = providerScope(provider); AtomicReference<ResolutionResult> result = new AtomicReference<>();
            AtomicReference<Throwable> failure = new AtomicReference<>(); AtomicBoolean callerFlag = new AtomicBoolean();
            Thread owner = new Thread(() -> { try { result.set(scope.resolve(providerQuery())); callerFlag.set(Thread.currentThread().isInterrupted()); } catch (Throwable error) { failure.set(error); } });
            try {
                owner.start(); await(provider.entered);
                Field field = CodeScope.class.getDeclaredField("coordinator"); field.setAccessible(true); Object coordinator = field.get(scope);
                synchronized (coordinator) {
                    provider.exit.countDown(); long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2); boolean blocked = false;
                    while (System.nanoTime() < deadline) {
                        if (owner.getState() == Thread.State.BLOCKED) {
                            for (StackTraceElement frame : owner.getStackTrace()) if (frame.getClassName().equals(QueryCoordinator.class.getName()) && frame.getMethodName().equals("execute")) blocked = true;
                        }
                        if (blocked) break; Thread.yield();
                    }
                    check(blocked, "owner completed query and is blocked removing flight"); eq(0, provider.closes.get());
                    scope.close(); eq(CodeScope.State.RETIRING, scope.state());
                }
                owner.join(3000); check(!owner.isAlive(), "owner finished"); eq(null, failure.get());
                eq(ResolutionStatus.CANCELLED, result.get().status()); eq("provider_interrupted", result.get().receipt().reason());
                check(provider.closeSawInterrupt.get(), "provider observed and cleared interrupt");
                check(callerFlag.get(), "last release preserved caller interrupt"); eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state());
            } finally { provider.exit.countDown(); owner.interrupt(); owner.join(3000); scope.close(); }
        });
        test("single-flight-shared-miss", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(4);
            try (CodeScope scope = providerScope(provider)) {
                List<Future<ResolutionResult>> futures = new ArrayList<>(); for (int i = 0; i < 4; i++) futures.add(executor.submit(() -> scope.resolve(providerQuery())));
                await(provider.entered); provider.exit.countDown(); for (Future<ResolutionResult> future : futures) future.get(3, TimeUnit.SECONDS).requireSingle(); eq(1, provider.discoveries.get());
            } finally { provider.exit.countDown(); executor.shutdownNow(); }
        });
        test("single-flight-future-created-only-for-waiters", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4); CountDownLatch entered = new CountDownLatch(1), exit = new CountDownLatch(1);
            ExecutorService executor = Executors.newFixedThreadPool(2); Field flights = field(QueryCoordinator.class, "flights");
            try {
                eq(5, coordinator.execute("solo", () -> 5, 100)); eq(0, ((Map<?, ?>) flights.get(coordinator)).size());
                Future<Integer> owner = executor.submit(() -> coordinator.execute("q", () -> { entered.countDown(); blockingAwait(exit); return 7; }, 1000)); await(entered);
                Object flight; synchronized (coordinator) { flight = ((Map<?, ?>) flights.get(coordinator)).get("q"); }
                Field future = field(flight.getClass(), "future"); synchronized (coordinator) { eq(null, future.get(flight)); }
                Future<Integer> waiter = executor.submit(() -> coordinator.execute("q", () -> 8, 2000));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2); Object created = null;
                while (created == null && System.nanoTime() < deadline) { synchronized (coordinator) { created = future.get(flight); } Thread.yield(); }
                check(created != null, "first waiter created the future"); exit.countDown();
                eq(7, owner.get(3, TimeUnit.SECONDS)); eq(7, waiter.get(3, TimeUnit.SECONDS)); eq(0, ((Map<?, ?>) flights.get(coordinator)).size());
                RuntimeException failure = new IllegalStateException("owner failed"); CountDownLatch failing = new CountDownLatch(1), release = new CountDownLatch(1);
                Future<Integer> failedOwner = executor.submit(() -> coordinator.execute("f", () -> { failing.countDown(); blockingAwait(release); throw failure; }, 1000)); await(failing);
                Future<Integer> failedWaiter = executor.submit(() -> coordinator.execute("f", () -> 9, 2000));
                deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2); boolean attached = false;
                while (!attached && System.nanoTime() < deadline) { synchronized (coordinator) { Object f = ((Map<?, ?>) flights.get(coordinator)).get("f"); attached = f != null && future.get(f) != null; } Thread.yield(); }
                check(attached, "waiter attached"); release.countDown();
                check(expect(ExecutionException.class, () -> failedOwner.get(3, TimeUnit.SECONDS)).getCause() == failure, "owner sees its failure");
                check(expect(ExecutionException.class, () -> failedWaiter.get(3, TimeUnit.SECONDS)).getCause() == failure, "waiter sees the owner failure");
            } finally { exit.countDown(); coordinator.close(); executor.shutdownNow(); }
        });
        test("single-flight-reentrant-does-not-deadlock", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4);
            expect(IllegalStateException.class, () -> coordinator.execute("q", () -> { try { return coordinator.execute("q", () -> 2, 100); } catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); } }, 100));
            coordinator.close();
        });
        test("single-flight-waiter-timeout-owner-continues", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4); CountDownLatch entered = new CountDownLatch(1), exit = new CountDownLatch(1); ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Integer> owner = executor.submit(() -> coordinator.execute("q", () -> { entered.countDown(); blockingAwait(exit); return 7; }, 100)); await(entered);
                expect(TimeoutException.class, () -> coordinator.execute("q", () -> 8, 20)); exit.countDown(); eq(7, owner.get(3,TimeUnit.SECONDS));
            } finally { exit.countDown(); coordinator.close(); executor.shutdownNow(); }
        });
        test("close-completes-waiters-before-provider-returns", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1); CodeScope scope = providerScope(provider); ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<ResolutionResult> owner = executor.submit(() -> scope.resolve(providerQuery())); await(provider.entered);
                Thread waiterThread = executor.submit(Thread::currentThread).get(2, TimeUnit.SECONDS);
                Future<ResolutionResult> waiter = executor.submit(() -> scope.resolve(providerQuery()));
                awaitScopeWaiter(scope, waiterThread);
                scope.close(); eq(ResolutionStatus.STALE, waiter.get(1,TimeUnit.SECONDS).status()); eq(0,provider.closes.get());
                provider.exit.countDown(); eq(ResolutionStatus.STALE,owner.get(3,TimeUnit.SECONDS).status()); eq(1,provider.closes.get());
            } finally { provider.exit.countDown(); scope.close(); executor.shutdownNow(); }
        });
        test("single-flight-different-keys-parallel", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4); CountDownLatch both = new CountDownLatch(2), exit = new CountDownLatch(1); ExecutorService executor = Executors.newFixedThreadPool(2);
            try { Future<Integer> a = executor.submit(() -> coordinator.execute("a", () -> { both.countDown(); blockingAwait(exit); return 1; },100)); Future<Integer> b = executor.submit(() -> coordinator.execute("b", () -> { both.countDown(); blockingAwait(exit); return 2; },100)); await(both); exit.countDown(); eq(1,a.get(3,TimeUnit.SECONDS)); eq(2,b.get(3,TimeUnit.SECONDS)); }
            finally { exit.countDown(); coordinator.close(); executor.shutdownNow(); }
        });
        test("single-flight-cross-thread-cycle", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4); CyclicBarrier barrier = new CyclicBarrier(2); ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<Integer> a = executor.submit(() -> coordinator.execute("a", () -> cycle(coordinator, "b", barrier),1000));
                Future<Integer> b = executor.submit(() -> coordinator.execute("b", () -> cycle(coordinator, "a", barrier),1000));
                expect(ExecutionException.class, () -> a.get(3,TimeUnit.SECONDS)); expect(ExecutionException.class, () -> b.get(3,TimeUnit.SECONDS));
            } finally { coordinator.close(); executor.shutdownNow(); }
        });
        test("single-flight-one-waiter-interrupt-independent", () -> {
            QueryCoordinator<String,Integer> coordinator = new QueryCoordinator<>(4); CountDownLatch entered = new CountDownLatch(1), exit = new CountDownLatch(1), waiterStarted = new CountDownLatch(1); ExecutorService executor = Executors.newSingleThreadExecutor(); AtomicBoolean interrupted = new AtomicBoolean();
            try {
                Future<Integer> owner = executor.submit(() -> coordinator.execute("q", () -> { entered.countDown(); blockingAwait(exit); return 9; },1000)); await(entered);
                Thread waiter = new Thread(() -> { waiterStarted.countDown(); try { coordinator.execute("q", () -> 5,1000); } catch (InterruptedException e) { interrupted.set(true); } catch (TimeoutException e) { throw new AssertionError(e); } }); waiter.start(); await(waiterStarted); waiter.interrupt(); waiter.join(2000); check(interrupted.get(), "waiter interrupted"); exit.countDown(); eq(9,owner.get(3,TimeUnit.SECONDS));
            } finally { exit.countDown(); coordinator.close(); executor.shutdownNow(); }
        });
        test("provider-close-failure-preserves-target-exception", () -> {
            Provider provider = new Provider("p", ""); provider.failClose = true; CodeScope scope = providerScope(provider);
            ClosingTarget target = new ClosingTarget(scope);
            MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(ClosingTarget.class.getName(),"run","V"))).requireSingle());
            InvocationTargetException failure = expect(InvocationTargetException.class, () -> plan.invoke(target,new Object[0]));
            eq("original target",failure.getCause().getMessage()); eq(IllegalStateException.class.getName(),scope.closeFailureType()); eq(CodeScope.State.CLOSED,scope.state());
        });
        test("provider-checked-close-failure-preserves-target-exception", () -> {
            IOException original = new IOException("checked cleanup"); List<String> order = new ArrayList<>();
            Provider a = new Provider("a", ""), b = new Provider("b", ""); a.closeOrder = order; b.closeOrder = order; b.closeFailure = original;
            CodeScope scope = CodeScope.open(LOADER); scope.installProviders(ProviderRegistry.create(Arrays.asList(a, b)), IDENTITY);
            ClosingTarget target = new ClosingTarget(scope);
            MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(ClosingTarget.class.getName(),"run","V"))).requireSingle());
            InvocationTargetException failure = expect(InvocationTargetException.class, () -> plan.invoke(target, new Object[0]));
            check(failure.getCause() instanceof IllegalArgumentException, "original target cause"); eq("original target", failure.getCause().getMessage());
            eq(Arrays.asList("b", "a"), order); eq(IOException.class.getName(), scope.closeFailureType()); eq(CodeScope.State.CLOSED, scope.state());
        });
        test("provider-fatal-close-during-target-is-not-swallowed", () -> {
            SyntheticFatal original = new SyntheticFatal(); Provider provider = new Provider("p", ""); provider.closeFailure = original;
            CodeScope scope = providerScope(provider); ClosingTarget target = new ClosingTarget(scope);
            MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(ClosingTarget.class.getName(),"run","V"))).requireSingle());
            SyntheticFatal caught = expect(SyntheticFatal.class, () -> plan.invoke(target, new Object[0]));
            check(caught == original, "fatal cleanup propagates during target invocation"); eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state());
        });
    }
    private static void scopeFastPathContracts() {
        test("lock-free-admission-close-drains-admitted-calls-before-provider-close", () -> {
            Provider provider = new Provider("p", ""); CodeScope scope = providerScope(provider); ExecutorService executor = Executors.newFixedThreadPool(3);
            Blocking[] targets = {new Blocking(), new Blocking(), new Blocking()};
            try {
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Blocking.class.getName(), "run", "I"))).requireSingle());
                List<Future<Object>> calls = new ArrayList<>();
                for (Blocking target : targets) { calls.add(executor.submit(() -> plan.invoke(target, new Object[0]))); await(target.entered); }
                eq(3L, scope.diagnostics().get("inFlight"));
                scope.close(); eq(CodeScope.State.RETIRING, scope.state()); eq(0, provider.closes.get());
                Blocking late = new Blocking(); late.exit.countDown();
                eq("scope identity or epoch is stale", expect(StalePlanException.class, () -> plan.invoke(late, new Object[0])).getMessage());
                eq(1L, late.entered.getCount()); eq(3L, scope.diagnostics().get("inFlight"));
                targets[0].exit.countDown(); eq(1, calls.get(0).get(3, TimeUnit.SECONDS));
                targets[1].exit.countDown(); eq(1, calls.get(1).get(3, TimeUnit.SECONDS));
                eq(0, provider.closes.get()); eq(CodeScope.State.RETIRING, scope.state()); eq(1L, scope.diagnostics().get("inFlight"));
                targets[2].exit.countDown(); eq(1, calls.get(2).get(3, TimeUnit.SECONDS));
                eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
                scope.close(); eq(1, provider.closes.get());
            } finally { for (Blocking target : targets) target.exit.countDown(); scope.close(); executor.shutdownNow(); }
        });
        test("lock-free-admission-close-race-stress", () -> {
            Thread main = Thread.currentThread();
            for (int round = 0; round < 150; round++) {
                Provider provider = new Provider("p", ""); CodeScope scope = providerScope(provider); Counting counting = new Counting();
                AtomicInteger violations = new AtomicInteger(); AtomicBoolean closeReturned = new AtomicBoolean();
                provider.onClose = () -> {
                    if (counting.inFlight.get() != 0) violations.incrementAndGet();
                    if (Thread.currentThread() != main && !Counting.ADMITTED.get()) violations.incrementAndGet();
                    counting.providerClosed.set(true);
                };
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle());
                CountDownLatch running = new CountDownLatch(4); List<Thread> workers = new ArrayList<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
                for (int w = 0; w < 4; w++) {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    Thread worker = new Thread(() -> {
                        boolean first = true;
                        try {
                            for (;;) {
                                if (System.nanoTime() > deadline) { violations.incrementAndGet(); return; }
                                boolean late = closeReturned.get(); Counting.ADMITTED.set(false);
                                try { plan.invoke(counting, new Object[0]); } catch (StalePlanException stale) { if (Counting.ADMITTED.get()) violations.incrementAndGet(); return; }
                                if (late) violations.incrementAndGet();
                                if (first) { first = false; running.countDown(); }
                            }
                        } catch (Throwable error) { failure.set(error); }
                        finally { if (first) running.countDown(); }
                    });
                    worker.setDaemon(true); workers.add(worker); worker.start();
                }
                await(running); for (int spin = round % 7; spin > 0; spin--) Thread.yield();
                scope.close(); closeReturned.set(true);
                for (Thread worker : workers) { worker.join(3000); check(!worker.isAlive(), "worker stopped after close"); }
                eq(null, failure.get()); eq(0, violations.get()); eq(0, counting.enteredAfterProviderClose.get());
                eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
            }
        });
        test("lock-free-admission-epoch-race", () -> {
            for (int round = 0; round < 50; round++) {
                try (CodeScope scope = CodeScope.open(LOADER)) {
                    Counting counting = new Counting(); AtomicBoolean advanced = new AtomicBoolean(); AtomicInteger violations = new AtomicInteger();
                    MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle());
                    CountDownLatch running = new CountDownLatch(3); List<Thread> workers = new ArrayList<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
                    for (int w = 0; w < 3; w++) {
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                        Thread worker = new Thread(() -> {
                            boolean first = true;
                            try {
                                for (;;) {
                                    if (System.nanoTime() > deadline) { violations.incrementAndGet(); return; }
                                    boolean late = advanced.get();
                                    try { plan.invoke(counting, new Object[0]); } catch (StalePlanException stale) { return; }
                                    if (late) violations.incrementAndGet();
                                    if (first) { first = false; running.countDown(); }
                                }
                            } catch (Throwable error) { failure.set(error); }
                            finally { if (first) running.countDown(); }
                        });
                        worker.setDaemon(true); workers.add(worker); worker.start();
                    }
                    await(running); scope.advanceCodeEpoch("race"); advanced.set(true);
                    for (Thread worker : workers) { worker.join(3000); check(!worker.isAlive(), "worker stopped after epoch"); }
                    eq(null, failure.get()); eq(0, violations.get()); eq(0L, scope.diagnostics().get("inFlight")); eq(CodeScope.State.OPEN, scope.state());
                    eq(1, scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle()).invoke(counting, new Object[0]));
                }
            }
        });
        test("slot-table-indexing-across-epochs-and-forged-tokens", () -> {
            CodeScope scope = CodeScope.open(LOADER);
            try {
                ResolutionResult all = scope.resolve(QuerySpec.builder(String.class, MemberKind.METHOD).selection(Selection.ALL).build());
                eq(ResolutionStatus.ALL_MATCHES, all.status()); int n = all.members().size(); check(n > 127, "beyond the small Long cache: " + n);
                for (int i = 0; i < n; i++) {
                    ResolvedMember token = all.members().get(i); eq((long) i + 1, token.slot());
                    eq(token.descriptor(), MemberDescriptor.from(scope.exportRaw(token)));
                }
                MethodPlan before = scope.bindMethod(scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle()); eq(0, before.invoke(new Target(), new Object[0]));
                scope.advanceCodeEpoch("slot table");
                ResolvedMember zero = scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle();
                eq((long) n + 2, zero.slot()); eq(1L, zero.codeEpoch()); eq(0, scope.bindMethod(zero).invoke(new Target(), new Object[0]));
                eq("scope identity or epoch is stale", expect(StalePlanException.class, () -> before.invoke(new Target(), new Object[0])).getMessage());
                String id = scope.identity();
                for (long slot : new long[]{n + 1, n + 3, 0, -1, Long.MAX_VALUE, Long.MIN_VALUE}) {
                    eq("binding no longer exists", expect(StalePlanException.class, () -> scope.exportRaw(new ResolvedMember(id, 1, slot, zero.descriptor()))).getMessage());
                }
                eq("binding descriptor mismatch", expect(StalePlanException.class, () -> scope.exportRaw(new ResolvedMember(id, 1, zero.slot(), descriptor("one", "I", "I")))).getMessage());
                check(zero.descriptor() != descriptor("zero", "I") && zero.descriptor().equals(descriptor("zero", "I")), "fixture");
                eq(Target.class.getDeclaredMethod("zero"), scope.exportRaw(new ResolvedMember(new String(id), 1, zero.slot(), descriptor("zero", "I"))));
                eq("scope identity or epoch is stale", expect(StalePlanException.class, () -> scope.exportRaw(new ResolvedMember(id, 0, zero.slot(), zero.descriptor()))).getMessage());
                scope.close();
                eq("scope identity or epoch is stale", expect(StalePlanException.class, () -> scope.exportRaw(zero)).getMessage());
                eq(0L, scope.diagnostics().get("bindings"));
            } finally { scope.close(); }
        });
        test("scope-identity-unique-uuid-text", () -> {
            Set<String> identities = new HashSet<>();
            for (int i = 0; i < 2000; i++) {
                CodeScope scope = CodeScope.open(LOADER); String id = scope.identity();
                eq(id, UUID.fromString(id).toString()); identities.add(id); scope.close(); eq(id, scope.identity());
            }
            eq(2000, identities.size());
        });
        test("lazy-resolver-diagnostics-shape", () -> {
            List<String> keys = Arrays.asList("cacheHits", "cachedQueries", "bindings", "schemas", "parameterReads", "candidateChecks", "lookups", "inFlight");
            CodeScope scope = CodeScope.open(LOADER);
            eq(keys, new ArrayList<>(scope.diagnostics().keySet())); for (long value : scope.diagnostics().values()) eq(0L, value);
            scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle(); eq(1L, scope.diagnostics().get("lookups")); eq(1L, scope.diagnostics().get("bindings"));
            scope.advanceCodeEpoch("lazy"); eq(keys, new ArrayList<>(scope.diagnostics().keySet())); for (long value : scope.diagnostics().values()) eq(0L, value);
            scope.close(); for (long value : scope.diagnostics().values()) eq(0L, value);
            CodeScope unused = CodeScope.open(LOADER); unused.advanceCodeEpoch("never resolved"); eq(1L, unused.codeEpoch()); unused.close(); eq(CodeScope.State.CLOSED, unused.state());
        });
    }
    private static void stripedAdmissionContracts() {
        test("striped-admission-inflates-only-on-observed-contention", () -> {
            QuerySpec run = QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"));
            CodeScope quiet = CodeScope.open(LOADER); MethodPlan plan = quiet.bindMethod(quiet.resolve(run).requireSingle()); Counting counting = new Counting();
            for (int i = 0; i < 20000; i++) eq(1, plan.invoke(counting, new Object[0]));
            eq(null, cells(quiet)); quiet.close(); eq(null, cells(quiet));
            for (int i = 0; i < 200; i++) { CodeScope scope = CodeScope.open(LOADER); scope.close(); eq(null, cells(scope)); }
            CodeScope busy = CodeScope.open(LOADER); MethodPlan shared = busy.bindMethod(busy.resolve(run).requireSingle()); Counting target = new Counting();
            AtomicLong admitted = new AtomicLong(); AtomicReference<Throwable> failure = new AtomicReference<>(); List<Thread> workers = new ArrayList<>();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            for (int w = 0; w < 4; w++) {
                Thread worker = new Thread(() -> {
                    try { while (System.nanoTime() < deadline && cellsOrNull(busy) == null) for (int i = 0; i < 256; i++) { shared.invoke(target, new Object[0]); admitted.incrementAndGet(); } }
                    catch (Throwable error) { failure.set(error); }
                });
                worker.setDaemon(true); workers.add(worker); worker.start();
            }
            for (Thread worker : workers) { worker.join(15000); check(!worker.isAlive(), "worker stopped"); }
            eq(null, failure.get()); AtomicInteger[] table = cells(busy); check(table != null, "a failed base CAS inflated the cells");
            int count = (Integer) field(CodeScope.class, "CELLS").get(null), stride = (Integer) field(CodeScope.class, "STRIDE").get(null);
            check(Integer.bitCount(count) == 1 && count >= 2 && count <= 64 && count >= Math.min(64, Runtime.getRuntime().availableProcessors()), "cell count " + count);
            eq(8, stride); eq((count + 2) * stride, table.length);
            eq((long) target.calls.get(), admitted.get()); eq(0L, busy.diagnostics().get("inFlight"));
            check(cells(busy) == table, "cells are never replaced"); busy.close(); eq(CodeScope.State.CLOSED, busy.state());
            for (int cell = 1; cell <= count; cell++) eq(Integer.MIN_VALUE, table[cell * stride].get());
        });
        for (boolean baseLast : new boolean[]{false, true}) test("striped-admission-close-drains-cells-and-base-before-provider-close" + (baseLast ? "-base-last" : "-cells-last"), () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1);
            CodeScope scope = providerScope(provider); inflate(scope); ExecutorService executor = Executors.newFixedThreadPool(4);
            Blocking[] targets = {new Blocking(), new Blocking(), new Blocking()};
            try {
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Blocking.class.getName(), "run", "I"))).requireSingle());
                List<Future<Object>> calls = new ArrayList<>();
                for (Blocking target : targets) { calls.add(executor.submit(() -> plan.invoke(target, new Object[0]))); await(target.entered); }
                eq(3L, cellCounts(scope)); // plan calls count in cells once they exist
                Future<ResolutionResult> resolving = executor.submit(() -> scope.resolve(providerQuery())); await(provider.entered);
                eq(4L, scope.diagnostics().get("inFlight"));
                scope.close(); eq(CodeScope.State.RETIRING, scope.state()); eq(0, provider.closes.get());
                Blocking late = new Blocking(); late.exit.countDown();
                eq("scope identity or epoch is stale", expect(StalePlanException.class, () -> plan.invoke(late, new Object[0])).getMessage());
                eq(1L, late.entered.getCount()); eq(4L, scope.diagnostics().get("inFlight"));
                if (baseLast) { for (int i = 0; i < 3; i++) { targets[i].exit.countDown(); eq(1, calls.get(i).get(3, TimeUnit.SECONDS)); eq(0, provider.closes.get()); } }
                else { targets[0].exit.countDown(); eq(1, calls.get(0).get(3, TimeUnit.SECONDS)); }
                eq(CodeScope.State.RETIRING, scope.state());
                provider.exit.countDown(); ResolutionResult stale = resolving.get(3, TimeUnit.SECONDS); eq(ResolutionStatus.STALE, stale.status());
                if (!baseLast) {
                    eq(0, provider.closes.get()); targets[1].exit.countDown(); eq(1, calls.get(1).get(3, TimeUnit.SECONDS)); eq(0, provider.closes.get());
                    eq(1L, scope.diagnostics().get("inFlight")); targets[2].exit.countDown(); eq(1, calls.get(2).get(3, TimeUnit.SECONDS));
                }
                eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
                scope.close(); eq(1, provider.closes.get());
            } finally { provider.exit.countDown(); for (Blocking target : targets) target.exit.countDown(); scope.close(); executor.shutdownNow(); }
        });
        test("striped-admission-cell-call-checks-base-word-first", () -> {
            // White-box: the state close leaves after its first step (base word closed, cells still open).
            try (CodeScope scope = CodeScope.open(LOADER)) {
                inflate(scope); MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle());
                Counting counting = new Counting(); eq(1, plan.invoke(counting, new Object[0])); eq(1, counting.calls.get());
                AtomicInteger base = (AtomicInteger) field(CodeScope.class, "admission").get(scope); base.getAndAdd(Integer.MIN_VALUE);
                try {
                    for (int t = 0; t < 4; t++) {
                        AtomicReference<Throwable> outcome = new AtomicReference<>();
                        Thread caller = new Thread(() -> { try { plan.invoke(counting, new Object[0]); } catch (Throwable error) { outcome.set(error); } });
                        caller.start(); caller.join(3000);
                        check(outcome.get() instanceof StalePlanException, "rejected while the base word is closed: " + outcome.get());
                        eq("scope identity or epoch is stale", outcome.get().getMessage());
                    }
                    eq(1, counting.calls.get()); eq(0L, cellCounts(scope));
                } finally { base.getAndAdd(Integer.MIN_VALUE); }
                eq(1, plan.invoke(counting, new Object[0]));
            }
        });
        test("striped-admission-close-sets-base-word-before-cells", () -> {
            for (int round = 0; round < 200; round++) {
                CodeScope scope = CodeScope.open(LOADER); inflate(scope);
                AtomicInteger base = (AtomicInteger) field(CodeScope.class, "admission").get(scope); AtomicInteger[] table = cells(scope);
                int count = (Integer) field(CodeScope.class, "CELLS").get(null), stride = (Integer) field(CodeScope.class, "STRIDE").get(null);
                AtomicInteger violations = new AtomicInteger(); AtomicBoolean closeReturned = new AtomicBoolean(); CountDownLatch watching = new CountDownLatch(1);
                Thread observer = new Thread(() -> {
                    watching.countDown();
                    for (boolean last = false; !last; ) {
                        last = closeReturned.get();
                        // Reading a closed cell and then an open base word proves the cell was closed first.
                        for (int cell = count; cell >= 1; cell--) if (table[cell * stride].get() < 0 && base.get() >= 0) violations.incrementAndGet();
                    }
                });
                observer.setDaemon(true); observer.start(); await(watching); scope.close(); closeReturned.set(true); observer.join(6000);
                check(!observer.isAlive(), "observer stopped"); eq(0, violations.get());
                check(base.get() < 0, "base word closed"); for (int cell = 1; cell <= count; cell++) check(table[cell * stride].get() < 0, "cell " + cell + " closed");
            }
        });
        test("striped-admission-close-race-stress-natural-contention", () -> admissionCloseRace(false, 100));
        test("striped-admission-close-race-stress-inflated", () -> admissionCloseRace(true, 150));
        test("striped-admission-concurrent-closers-close-providers-once", () -> {
            for (int round = 0; round < 100; round++) {
                Provider provider = new Provider("p", ""); CodeScope scope = providerScope(provider); if (round % 2 == 0) inflate(scope);
                MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle());
                Counting counting = new Counting(); AtomicReference<Throwable> failure = new AtomicReference<>(); CountDownLatch start = new CountDownLatch(1);
                List<Thread> threads = new ArrayList<>();
                for (int t = 0; t < 6; t++) {
                    boolean closer = t % 2 == 0; long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    Thread thread = new Thread(() -> {
                        try {
                            start.await();
                            if (closer) { scope.close(); return; }
                            for (;;) { if (System.nanoTime() > deadline) throw new AssertionError("caller never rejected"); try { plan.invoke(counting, new Object[0]); } catch (StalePlanException stale) { return; } }
                        } catch (Throwable error) { failure.set(error); }
                    });
                    thread.setDaemon(true); threads.add(thread); thread.start();
                }
                start.countDown(); for (Thread thread : threads) { thread.join(6000); check(!thread.isAlive(), "thread stopped"); }
                eq(null, failure.get()); eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
            }
        });
    }
    /**
     * Close races calls from four workers. Violations: a provider closed with a target in flight or by a caller that
     * was not admitted, a call admitted after close returned or after another caller had already been rejected, and
     * any provider close count other than one.
     */
    private static void admissionCloseRace(boolean inflated, int rounds) throws Exception {
        Thread main = Thread.currentThread();
        for (int round = 0; round < rounds; round++) {
            Provider provider = new Provider("p", ""); CodeScope scope = providerScope(provider); Counting counting = new Counting();
            if (inflated) inflate(scope);
            AtomicInteger violations = new AtomicInteger(); AtomicBoolean closeReturned = new AtomicBoolean(), rejectedSeen = new AtomicBoolean();
            provider.onClose = () -> {
                if (counting.inFlight.get() != 0) violations.incrementAndGet();
                if (Thread.currentThread() != main && !Counting.ADMITTED.get()) violations.incrementAndGet();
                counting.providerClosed.set(true);
            };
            MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method(Counting.class.getName(), "run", "I"))).requireSingle());
            CountDownLatch running = new CountDownLatch(4); List<Thread> workers = new ArrayList<>(); AtomicReference<Throwable> failure = new AtomicReference<>();
            for (int w = 0; w < 4; w++) {
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                Thread worker = new Thread(() -> {
                    boolean first = true;
                    try {
                        for (;;) {
                            if (System.nanoTime() > deadline) { violations.incrementAndGet(); return; }
                            boolean afterRejection = rejectedSeen.get(), late = closeReturned.get(); Counting.ADMITTED.set(false);
                            try { plan.invoke(counting, new Object[0]); }
                            catch (StalePlanException stale) { rejectedSeen.set(true); if (Counting.ADMITTED.get()) violations.incrementAndGet(); return; }
                            if (late || afterRejection) violations.incrementAndGet();
                            if (first) { first = false; running.countDown(); }
                        }
                    } catch (Throwable error) { failure.set(error); }
                    finally { if (first) running.countDown(); }
                });
                worker.setDaemon(true); workers.add(worker); worker.start();
            }
            await(running); for (int spin = round % 7; spin > 0; spin--) Thread.yield();
            scope.close(); closeReturned.set(true);
            for (Thread worker : workers) { worker.join(6000); check(!worker.isAlive(), "worker stopped after close"); }
            eq(null, failure.get()); eq(0, violations.get()); eq(0, counting.enteredAfterProviderClose.get());
            eq(1, provider.closes.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
        }
    }
    private static Field field(Class<?> owner, String name) throws NoSuchFieldException { Field field = owner.getDeclaredField(name); field.setAccessible(true); return field; }
    private static AtomicInteger[] cells(CodeScope scope) throws ReflectiveOperationException { return (AtomicInteger[]) field(CodeScope.class, "cells").get(scope); }
    private static AtomicInteger[] cellsOrNull(CodeScope scope) { try { return cells(scope); } catch (ReflectiveOperationException e) { throw new AssertionError(e); } }
    /** White-box: the same inflation a failed base CAS triggers, so cell paths are exercised deterministically. */
    private static void inflate(CodeScope scope) throws ReflectiveOperationException {
        Method inflate = CodeScope.class.getDeclaredMethod("inflate"); inflate.setAccessible(true); inflate.invoke(scope); check(cells(scope) != null, "inflated");
    }
    private static long cellCounts(CodeScope scope) throws ReflectiveOperationException {
        AtomicInteger[] table = cells(scope); int count = (Integer) field(CodeScope.class, "CELLS").get(null), stride = (Integer) field(CodeScope.class, "STRIDE").get(null); long total = 0;
        for (int cell = 1; cell <= count; cell++) total += table[cell * stride].get() & Integer.MAX_VALUE;
        return total;
    }
    private static void recentHitContracts() {
        test("recent-hit-memo-counts-and-keeps-lru", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec a = QuerySpec.method(Target.class, "zero"), b = QuerySpec.method(Target.class, "one", int.class), c = QuerySpec.exact(descriptor("zero", "I")); // same member as a: no new binding
                ResolutionResult ra = scope.resolve(a), rb = scope.resolve(b);
                for (int i = 0; i < 5; i++) { check(scope.resolve(b) == rb, "memo hit"); check(scope.resolve(QuerySpec.method(Target.class, "one", int.class)) == rb, "equal query hit"); }
                eq(10L, scope.diagnostics().get("cacheHits"));
                check(scope.resolve(a) == ra, "older entry hit"); eq(11L, scope.diagnostics().get("cacheHits"));
                eq(ResolutionStatus.RESOLVED, scope.resolve(c).status()); eq(2L, scope.diagnostics().get("cachedQueries")); eq(2L, scope.diagnostics().get("bindings")); // evicts b, the least recently used
                long lookups = scope.diagnostics().get("lookups"); scope.resolve(b); eq(lookups + 1, scope.diagnostics().get("lookups"));
                check(scope.resolve(QuerySpec.method(Target.class, "one", int.class)).members().get(0).slot() == rb.members().get(0).slot(), "same binding after re-resolve");
            }
        });
        test("recent-hit-memo-follows-lru-tail", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec a = QuerySpec.method(Target.class, "zero"), b = QuerySpec.method(Target.class, "one", int.class), c = QuerySpec.exact(descriptor("zero", "I"));
                ResolutionResult ra = scope.resolve(a), rb = scope.resolve(b);
                check(scope.resolve(a) == ra, "a hit"); check(scope.resolve(b) == rb, "b hit"); check(scope.resolve(b) == rb, "b memo hit");
                eq(ResolutionStatus.RESOLVED, scope.resolve(c).status()); // evicts a: b was used after a
                long lookups = scope.diagnostics().get("lookups");
                check(scope.resolve(b) == rb, "b still cached"); eq(lookups, scope.diagnostics().get("lookups"));
                scope.resolve(a); eq(lookups + 1, scope.diagnostics().get("lookups")); // evicts c: b was used after c's put
                check(scope.resolve(b) == rb, "b survived a's put"); eq(lookups + 1, scope.diagnostics().get("lookups"));
                scope.resolve(c); eq(lookups + 2, scope.diagnostics().get("lookups"));
            }
        });
        test("recent-hit-memo-interrupt-closed-and-epoch", () -> {
            CodeScope scope = CodeScope.open(LOADER); QuerySpec query = QuerySpec.method(Target.class, "zero"); ResolutionResult first = scope.resolve(query);
            check(scope.resolve(query) == first, "memo");
            try { Thread.currentThread().interrupt(); eq(ResolutionStatus.CANCELLED, scope.resolve(query).status()); check(Thread.currentThread().isInterrupted(), "flag kept"); } finally { Thread.interrupted(); }
            scope.advanceCodeEpoch("memo"); ResolutionResult second = scope.resolve(query); check(second != first, "epoch cleared memo"); eq(1L, second.members().get(0).codeEpoch());
            scope.close(); ResolutionResult stale = scope.resolve(query); eq(ResolutionStatus.STALE, stale.status()); eq("scope_closed", stale.receipt().reason());
        });
        test("recent-hit-memo-close-race", () -> {
            for (int round = 0; round < 100; round++) {
                CodeScope scope = CodeScope.open(LOADER); QuerySpec query = QuerySpec.method(Target.class, "zero"); ResolutionResult cached = scope.resolve(query);
                AtomicBoolean closed = new AtomicBoolean(); AtomicInteger violations = new AtomicInteger(); AtomicLong hits = new AtomicLong();
                CountDownLatch running = new CountDownLatch(4); List<Thread> workers = new ArrayList<>();
                for (int w = 0; w < 4; w++) {
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    Thread worker = new Thread(() -> {
                        boolean first = true;
                        for (;;) {
                            if (System.nanoTime() > deadline) { violations.incrementAndGet(); if (first) running.countDown(); return; }
                            boolean late = closed.get(); ResolutionResult result = scope.resolve(query);
                            if (result == cached) { hits.incrementAndGet(); if (late) violations.incrementAndGet(); }
                            else if (result.status() == ResolutionStatus.STALE) { if (first) running.countDown(); return; }
                            else violations.incrementAndGet();
                            if (first) { first = false; running.countDown(); }
                        }
                    });
                    worker.setDaemon(true); workers.add(worker); worker.start();
                }
                await(running); scope.close(); closed.set(true);
                for (Thread worker : workers) { worker.join(3000); check(!worker.isAlive(), "worker stopped"); }
                eq(0, violations.get()); eq(hits.get(), scope.diagnostics().get("cacheHits"));
            }
        });
    }
    private static void checkRawTable(Class<?> owner, MemberKind kind, Hierarchy hierarchy,
                                      List<? extends Member> expected, int inspected) throws Exception {
        QuerySpec query = QuerySpec.builder(owner, kind).hierarchy(hierarchy).selection(Selection.ALL).build();
        List<MemberDescriptor> descriptors = new ArrayList<>();
        for (Member member : expected) descriptors.add(MemberDescriptor.from(member));
        try (CodeScope scope = CodeScope.openWithOptions(LOADER, CodeScope.Options.defaults().withRawCache(false))) {
            for (int pass = 0; pass < 2; pass++) {
                RawResolution result = scope.resolveRaw(query);
                eq(ResolutionStatus.ALL_MATCHES, result.status());
                eq(expected, result.members());
                eq(descriptors, result.receipt().descriptors());
                eq(inspected, result.receipt().coverage().inspected());
                check(result.receipt().coverage().complete(), "complete table: " + query.summary());
            }
            eq(0L, scope.diagnostics().get("bindings"));
            eq(0L, scope.diagnostics().get("cachedQueries"));
            eq(0L, scope.diagnostics().get("cacheHits"));
        }
    }
    private static List<Member> inheritedMethods(Class<?> owner) {
        List<Member> methods = new ArrayList<>();
        for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
            methods.addAll(Arrays.asList(type.getDeclaredMethods()));
        }
        return methods;
    }
    private static QuerySpec.Builder publicDiamondQuery(Selection selection) {
        return QuerySpec.builder(DiamondLeaf.class, MemberKind.METHOD)
                .hierarchy(Hierarchy.JAVA_PUBLIC).selection(selection);
    }
    private static void memberTableContracts() {
        test("receipt-snapshot-distinct-ordered-descriptors", () -> {
            List<MemberDescriptor> expected = Arrays.asList(descriptor("zero", "I"), descriptor("one", "I", "I"),
                    descriptor("four", "I", "I", "I", "I", "I"));
            List<MemberDescriptor> source = new LinkedList<>(expected);
            Coverage coverage = new Coverage("fixture", true, 3, "ok");
            ResolutionReceipt receipt = new ResolutionReceipt("q", Selection.ALL, ResolutionStatus.ALL_MATCHES,
                    coverage, source, "ok", null);
            Collections.reverse(source);
            source.set(1, null);
            source.clear();
            List<MemberDescriptor> snapshot = receipt.descriptors();
            eq(expected, snapshot);
            expect(UnsupportedOperationException.class, () -> snapshot.set(0, expected.get(2)));
            Iterator<MemberDescriptor> cursor = snapshot.iterator();
            eq(expected.get(0), cursor.next());
            expect(UnsupportedOperationException.class, cursor::remove);
            expect(UnsupportedOperationException.class, () -> snapshot.subList(1, 3).clear());
            eq(expected, snapshot);
        });
        test("partial-receipts-retain-ordered-prefix-after-close", () -> {
            QuerySpec limited = QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.ALL).resultLimit(3).build();
            RawResolution raw;
            ResolutionResult bound;
            List<MemberDescriptor> expected = new ArrayList<>();
            try (CodeScope scope = CodeScope.open(LOADER)) {
                RawResolution full = scope.resolveRaw(QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.ALL).build());
                eq(ResolutionStatus.ALL_MATCHES, full.status());
                check(full.members().size() > 3, "fixture must exceed the limit");
                for (Member member : full.members().subList(0, 3)) expected.add(MemberDescriptor.from(member));
                raw = scope.resolveRaw(limited);
                eq(0L, scope.diagnostics().get("bindings"));
                bound = scope.resolve(limited);
                eq(ResolutionStatus.PARTIAL, raw.status());
                eq(ResolutionStatus.PARTIAL, bound.status());
                eq(3, raw.members().size());
                eq(3, bound.members().size());
                for (int i = 0; i < 3; i++) {
                    eq(full.members().get(i), raw.members().get(i));
                    eq(raw.members().get(i), scope.exportRaw(bound.members().get(i)));
                }
                scope.advanceCodeEpoch("receipt snapshot");
            }
            for (ResolutionReceipt receipt : Arrays.asList(raw.receipt(), bound.receipt())) {
                eq(ResolutionStatus.PARTIAL, receipt.status());
                eq("result_limit", receipt.reason());
                eq(3, receipt.coverage().inspected());
                check(!receipt.coverage().complete(), "truncated coverage");
                eq(expected, receipt.descriptors());
                expect(UnsupportedOperationException.class, () -> receipt.descriptors().set(0, expected.get(2)));
            }
            eq(expected.get(2), MemberDescriptor.from(raw.members().get(2)));
        });
        test("empty-partial-receipt-does-not-invent-descriptors", () -> {
            QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod")
                    .selection(Selection.ALL).candidateBudget(1).build();
            try (CodeScope scope = CodeScope.open(LOADER)) {
                RawResolution raw = scope.resolveRaw(query);
                ResolutionResult bound = scope.resolve(query);
                eq(0, raw.members().size());
                eq(0, bound.members().size());
                for (ResolutionReceipt receipt : Arrays.asList(raw.receipt(), bound.receipt())) {
                    eq(ResolutionStatus.PARTIAL, receipt.status());
                    eq("candidate_budget", receipt.reason());
                    eq(1, receipt.coverage().inspected());
                    check(!receipt.coverage().complete(), "candidate budget");
                    eq(Collections.emptyList(), receipt.descriptors());
                    expect(UnsupportedOperationException.class, () -> receipt.descriptors().clear());
                }
            }
        });
        test("declared-and-inherited-tables-match-reflection-order", () -> {
            List<Member> inherited = inheritedMethods(Child.class);
            checkRawTable(Child.class, MemberKind.METHOD, Hierarchy.SUPERCLASSES, inherited, inherited.size());
            Constructor<?>[] constructors = ArityFixture.class.getDeclaredConstructors();
            checkRawTable(ArityFixture.class, MemberKind.CONSTRUCTOR, Hierarchy.DECLARED,
                    Arrays.asList(constructors), constructors.length);
            Method[] methods = Target.class.getDeclaredMethods();
            checkRawTable(Target.class, MemberKind.METHOD, Hierarchy.DECLARED, Arrays.asList(methods), methods.length);
        });
        test("public-diamond-retains-first-occurrence-of-each-member", () -> {
            Method[] methods = DiamondLeaf.class.getMethods();
            Field[] fields = DiamondLeaf.class.getFields();
            checkRawTable(DiamondLeaf.class, MemberKind.METHOD, Hierarchy.JAVA_PUBLIC,
                    new ArrayList<>(new LinkedHashSet<>(Arrays.asList(methods))), methods.length);
            checkRawTable(DiamondLeaf.class, MemberKind.FIELD, Hierarchy.JAVA_PUBLIC,
                    new ArrayList<>(new LinkedHashSet<>(Arrays.asList(fields))), fields.length);
        });
        test("public-table-duplicates-preserve-selection-and-budget", () -> {
            try (CodeScope scope = CodeScope.openWithOptions(LOADER, CodeScope.Options.defaults().withRawCache(false))) {
                eq(ResolutionStatus.ALL_MATCHES, scope.resolveRaw(publicDiamondQuery(Selection.ALL).build()).status());
                // Model a flattened public table with equal entries, independent of the current VM's interface traversal.
                // Only this isolated scope's private table is changed. No production seam or shared fixture is needed.
                Object resolver = field(CodeScope.class, "resolver").get(scope);
                Object last = field(ReflectionResolver.class, "lastTable").get(resolver);
                Member[] table = (Member[]) field(last.getClass(), "members").get(last);
                check(table.length >= 4, "diamond fixture size");
                Method root = DiamondRoot.class.getDeclaredMethod("root");
                Method left = DiamondLeft.class.getDeclaredMethod("left");
                Arrays.fill(table, DiamondRoot.class.getDeclaredMethod("root"));
                table[0] = root;
                table[2] = left;
                RawResolution all = scope.resolveRaw(publicDiamondQuery(Selection.ALL).resultLimit(3).build());
                eq(ResolutionStatus.ALL_MATCHES, all.status());
                eq(Arrays.asList(root, left), all.members());
                eq(table.length, all.receipt().coverage().inspected());
                check(all.receipt().coverage().complete(), "duplicates do not consume result slots");
                RawResolution unique = scope.resolveRaw(publicDiamondQuery(Selection.UNIQUE).build());
                eq(ResolutionStatus.AMBIGUOUS, unique.status());
                eq(Arrays.asList(root, left), unique.members());
                eq(3, unique.receipt().coverage().inspected());
                RawResolution limited = scope.resolveRaw(publicDiamondQuery(Selection.ALL).candidateBudget(2).build());
                eq(ResolutionStatus.PARTIAL, limited.status());
                eq(Collections.singletonList(root), limited.members());
                eq(2, limited.receipt().coverage().inspected());
                eq("candidate_budget", limited.receipt().reason());
                RawResolution first = scope.resolveRaw(publicDiamondQuery(Selection.FIRST).build());
                eq(ResolutionStatus.RESOLVED, first.status());
                eq(Collections.singletonList(root), first.members());
                eq(1, first.receipt().coverage().inspected());
            }
        });
        test("superclass-candidate-budget-boundary", () -> {
            List<Member> expected = inheritedMethods(Child.class);
            int count = expected.size();
            try (CodeScope scope = CodeScope.open(LOADER)) {
                for (int budget : new int[]{count - 1, count}) {
                    QuerySpec query = QuerySpec.builder(Child.class, MemberKind.METHOD).hierarchy(Hierarchy.SUPERCLASSES)
                            .selection(Selection.ALL).candidateBudget(budget).build();
                    RawResolution result = scope.resolveRaw(query);
                    eq(budget == count ? ResolutionStatus.ALL_MATCHES : ResolutionStatus.PARTIAL, result.status());
                    eq(budget, result.receipt().coverage().inspected());
                    eq(budget == count, result.receipt().coverage().complete());
                    eq(expected.subList(0, budget), result.members());
                }
            }
        });
        test("all-result-limit-exact-boundary-is-partial", () -> {
            List<Method> expected = new ArrayList<>();
            for (Method method : Target.class.getDeclaredMethods()) if (method.getName().equals("pick")) expected.add(method);
            try (CodeScope scope = CodeScope.open(LOADER)) {
                for (int limit : new int[]{1, expected.size(), expected.size() + 1}) {
                    QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick")
                            .selection(Selection.ALL).resultLimit(limit).build();
                    RawResolution result = scope.resolveRaw(query);
                    eq(limit > expected.size() ? ResolutionStatus.ALL_MATCHES : ResolutionStatus.PARTIAL, result.status());
                    eq(limit > expected.size(), result.receipt().coverage().complete());
                    eq(expected.subList(0, Math.min(limit, expected.size())), result.members());
                }
            }
        });
        test("shadowed-fields-reuse-existing-binding-at-capacity", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec declared = QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").build();
                QuerySpec inherited = QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow")
                        .hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.ALL).build();
                ResolutionResult first = scope.resolve(declared);
                Member original = scope.exportRaw(first.requireSingle());
                eq(1L, scope.diagnostics().get("bindings"));
                RawResolution raw = scope.resolveRaw(inherited);
                eq(Arrays.asList(Child.class.getDeclaredField("shadow"), Parent.class.getDeclaredField("shadow")), raw.members());
                eq(1L, scope.diagnostics().get("bindings"));
                ResolutionResult both = scope.resolve(inherited);
                eq(ResolutionStatus.ALL_MATCHES, both.status());
                eq(2, both.members().size());
                eq(first.requireSingle().slot(), both.members().get(0).slot());
                check(both.members().get(0).slot() != both.members().get(1).slot(), "shadowed fields have distinct slots");
                check(original == scope.exportRaw(both.members().get(0)), "existing child slot reused");
                eq(Parent.class.getDeclaredField("shadow"), scope.exportRaw(both.members().get(1)));
                eq(2L, scope.diagnostics().get("bindings"));
            }
        });
        test("member-table-cache-structural-results-identical-to-fresh-scopes", () -> {
            List<QuerySpec> queries = new ArrayList<>();
            for (Class<?> owner : new Class<?>[]{Target.class, Child.class, ArityFixture.class})
                for (MemberKind kind : MemberKind.values())
                    for (Hierarchy hierarchy : Hierarchy.values())
                        for (Selection selection : new Selection[]{Selection.UNIQUE, Selection.FIRST, Selection.ALL})
                            for (String name : new String[]{null, "pick", "shadow", "choose", "hashCode", "<init>", "first", "covariant"}) {
                                if (kind == MemberKind.CONSTRUCTOR && hierarchy != Hierarchy.DECLARED) continue;
                                QuerySpec.Builder builder = QuerySpec.builder(owner, kind).hierarchy(hierarchy).selection(selection);
                                if (name != null) builder.name(name);
                                queries.add(builder.build());
                                queries.add(builder.parameterCount(1).build());
                            }
            try (CodeScope shared = CodeScope.open(LOADER)) {
                for (int pass = 0; pass < 2; pass++) for (QuerySpec query : queries) {
                    try (CodeScope fresh = CodeScope.open(LOADER)) {
                        ResolutionResult expected = fresh.resolve(query), actual = shared.resolve(query);
                        String label = query.summary();
                        eq(expected.status(), actual.status()); eq(expected.receipt().reason(), actual.receipt().reason());
                        eq(expected.receipt().coverage().complete(), actual.receipt().coverage().complete());
                        eq(expected.receipt().coverage().inspected(), actual.receipt().coverage().inspected());
                        eq(expected.receipt().descriptors(), actual.receipt().descriptors());
                        eq(expected.members().size(), actual.members().size());
                        for (int i = 0; i < expected.members().size(); i++) check(fresh.exportRaw(expected.members().get(i)).equals(shared.exportRaw(actual.members().get(i))), "same member order: " + label);
                    }
                }
                check(memberTables(shared) > 0, "tables retained in shared scope");
            }
        });
        test("member-table-cache-first-keeps-reflection-order", () -> {
            List<Method> expected = new ArrayList<>(); for (Method m : Target.class.getDeclaredMethods()) if (m.getName().equals("pick")) expected.add(m);
            try (CodeScope scope = CodeScope.open(LOADER)) {
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").build()).requireSingle();
                eq(Target.class.getDeclaredMethods().length, memberTables(scope));
                eq(expected.get(0), scope.exportRaw(scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).build()).requireSingle()));
                ResolutionResult all = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build());
                for (int i = 0; i < expected.size(); i++) eq(expected.get(i), scope.exportRaw(all.members().get(i)));
                eq(Target.class.getDeclaredMethods().length, memberTables(scope));
            }
        });
        test("member-table-cache-bounded-by-capacity-lru", () -> {
            int target = Target.class.getDeclaredMethods().length, arity = ArityFixture.class.getDeclaredMethods().length, child = Child.class.getDeclaredMethods().length;
            try (CodeScope small = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, target - 1)) {
                small.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").build()).requireSingle(); eq(0, memberTables(small));
                small.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("covariant").bridge(false).build()).requireSingle(); eq(child, memberTables(small));
            }
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, target + arity)) {
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.ALL).build()); eq(target, memberTables(scope));
                scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD).name("choose").parameterCount(0).build()).requireSingle(); eq(target + arity, memberTables(scope));
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").build()).requireSingle(); // touch: Target becomes most recent
                scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("covariant").bridge(false).build()).requireSingle();
                eq(target + child, memberTables(scope)); // eldest ArityFixture table evicted
                scope.resolve(QuerySpec.builder(EmptyTarget.class, MemberKind.FIELD).build());
                check(memberTables(scope) <= target + arity, "bounded");
            }
        });
        test("member-table-memo-follows-lru-tail", () -> {
            int target = Target.class.getDeclaredMethods().length, arity = ArityFixture.class.getDeclaredMethods().length, child = Child.class.getDeclaredMethods().length;
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, Math.max(target + arity, Math.max(target, arity) + child))) {
                scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").build()).requireSingle();
                scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD).name("choose").parameterCount(0).build()).requireSingle();
                for (int i = 0; i < 3; i++) scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").candidateBudget(5000 + i).build()).requireSingle();
                for (int i = 0; i < 3; i++) scope.resolve(QuerySpec.builder(ArityFixture.class, MemberKind.METHOD).name("choose").parameterCount(1).candidateBudget(5000 + i).build());
                eq(target + arity, memberTables(scope));
                scope.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("covariant").bridge(false).build()).requireSingle();
                eq(arity + child, memberTables(scope)); // Target was least recently used
            }
        });
        test("member-table-memo-cleared-with-tables", () -> {
            CodeScope scope = CodeScope.open(LOADER);
            scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").build()).requireSingle();
            Object first = field(CodeScope.class, "resolver").get(scope); Field last = field(ReflectionResolver.class, "lastTable");
            check(last.get(first) != null, "memo set by the lookup");
            scope.advanceCodeEpoch("memo"); eq(null, last.get(first)); eq(0, memberTables(scope));
            scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").build()).requireSingle();
            Object second = field(CodeScope.class, "resolver").get(scope); check(last.get(second) != null, "new resolver memo");
            scope.close(); eq(null, last.get(second)); eq(0, memberTables(scope));
        });
        test("coverage-universe-text-unchanged-across-owners-and-hierarchies", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                for (int round = 0; round < 3; round++)
                    for (Class<?> owner : new Class<?>[]{Target.class, Child.class, Target.class, ArityFixture.class})
                        for (Hierarchy hierarchy : Hierarchy.values()) {
                            QuerySpec query = QuerySpec.builder(owner, MemberKind.METHOD).name("pick").selection(Selection.ALL).hierarchy(hierarchy).candidateBudget(1000 + round).build();
                            eq("java-visible:" + owner.getName() + ":" + hierarchy, scope.resolve(query).receipt().coverage().universe());
                            QuerySpec named = QuerySpec.builder(new String(owner.getName()), MemberKind.METHOD).name("zero").hierarchy(hierarchy).candidateBudget(1000 + round).build();
                            eq("java-visible:" + owner.getName() + ":" + hierarchy, scope.resolve(named).receipt().coverage().universe());
                        }
            }
        });
        test("member-table-cache-cleared-by-epoch-and-close", () -> {
            CodeScope scope = CodeScope.open(LOADER);
            scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").build()).requireSingle(); check(memberTables(scope) > 0, "retained");
            scope.advanceCodeEpoch("tables"); eq(0, memberTables(scope));
            scope.resolve(QuerySpec.builder(Target.class, MemberKind.FIELD).name("number").build()).requireSingle(); eq(Target.class.getDeclaredFields().length, memberTables(scope));
            scope.close(); eq(0, memberTables(scope));
        });
        test("member-table-cache-no-negative-caching-of-failed-enumeration", () -> {
            try (URLClassLoader loader = isolated(missing); CodeScope scope = CodeScope.open(loader)) {
                QuerySpec query = QuerySpec.builder("fixture.MissingSignatureFixture", MemberKind.METHOD).name("available").build();
                for (int i = 0; i < 3; i++) { ResolutionResult result = scope.resolve(query); eq(ResolutionStatus.PARTIAL, result.status()); check(!result.receipt().coverage().complete(), "unknown signature"); }
                eq(0, memberTables(scope));
            }
        });
        test("member-table-cache-concurrent-different-queries-same-owner", () -> {
            ExecutorService executor = Executors.newFixedThreadPool(4);
            try (CodeScope scope = CodeScope.open(LOADER)) {
                List<Callable<Method>> work = new ArrayList<>();
                String[] names = {"zero", "one", "four", "eight", "wide", "varargs", "nullable", "throwOnce"};
                for (int round = 0; round < 8; round++) for (String name : names) {
                    QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name(name).candidateBudget(1000 + round).build();
                    work.add(() -> (Method) scope.exportRaw(scope.resolve(query).requireSingle()));
                }
                List<Future<Method>> results = executor.invokeAll(work);
                for (int i = 0; i < results.size(); i++) eq(names[i % names.length], results.get(i).get(3, TimeUnit.SECONDS).getName());
                eq(Target.class.getDeclaredMethods().length, memberTables(scope));
                eq((long) names.length, scope.diagnostics().get("bindings"));
            } finally { executor.shutdownNow(); }
        });
    }
    private static void descriptorFastPathContracts() {
        test("type-descriptor-validation-matches-previous-implementation", () -> {
            List<String> corpus = new ArrayList<>(Arrays.asList("", "V", "Z", "I", "D", "X", "L", "L;", "La;", "[I", "[V", "[[V", "[", "[[", "[L;", "[La;", "[[Ljava/lang/String;",
                    "Ljava/lang/String;", "Ljava.lang.String;", "L/a;", "La/;", "La//b;", "La/b;;", "La;b;", "La[b;", "La(b;", "La)b;", "La b;", "La\tb;", "La\u2003b;", "La\u00a0b;",
                    "La/b", "a/b;", "II", "IV", "VV", "(I)V", "L//;", "L/;", "Lx;y", "[" .repeat(255) + "I", "[".repeat(256) + "I", "[".repeat(255) + "V", "L" + "a".repeat(4094) + ";", "L" + "a".repeat(4095) + ";",
                    "La$b;", "La/b$0x1;", "Lcom/example/Foo/0x0000000800c00400;", "L\u00e9;", "[Lx//y;", "[L/x;"));
            Random random = new Random(42); String alphabet = "[L;/.()VIZa b$";
            for (int i = 0; i < 20000; i++) { StringBuilder value = new StringBuilder(); int length = random.nextInt(9); for (int c = 0; c < length; c++) value.append(alphabet.charAt(random.nextInt(alphabet.length()))); corpus.add(value.toString()); }
            for (String value : corpus) eq(outcome(() -> previousTypeOf(value)), outcome(() -> TypeDescriptor.of(value).value()));
            eq(outcome(() -> previousTypeOf(null)), outcome(() -> TypeDescriptor.of(null).value()));
            for (Class<?> type : new Class<?>[]{void.class, boolean.class, byte.class, char.class, short.class, int.class, long.class, float.class, double.class, String.class, int[].class, String[][].class, Map.Entry.class})
                eq(previousTypeOf(type.isArray() ? type.getName().replace('.', '/') : type.isPrimitive() ? TypeDescriptor.fromClass(type).value() : "L" + type.getName().replace('.', '/') + ";"), TypeDescriptor.fromClass(type).value());
        });
        test("type-descriptor-reuse-survives-slot-collisions", () -> {
            // 510 distinct names over 256 slots, so some must share a slot and replace each other.
            List<Class<?>> types = new ArrayList<>(Arrays.asList(String.class, Map.Entry.class, Target.class));
            for (int dimensions = 1; dimensions <= 255; dimensions++) for (Class<?> element : new Class<?>[]{int.class, String.class})
                types.add(java.lang.reflect.Array.newInstance(element, new int[dimensions]).getClass());
            for (int pass = 0; pass < 2; pass++) for (Class<?> type : types)
                for (int repeat = 0; repeat < 2; repeat++) eq(type.descriptorString(), TypeDescriptor.fromClass(type).value());
        });
        test("owner-normalization-matches-previous-implementation", () -> {
            Runnable lambda = () -> { };
            String hidden = lambda.getClass().getName(); check(hidden.indexOf('/') > 0, "lambda proxy is a hidden class: " + hidden);
            List<String> owners = new ArrayList<>(Arrays.asList("java.lang.String", "java/lang/String", "a.b/c", hidden, "a..b", "a//b", "a./b", "a/.b", ".a", "a.", "/a", "a/", ".", "/", "a;b", "a b", "a\tb", "a\u2003b", "a\u00a0b", "a[]", "a(b", "a)b", "L", ";", "", "x".repeat(4094), "x".repeat(4095), "x".repeat(4093) + ".", "." + "x".repeat(4094)));
            Random random = new Random(7); String alphabet = "./;[()ab L$\t\u2003\u00a0";
            for (int i = 0; i < 20000; i++) { StringBuilder value = new StringBuilder(); int length = random.nextInt(7); for (int c = 0; c < length; c++) value.append(alphabet.charAt(random.nextInt(alphabet.length()))); owners.add(value.toString()); }
            for (String owner : owners) {
                eq(outcome(() -> previousOwner(owner)), outcome(() -> MemberDescriptor.field(owner, "f", "I").owner()));
                eq(outcome(() -> previousOwner(owner)), outcome(() -> QuerySpec.builder(owner, MemberKind.FIELD).build().owner()));
            }
            eq(outcome(() -> previousOwner(null)), outcome(() -> MemberDescriptor.field(null, "f", "I").owner()));
            eq(outcome(() -> previousOwner(null)), outcome(() -> QuerySpec.builder((String) null, MemberKind.FIELD).build().owner()));
            // These stricter Unicode rules are intentionally checked independently of the historical oracle.
            String emoji = new String(Character.toChars(0x1f600));
            for (String valid : Arrays.asList("a.b", "a/b", "a.b/c", "\u4e2d\u6587.\u7c7b", "a\u00a0b", "a." + emoji,
                    "x".repeat(4094), "x".repeat(4092) + emoji, "x".repeat(4092) + "/y")) {
                String expected = valid.replace('/', '.');
                for (String input : Arrays.asList(valid, new String(valid))) {
                    MemberDescriptor field = MemberDescriptor.field(input, "f", "I");
                    MemberDescriptor method = MemberDescriptor.method(input, "m", "V");
                    MemberDescriptor constructor = MemberDescriptor.constructor(input);
                    QuerySpec query = QuerySpec.builder(input, MemberKind.FIELD).build();
                    eq(expected, field.owner()); eq(expected, method.owner());
                    eq(expected, constructor.owner()); eq(expected, query.owner());
                    if (input.indexOf('/') < 0) {
                        check(field.owner() == input && method.owner() == input && constructor.owner() == input && query.owner() == input,
                                "already normalized owner retains its input");
                    }
                }
            }
            for (String invalid : Arrays.asList("a\0b", "a\uD800b", "a\uDC00b", "a\u2003b", "a./b", "a/.b", ".a", "a/",
                    "x".repeat(4093) + emoji, "\0" + "x".repeat(4094))) {
                String message = invalid.length() > 4094 ? "descriptor length" : "reference name";
                eq(message, expect(IllegalArgumentException.class, () -> MemberDescriptor.field(invalid, "f", "I")).getMessage());
                eq(message, expect(IllegalArgumentException.class, () -> MemberDescriptor.method(invalid, "m", "V")).getMessage());
                eq(message, expect(IllegalArgumentException.class, () -> MemberDescriptor.constructor(invalid)).getMessage());
                eq(message, expect(IllegalArgumentException.class, () -> QuerySpec.builder(invalid, MemberKind.FIELD)).getMessage());
            }
            eq("invalid descriptor: X", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("a..b", "m", "I", "X")).getMessage());
            eq("invalid descriptor: X", expect(IllegalArgumentException.class,
                    () -> MemberDescriptor.method("a..b", "m", "X")).getMessage());
            expect(NullPointerException.class, () -> MemberDescriptor.create(null, "a..b", "m", "I"));
            eq("reference name", expect(IllegalArgumentException.class,
                    () -> QuerySpec.builder("a..b", null)).getMessage());
            Method run = lambda.getClass().getDeclaredMethod("run");
            eq(previousOwner(hidden), MemberDescriptor.from(run).owner()); eq(MemberDescriptor.from(run), new MethodSchema(run).descriptor());
        });
        test("descriptor-from-and-schema-match-string-round-trip", () -> {
            List<Member> members = new ArrayList<>();
            class Enclosing {
                class Inner {
                    Inner() { }
                    Inner(int value) { }
                }
            }
            Constructor<?> implicit = Enclosing.Inner.class.getDeclaredConstructor(Enclosing.class);
            Constructor<?> explicit = Enclosing.Inner.class.getDeclaredConstructor(Enclosing.class, int.class);
            eq(1, implicit.getParameterCount()); eq(2, explicit.getParameterCount());
            members.add(implicit); members.add(explicit);
            for (Class<?> owner : new Class<?>[]{String.class, Target.class, Child.class, Parent.class, ArityFixture.class, HashMap.class, Thread.State.class}) {
                members.addAll(Arrays.asList(owner.getDeclaredMethods())); members.addAll(Arrays.asList(owner.getDeclaredFields())); members.addAll(Arrays.asList(owner.getDeclaredConstructors()));
            }
            for (Member member : members) {
                MemberDescriptor expected = previousFrom(member), actual = MemberDescriptor.from(member);
                eq(expected, actual); eq(expected.signature(), actual.signature()); eq(expected.hashCode(), actual.hashCode());
                eq(Objects.hash(actual.kind(), actual.owner(), actual.name(), actual.parameters(), actual.type()), actual.hashCode()); eq(actual.hashCode(), actual.hashCode());
                if (!(member instanceof Field)) {
                    MethodSchema schema = new MethodSchema(member);
                    eq(expected, schema.descriptor()); check(schema.rawMember() == member, "raw member");
                    Class<?>[] original = member instanceof Method ? ((Method) member).getParameterTypes() : ((Constructor<?>) member).getParameterTypes();
                    Class<?>[] snapshot = schema.parameterTypes();
                    check(Arrays.equals(original, snapshot), "parameter snapshot");
                    eq(original.length, actual.parameters().size());
                    if (snapshot.length != 0) {
                        snapshot[0] = null;
                        check(Arrays.equals(original, schema.parameterTypes()), "parameter array escaped");
                        eq(expected, schema.descriptor());
                    } else {
                        expect(UnsupportedOperationException.class, () -> actual.parameters().clear());
                    }
                }
                expect(UnsupportedOperationException.class, () -> actual.parameters().add(TypeDescriptor.of("I")));
            }
        });
        test("query-summary-memoized-and-unchanged", () -> {
            QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").parameters(int.class, int.class, int.class, int.class).returns(int.class).build();
            String expected = QuerySpec.RULE_VERSION + ":METHOD:" + Target.class.getName() + ":four:UNIQUE:DECLARED:null:null:null:null:4:16384:4096:256:null:[int, int, int, int]:null:int:null";
            eq(expected, query.summary()); check(query.summary() == query.summary(), "memoized instance");
            QuerySpec exact = QuerySpec.exact(descriptor("zero", "I"));
            eq(QuerySpec.RULE_VERSION + ":METHOD:" + Target.class.getName() + ":zero:EXACT:DECLARED:" + Target.class.getName() + "#zero()I:null:null:null:-1:16384:4096:256:null:null:null:null:null", exact.summary());
            String head = QuerySpec.RULE_VERSION + ":METHOD:" + Target.class.getName() + ":";
            eq(head + "null:ALL:SUPERCLASSES:null:true:false:true:2:7:8:9:null:[" + String.class + ", " + int[].class + "]:null:" + Runnable.class + ":p:req=1:forb=16:assign=" + Object.class,
                    QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.ALL).hierarchy(Hierarchy.SUPERCLASSES).staticOnly(true).bridge(false).synthetic(true).parameters(String.class, int[].class)
                            .candidateBudget(7).resultLimit(8).depthLimit(9).returns(Runnable.class).provider("p").requiredModifiers(1).forbiddenModifiers(16).returnAssignableTo(Object.class).build().summary());
            CompatibilityPolicy policy = CompatibilityPolicy.values()[0];
            eq(head + "four:UNIQUE:DECLARED:null:null:null:null:2:16384:4096:256:" + policy + ":null:[" + String.class + ", null]:null:null",
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").arguments(policy, "x", null).build().summary());
            eq(head + "four:UNIQUE:DECLARED:null:null:null:null:0:16384:4096:256:" + policy + ":[]:[]:null:null",
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").parameters().arguments(policy).build().summary());
            String bare = head + "four:UNIQUE:DECLARED:null:null:null:null:-1:16384:4096:256:null:null:null:null:null";
            eq(bare + ":req=1:forb=0:assign=null", QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").requiredModifiers(1).build().summary());
            eq(bare + ":req=0:forb=16:assign=null", QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").forbiddenModifiers(16).build().summary());
            eq(bare + ":req=0:forb=0:assign=" + Object.class, QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").returnAssignableTo(Object.class).build().summary());
        });
    }
    private static void apiAdditionContracts() {
        test("query-shortcuts-equal-builder-forms", () -> {
            QuerySpec method = QuerySpec.method(Target.class, "four", int.class, int.class, int.class, int.class);
            QuerySpec built = QuerySpec.builder(Target.class, MemberKind.METHOD).name("four").parameters(int.class, int.class, int.class, int.class).build();
            eq(built, method); eq(built.hashCode(), method.hashCode()); eq(built.summary(), method.summary());
            eq(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").parameters().build(), QuerySpec.method(Target.class, "zero"));
            eq(QuerySpec.builder(Target.class, MemberKind.FIELD).name("number").build(), QuerySpec.field(Target.class, "number"));
            eq(QuerySpec.builder(Target.class, MemberKind.CONSTRUCTOR).parameters(int.class).build(), QuerySpec.constructor(Target.class, int.class));
            eq(0, QuerySpec.constructor(Target.class).parameterCount()); eq(-1, QuerySpec.field(Target.class, "number").parameterCount());
            expect(IllegalArgumentException.class, () -> QuerySpec.method(Target.class, null)); expect(IllegalArgumentException.class, () -> QuerySpec.method(Target.class, "four", (Class<?>) null));
            expect(IllegalArgumentException.class, () -> QuerySpec.field(Target.class, "")); expect(NullPointerException.class, () -> QuerySpec.method(null, "x"));
        });
        test("bind-query-shortcuts-require-single", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                eq("string", scope.bindMethod(QuerySpec.method(Target.class, "pick", String.class)).call(new Target(), "x"));
                eq(ResolutionStatus.AMBIGUOUS, expect(ResolutionException.class, () -> scope.bindMethod(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").build())).status());
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, expect(ResolutionException.class, () -> scope.bindMethod(QuerySpec.method(Target.class, "pick", Object.class))).status());
                Target target = new Target(); FieldPlan field = scope.bindField(QuerySpec.field(Target.class, "number")); field.set(target, 7); eq(7, field.get(target));
                eq(5, ((Target) scope.bindConstructor(QuerySpec.constructor(Target.class, int.class)).create(5)).number);
                expect(IllegalArgumentException.class, () -> scope.bindMethod(QuerySpec.field(Target.class, "number")));
            }
            CodeScope closed = CodeScope.open(LOADER); closed.close();
            eq(ResolutionStatus.STALE, expect(ResolutionException.class, () -> closed.bindMethod(QuerySpec.method(Target.class, "zero"))).status());
        });
        test("plan-varargs-call-matches-invoke", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                MethodPlan four = scope.bindMethod(QuerySpec.method(Target.class, "four", int.class, int.class, int.class, int.class));
                MethodPlan varargs = scope.bindMethod(QuerySpec.method(Target.class, "varargs", String[].class));
                MethodPlan zero = scope.bindMethod(QuerySpec.method(Target.class, "zero")), fail = scope.bindMethod(QuerySpec.method(Target.class, "throwOnce"));
                Target target = new Target();
                eq(10, four.call(target, 1, 2, 3, 4)); eq(10, four.call(target, new Object[]{1, 2, 3, 4})); eq(0, zero.call(target));
                eq(2, varargs.call(target, (Object) new String[]{"a", "b"}));
                Object[][] cases = {{null, new Object[]{1, 2, 3, 4}}, {target, new Object[]{1, 2, 3}}, {target, new Object[]{1, "2", 3, 4}}, {"wrong", new Object[]{1, 2, 3, 4}}, {target, null}};
                for (Object[] item : cases) eq(failureType(() -> four.invoke(item[0], (Object[]) item[1])), failureType(() -> four.call(item[0], (Object[]) item[1])));
                eq(failureType(() -> fail.invoke(target, new Object[0])), failureType(() -> fail.call(target))); eq(2, target.calls);
                ConstructorPlan constructor = scope.bindConstructor(QuerySpec.constructor(Target.class, int.class));
                eq(failureType(() -> constructor.newInstance(new Object[]{-1})), failureType(() -> constructor.create(-1)));
                eq(failureType(() -> constructor.newInstance(new Object[0])), failureType(() -> constructor.create()));
                scope.close(); expect(StalePlanException.class, () -> four.call(target, 1, 2, 3, 4)); expect(StalePlanException.class, () -> constructor.create(1));
            }
        });
        test("open-with-policy-uses-default-capacity", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS)) {
                eq(AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS, scope.accessPolicy());
                Field capacity = CodeScope.class.getDeclaredField("capacity"); capacity.setAccessible(true); eq(4096, capacity.getInt(scope));
                eq(42, scope.bindMethod(QuerySpec.method(Target.class, "privateValue")).call(new Target()));
            }
            expect(NullPointerException.class, () -> CodeScope.open(LOADER, null));
        });
        test("is-current-equals-three-separate-checks", () -> {
            ClassLoader other = new URLClassLoader(new URL[0], null);
            CodeScope scope = CodeScope.open(LOADER);
            try {
                for (int phase = 0; phase < 3; phase++) {
                    if (phase == 1) scope.advanceCodeEpoch("is-current");
                    if (phase == 2) scope.close();
                    String id = scope.identity(); long epoch = scope.codeEpoch();
                    for (ClassLoader loader : new ClassLoader[]{LOADER, other, null})
                        for (String identity : new String[]{id, new String(id), "other", null})
                            for (long candidate : new long[]{epoch, epoch + 1, epoch - 1})
                                eq(scope.usesLoader(loader) && scope.identity().equals(identity) && scope.codeEpoch() == candidate, scope.isCurrent(loader, identity, candidate));
                    eq(phase < 2, scope.isCurrent(LOADER, id, epoch));
                }
                try (CodeScope nullLoader = CodeScope.open(null)) { check(nullLoader.isCurrent(null, nullLoader.identity(), 0), "bootstrap loader scope"); }
            } finally { scope.close(); }
        });
        test("resolve-raw-matches-resolve-without-bindings-or-cache", () -> {
            List<QuerySpec> queries = Arrays.asList(
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build(),
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").build(),
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).build(),
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod").build(),
                    QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod").candidateBudget(1).build(),
                    QuerySpec.builder(Child.class, MemberKind.METHOD).name("hashCode").parameters().hierarchy(Hierarchy.SUPERCLASSES).build(),
                    QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).build(),
                    QuerySpec.builder("missing.Owner", MemberKind.METHOD).name("x").build(),
                    QuerySpec.exact(descriptor("four", "I", "I", "I", "I", "I")), QuerySpec.exact(descriptor("four", "J", "I", "I", "I", "I")),
                    QuerySpec.constructor(Target.class, int.class), QuerySpec.field(Target.class, "number"));
            try (CodeScope raw = CodeScope.open(LOADER)) {
                for (int pass = 0; pass < 2; pass++) for (QuerySpec query : queries) {
                    try (CodeScope tokens = CodeScope.open(LOADER)) {
                        ResolutionResult expected = tokens.resolve(query); RawResolution actual = raw.resolveRaw(query);
                        eq(expected.status(), actual.status()); eq(expected.receipt().reason(), actual.receipt().reason());
                        eq(expected.receipt().querySummary(), actual.receipt().querySummary()); eq(expected.receipt().selection(), actual.receipt().selection());
                        eq(expected.receipt().coverage().complete(), actual.receipt().coverage().complete()); eq(expected.receipt().coverage().inspected(), actual.receipt().coverage().inspected());
                        eq(expected.receipt().coverage().universe(), actual.receipt().coverage().universe()); eq(expected.receipt().descriptors(), actual.receipt().descriptors());
                        eq(expected.receipt().causeType(), actual.receipt().causeType()); eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, actual.receipt().interruptionOrigin());
                        eq(expected.members().size(), actual.members().size());
                        for (int i = 0; i < expected.members().size(); i++) eq(tokens.exportRaw(expected.members().get(i)), actual.members().get(i));
                        expect(UnsupportedOperationException.class, () -> actual.members().clear());
                    }
                }
                eq(0L, raw.diagnostics().get("bindings")); eq(0L, raw.diagnostics().get("cachedQueries")); eq(0L, raw.diagnostics().get("cacheHits")); eq(0L, raw.diagnostics().get("inFlight"));
            }
        });
        test("resolve-raw-reuses-cached-token-result", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build();
                ResolutionResult tokens = scope.resolve(query); RawResolution raw = scope.resolveRaw(query);
                eq(1L, scope.diagnostics().get("cacheHits")); check(raw.receipt() == tokens.receipt(), "same receipt");
                for (int i = 0; i < tokens.members().size(); i++) check(scope.exportRaw(tokens.members().get(i)) == raw.members().get(i), "slot member instance");
                eq(2L, scope.diagnostics().get("bindings")); eq(1L, scope.diagnostics().get("cachedQueries"));
            }
        });
        test("resolve-raw-ignores-binding-capacity", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 1)) {
                scope.bindMethod(QuerySpec.method(Target.class, "zero"));
                QuerySpec both = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build();
                RawResolution raw = scope.resolveRaw(both); eq(ResolutionStatus.ALL_MATCHES, raw.status()); eq(2, raw.members().size()); check(raw.receipt().coverage().complete(), "complete");
                ResolutionResult tokens = scope.resolve(both); eq(ResolutionStatus.PARTIAL, tokens.status()); eq("binding_capacity", tokens.receipt().reason());
                eq(1L, scope.diagnostics().get("bindings"));
                for (int i = 0; i < 5; i++) eq(2, scope.resolveRaw(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).candidateBudget(100 + i).build()).members().size());
                eq(1L, scope.diagnostics().get("bindings"));
            }
        });
        test("resolve-raw-applies-access-policy-and-outlives-close", () -> {
            QuerySpec hidden = QuerySpec.method(Target.class, "privateValue");
            CodeScope suppress = CodeScope.open(LOADER, AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS);
            Method open = (Method) suppress.resolveRaw(hidden).members().get(0); check(accessibleFlag(open), "setAccessible applied");
            suppress.close(); eq(42, open.invoke(new Target()));
            try (CodeScope preserve = CodeScope.open(LOADER)) { check(!accessibleFlag(preserve.resolveRaw(hidden).members().get(0)), "access unchanged"); }
        });
        test("resolve-raw-closed-and-interrupted", () -> {
            CodeScope scope = CodeScope.open(LOADER);
            try {
                Thread.currentThread().interrupt();
                RawResolution cancelled = scope.resolveRaw(QuerySpec.method(Target.class, "zero"));
                check(Thread.currentThread().isInterrupted(), "flag preserved"); eq(ResolutionStatus.CANCELLED, cancelled.status()); eq("interrupted", cancelled.receipt().reason()); check(cancelled.members().isEmpty(), "no members");
            } finally { Thread.interrupted(); }
            scope.close();
            RawResolution stale = scope.resolveRaw(QuerySpec.method(Target.class, "zero"));
            eq(ResolutionStatus.STALE, stale.status()); eq("scope_closed", stale.receipt().reason()); check(stale.members().isEmpty(), "no members");
        });
        test("resolve-raw-provider-single-flight", () -> {
            Provider provider = new Provider("p", ""); provider.entered = new CountDownLatch(1); provider.exit = new CountDownLatch(1);
            CodeScope scope = providerScope(provider); ExecutorService executor = Executors.newFixedThreadPool(2);
            try {
                Future<RawResolution> owner = executor.submit(() -> scope.resolveRaw(providerQuery())); await(provider.entered);
                Thread waiterThread = executor.submit(Thread::currentThread).get(2, TimeUnit.SECONDS);
                Future<RawResolution> waiter = executor.submit(() -> scope.resolveRaw(providerQuery()));
                awaitScopeWaiter(scope, waiterThread);
                provider.exit.countDown();
                RawResolution first = owner.get(3, TimeUnit.SECONDS), second = waiter.get(3, TimeUnit.SECONDS);
                eq(ResolutionStatus.RESOLVED, first.status()); check(first == second, "shared flight"); eq(1, provider.discoveries.get());
                eq(Target.class.getDeclaredMethod("zero"), first.members().get(0)); eq(0L, scope.diagnostics().get("bindings"));
            } finally { provider.exit.countDown(); scope.close(); executor.shutdownNow(); }
        });
        test("raw-and-token-misses-use-independent-flights", () -> {
            Provider provider = flightProvider(2);
            AtomicReference<RawResolution> raw = new AtomicReference<>();
            AtomicReference<ResolutionResult> tokens = new AtomicReference<>();
            try (CodeScope scope = flightScope(provider)) {
                QuerySpec query = providerQuery();
                try (Workers workers = new Workers(3000, provider.exit)) {
                    Thread rawThread = workers.start(() -> raw.set(resolveProviderRaw(scope, query)));
                    Thread tokenThread = workers.start(() -> tokens.set(scope.resolve(query)));
                    // Neither discovery can finish before both result shapes have entered the provider.
                    long start = System.nanoTime();
                    while (!provider.entered.await(10, TimeUnit.MILLISECONDS)) {
                        if (provider.discoveries.get() == 1) {
                            QueryCoordinator<?, ?> coordinator = (QueryCoordinator<?, ?>) field(CodeScope.class, "coordinator").get(scope);
                            if (coordinatorWaitsFor(coordinator, rawThread, tokenThread) ||
                                    coordinatorWaitsFor(coordinator, tokenThread, rawThread)) {
                                throw new AssertionError("raw-token shared flight observed");
                            }
                        }
                        check(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(3), "independent provider startup timeout");
                    }
                    eq(2, provider.discoveries.get());
                    eq(2L, scope.diagnostics().get("inFlight"));
                    eq(0L, scope.diagnostics().get("bindings"));
                    provider.exit.countDown();
                }
                RawResolution first = raw.get();
                ResolutionResult second = tokens.get();
                eq(ResolutionStatus.RESOLVED, first.status());
                eq(ResolutionStatus.RESOLVED, second.status());
                eq(1, first.members().size());
                eq(Target.class.getDeclaredMethod("zero"), first.members().get(0));
                eq(first.members().get(0), scope.exportRaw(second.requireSingle()));
                eq(first.receipt().descriptors(), second.receipt().descriptors());
                eq(1L, scope.diagnostics().get("bindings"));
                eq(0L, scope.diagnostics().get("inFlight"));
                eq(2, provider.discoveries.get());
                RawResolution cached = scope.resolveRaw(query);
                check(cached.receipt() == second.receipt(), "completed token receipt reused by raw query");
                eq(2, provider.discoveries.get());
            }
            eq(1, provider.closes.get());
        });
        test("raw-waiter-interrupt-preserves-owner-and-origin", () -> {
            Provider provider = flightProvider(1);
            AtomicReference<RawResolution> ownerResult = new AtomicReference<>();
            AtomicReference<RawResolution> waiterResult = new AtomicReference<>();
            AtomicBoolean waiterInterrupted = new AtomicBoolean();
            try (CodeScope scope = flightScope(provider)) {
                try (Workers workers = new Workers(3000, provider.exit)) {
                    Thread owner = workers.start(() -> ownerResult.set(resolveProviderRaw(scope, providerQuery())));
                    workers.awaitStart(provider.entered);
                    QueryCoordinator<?, ?> coordinator = (QueryCoordinator<?, ?>) field(CodeScope.class, "coordinator").get(scope);
                    Thread waiter = workers.start(() -> {
                        waiterResult.set(resolveProviderRaw(scope, providerQuery()));
                        waiterInterrupted.set(Thread.currentThread().isInterrupted());
                    });
                    awaitCoordinatorWait(coordinator, waiter, owner);
                    waiter.interrupt();
                    waiter.join(2000);
                    check(!waiter.isAlive(), "raw waiter finished independently");
                    synchronized (coordinator) {
                        Map<?, ?> waits = (Map<?, ?>) field(QueryCoordinator.class, "waits").get(coordinator);
                        check(waits == null || !waits.containsKey(waiter), "interrupted raw waiter dependency removed");
                    }
                    RawResolution cancelled = waiterResult.get();
                    check(cancelled != null, "raw waiter returned a cancellation result");
                    eq(ResolutionStatus.CANCELLED, cancelled.status());
                    eq("wait_interrupted", cancelled.receipt().reason());
                    check(cancelled.receipt().interruptionOrigin() == ResolutionReceipt.InterruptionOrigin.SINGLE_FLIGHT_WAITER,
                            "raw waiter interruption origin lost");
                    check(cancelled.members().isEmpty() && cancelled.receipt().descriptors().isEmpty(), "cancelled raw waiter has no members");
                    check(waiterInterrupted.get(), "raw waiter interrupt retained");
                    check(owner.isAlive() && ownerResult.get() == null, "raw owner remains blocked");
                    eq(1L, scope.diagnostics().get("inFlight"));
                    eq(1, provider.discoveries.get());
                    provider.exit.countDown();
                }
                RawResolution completed = ownerResult.get();
                eq(ResolutionStatus.RESOLVED, completed.status());
                eq(ResolutionReceipt.InterruptionOrigin.UNKNOWN, completed.receipt().interruptionOrigin());
                eq(Collections.singletonList(Target.class.getDeclaredMethod("zero")), completed.members());
                eq(1, provider.discoveries.get());
                eq(0L, scope.diagnostics().get("bindings"));
                eq(0L, scope.diagnostics().get("cachedQueries"));
                eq(0L, scope.diagnostics().get("inFlight"));
            }
            eq(1, provider.closes.get());
        });
        test("final-drain-clears-late-provider-caches", () -> {
            Provider blocking = new Provider("p", ""); blocking.entered = new CountDownLatch(1); blocking.exit = new CountDownLatch(1);
            CodeScope closing = providerScope(blocking); ExecutorService single = Executors.newSingleThreadExecutor();
            try {
                Future<RawResolution> inFlight = single.submit(() -> closing.resolveRaw(providerQuery())); await(blocking.entered);
                closing.close(); eq(CodeScope.State.RETIRING, closing.state()); eq(0, blocking.closes.get());
                eq(0L, closing.diagnostics().get("parameterReads"));
                eq(null, loadedTypes(closing));
                blocking.exit.countDown(); RawResolution late = inFlight.get(3, TimeUnit.SECONDS);
                eq(ResolutionStatus.STALE, late.status()); eq("scope_invalidated", late.receipt().reason()); check(late.members().isEmpty(), "no members after close");
                eq(1, blocking.closes.get()); eq(CodeScope.State.CLOSED, closing.state());
                // The provider resumed after close's initial clear. Its candidate was actually inspected,
                // but the final release must clear the schema and type caches it populated again.
                Map<String, Long> drained = closing.diagnostics();
                check(drained.get("parameterReads") > 0, "late provider candidate reached schema creation");
                eq(0L, drained.get("inFlight"));
                eq(0L, drained.get("schemas"));
                eq(null, loadedTypes(closing));
            } finally { blocking.exit.countDown(); closing.close(); single.shutdownNow(); }
        });
    }
    private static void hardeningContracts() {
        List<String> diagnosticKeys = Arrays.asList("cacheHits", "cachedQueries", "bindings", "schemas", "parameterReads", "candidateChecks", "lookups", "inFlight");
        test("scope-lazy-allocation-and-close-release", () -> {
            Field cache = field(CodeScope.class, "cache"), slots = field(CodeScope.class, "memberSlots"), coordinator = field(CodeScope.class, "coordinator");
            try (CodeScope unused = CodeScope.open(LOADER)) {
                eq(null, cache.get(unused)); eq(null, slots.get(unused)); eq(null, coordinator.get(unused));
                unused.close();
                eq(null, cache.get(unused)); eq(null, slots.get(unused)); eq(null, coordinator.get(unused));
                Map<String, Long> unusedDiag = unused.diagnostics();
                eq(diagnosticKeys, new ArrayList<>(unusedDiag.keySet()));
                for (long value : unusedDiag.values()) eq(0L, value);
            }
            try (CodeScope used = CodeScope.open(LOADER)) {
                used.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle();
                check(cache.get(used) != null && slots.get(used) != null && coordinator.get(used) != null, "allocated after resolve");
                used.close();
                eq(null, cache.get(used)); eq(null, slots.get(used)); eq(null, coordinator.get(used));
                Map<String, Long> usedDiag = used.diagnostics();
                eq(diagnosticKeys, new ArrayList<>(usedDiag.keySet()));
                eq(0L, usedDiag.get("cachedQueries")); eq(0L, usedDiag.get("cacheHits"));
                eq(0L, usedDiag.get("bindings")); eq(0L, usedDiag.get("schemas")); eq(0L, usedDiag.get("inFlight"));
            }
        });
        test("resolve-raw-cache-hit-and-immutability", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 16)) {
                QuerySpec single = QuerySpec.exact(descriptor("zero", "I"));
                QuerySpec multi = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.ALL).build();
                ResolutionResult singleTokens = scope.resolve(single);
                ResolutionResult multiTokens = scope.resolve(multi);
                long bindingsAfterResolve = scope.diagnostics().get("bindings");
                Member rawZero = scope.exportRaw(singleTokens.requireSingle());

                RawResolution singleHit = scope.resolveRaw(single);
                eq(1L, scope.diagnostics().get("cacheHits")); eq(0L, scope.diagnostics().get("inFlight"));
                eq(bindingsAfterResolve, scope.diagnostics().get("bindings"));
                eq(1, singleHit.members().size()); check(singleHit.members().get(0) == rawZero, "cached single member");
                expect(UnsupportedOperationException.class, () -> singleHit.members().clear());
                expect(UnsupportedOperationException.class, () -> singleHit.members().add(rawZero));

                RawResolution singleHitAgain = scope.resolveRaw(single);
                eq(2L, scope.diagnostics().get("cacheHits")); eq(0L, scope.diagnostics().get("inFlight"));
                eq(1, singleHitAgain.members().size());

                RawResolution multiHit = scope.resolveRaw(multi);
                eq(3L, scope.diagnostics().get("cacheHits")); eq(0L, scope.diagnostics().get("inFlight"));
                eq(multiTokens.members().size(), multiHit.members().size());
                expect(UnsupportedOperationException.class, () -> multiHit.members().clear());
                expect(UnsupportedOperationException.class, () -> multiHit.members().add(rawZero));

                RawResolution emptyRaw = scope.resolveRaw(QuerySpec.builder(Target.class, MemberKind.METHOD).name("noSuchMethod").build());
                eq(0, emptyRaw.members().size()); eq(0L, scope.diagnostics().get("inFlight"));
                expect(UnsupportedOperationException.class, () -> emptyRaw.members().clear());
                expect(UnsupportedOperationException.class, () -> emptyRaw.members().add(rawZero));

                RawResolution uncachedSingle = scope.resolveRaw(QuerySpec.exact(descriptor("one", "I", "I")));
                eq(1, uncachedSingle.members().size()); eq(0L, scope.diagnostics().get("inFlight"));
                Member rawOne = uncachedSingle.members().get(0);
                expect(UnsupportedOperationException.class, () -> uncachedSingle.members().clear());
                expect(UnsupportedOperationException.class, () -> uncachedSingle.members().add(rawOne));
            }
        });
        test("plan-constructors-null-and-kind-checks", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                ResolvedMember method = scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle();
                ResolvedMember fld = scope.resolve(QuerySpec.exact(MemberDescriptor.field(Target.class.getName(), "number", "I"))).requireSingle();
                ResolvedMember ctor = scope.resolve(QuerySpec.exact(MemberDescriptor.constructor(Target.class.getName(), "I"))).requireSingle();
                expect(NullPointerException.class, () -> new MethodPlan(null, method));
                expect(NullPointerException.class, () -> new MethodPlan(scope, null));
                expect(IllegalArgumentException.class, () -> new MethodPlan(scope, fld));
                expect(IllegalArgumentException.class, () -> new MethodPlan(scope, ctor));
                expect(NullPointerException.class, () -> new FieldPlan(null, fld));
                expect(NullPointerException.class, () -> new FieldPlan(scope, null));
                expect(IllegalArgumentException.class, () -> new FieldPlan(scope, method));
                expect(IllegalArgumentException.class, () -> new FieldPlan(scope, ctor));
                expect(NullPointerException.class, () -> new ConstructorPlan(null, ctor));
                expect(NullPointerException.class, () -> new ConstructorPlan(scope, null));
                expect(IllegalArgumentException.class, () -> new ConstructorPlan(scope, method));
                expect(IllegalArgumentException.class, () -> new ConstructorPlan(scope, fld));
            }
        });
        test("scope-entry-points-null-kind-and-closed-contracts", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                ResolvedMember method = scope.resolve(QuerySpec.exact(descriptor("zero", "I"))).requireSingle();
                ResolvedMember fld = scope.resolve(QuerySpec.exact(MemberDescriptor.field(Target.class.getName(), "number", "I"))).requireSingle();
                Target target = new Target();
                for (boolean closed : new boolean[]{false, true}) {
                    if (closed) scope.close();
                    expect(NullPointerException.class, () -> scope.invokeMethod(null, target, new Object[0]));
                    expect(NullPointerException.class, () -> scope.getField(null, target));
                    expect(NullPointerException.class, () -> scope.setField(null, target, 1));
                    expect(NullPointerException.class, () -> scope.getByteField(null, target));
                    expect(NullPointerException.class, () -> scope.setFloatField(null, target, 1f));
                    expect(NullPointerException.class, () -> scope.construct(null, new Object[0]));
                    expect(NullPointerException.class, () -> scope.exportRaw(null));
                    expect(NullPointerException.class, () -> scope.bindMethod((ResolvedMember) null));
                    expect(NullPointerException.class, () -> scope.bindField((ResolvedMember) null));
                    expect(NullPointerException.class, () -> scope.bindConstructor((ResolvedMember) null));
                    if (!closed) {
                        expect(IllegalArgumentException.class, () -> scope.invokeMethod(fld, target, new Object[0]));
                        expect(IllegalArgumentException.class, () -> scope.getField(method, target));
                        expect(IllegalArgumentException.class, () -> scope.setField(method, target, 1));
                        expect(IllegalArgumentException.class, () -> scope.construct(method, new Object[0]));
                        eq(0L, scope.diagnostics().get("inFlight"));
                    } else {
                        expect(StalePlanException.class, () -> scope.invokeMethod(fld, target, new Object[0]));
                        expect(StalePlanException.class, () -> scope.getField(method, target));
                        expect(StalePlanException.class, () -> scope.setField(method, target, 1));
                        expect(StalePlanException.class, () -> scope.construct(method, new Object[0]));
                    }
                }
            }
        });
        test("descriptor-and-query-unicode-character-boundaries", () -> {
            for (String bad : new String[]{"\0", "\uD800", "\uDC00", "\uD800a"}) {
                expect(IllegalArgumentException.class, () -> TypeDescriptor.of("La/" + bad + ";"));
                expect(IllegalArgumentException.class, () -> TypeDescriptor.of("L" + bad + ";"));
                expect(IllegalArgumentException.class, () -> MemberDescriptor.field("a." + bad, "f", "I"));
                expect(IllegalArgumentException.class, () -> MemberDescriptor.field(bad, "f", "I"));
                expect(IllegalArgumentException.class, () -> MemberDescriptor.field("X", "f" + bad, "I"));
                expect(IllegalArgumentException.class, () -> MemberDescriptor.field("X", bad, "I"));
                expect(IllegalArgumentException.class, () -> QuerySpec.builder("a." + bad, MemberKind.FIELD));
                expect(IllegalArgumentException.class, () -> QuerySpec.builder(bad, MemberKind.FIELD));
            }
            String emoji = "\uD83D\uDE00";
            eq("La/" + emoji + ";", TypeDescriptor.of("La/" + emoji + ";").value());
            eq("L" + emoji + ";", TypeDescriptor.of("L" + emoji + ";").value());
            MemberDescriptor validField = MemberDescriptor.field("a." + emoji, "f" + emoji, "I");
            eq("a." + emoji, validField.owner()); eq("f" + emoji, validField.name());
            MemberDescriptor slashOwner = MemberDescriptor.field("a/" + emoji, emoji, "I");
            eq("a." + emoji, slashOwner.owner()); eq(emoji, slashOwner.name());
            MemberDescriptor validMethod = MemberDescriptor.method(emoji + ".b", "m" + emoji, "V");
            eq(emoji + ".b", validMethod.owner()); eq("m" + emoji, validMethod.name());
            eq("a." + emoji, QuerySpec.builder("a." + emoji, MemberKind.FIELD).build().owner());
            eq("a." + emoji, QuerySpec.builder("a/" + emoji, MemberKind.FIELD).build().owner());
            expect(IllegalArgumentException.class, () -> MemberDescriptor.field(emoji + ".", "f", "I"));
            expect(IllegalArgumentException.class, () -> QuerySpec.builder(emoji + ".", MemberKind.FIELD));
        });
        test("member-descriptor-from-and-method-schema-boundaries", () -> {
            expect(NullPointerException.class, () -> MemberDescriptor.from(null));
            expect(NullPointerException.class, () -> new MethodSchema(null));
            Member custom = new Member() {
                @Override public Class<?> getDeclaringClass() { return Target.class; }
                @Override public String getName() { return "custom"; }
                @Override public int getModifiers() { return Modifier.PUBLIC; }
                @Override public boolean isSynthetic() { return false; }
            };
            expect(IllegalArgumentException.class, () -> MemberDescriptor.from(custom));
            expect(IllegalArgumentException.class, () -> new MethodSchema(custom));

            Field numberField = Target.class.getDeclaredField("number");
            MethodSchema fieldSchema = new MethodSchema(numberField);
            eq(0, fieldSchema.parameterTypes().length); eq(int.class, fieldSchema.type());
            eq(MemberDescriptor.field(Target.class.getName(), "number", "I"), fieldSchema.descriptor());
            check(fieldSchema.rawMember() == numberField, "raw field retained");

            String owner = Target.class.getName();
            MemberDescriptor[] samples = {
                MemberDescriptor.from(Target.class.getDeclaredMethod("zero")),
                MemberDescriptor.from(Target.class.getDeclaredMethod("one", int.class)),
                MemberDescriptor.from(Target.class.getDeclaredMethod("four", int.class, int.class, int.class, int.class)),
                MemberDescriptor.from(Target.class.getDeclaredConstructor(int.class)),
                MemberDescriptor.from(numberField),
                MemberDescriptor.method(owner, "zero", "I"),
                MemberDescriptor.method(owner, "one", "I", "I"),
                MemberDescriptor.method(owner, "four", "I", "I", "I", "I", "I"),
                MemberDescriptor.constructor(owner, "I"),
                MemberDescriptor.field(owner, "number", "I")
            };
            String[] signatures = {
                owner + "#zero()I", owner + "#one(I)I", owner + "#four(IIII)I", owner + "#<init>(I)V", owner + "#number:I",
                owner + "#zero()I", owner + "#one(I)I", owner + "#four(IIII)I", owner + "#<init>(I)V", owner + "#number:I"
            };
            for (int i = 0; i < samples.length; i++) {
                MemberDescriptor d = samples[i];
                expect(UnsupportedOperationException.class, () -> d.parameters().clear());
                eq(Objects.hash(d.kind(), d.owner(), d.name(), d.parameters(), d.type()), d.hashCode());
                eq(signatures[i], d.signature());
            }
        });
        test("immutable-containers-reject-nulls-and-mutation", () -> {
            MemberDescriptor d = descriptor("zero", "I");
            Coverage coverage = new Coverage("fixture", true, 1, "ok");
            ResolutionReceipt receipt = new ResolutionReceipt("q", Selection.UNIQUE, ResolutionStatus.RESOLVED, coverage, Collections.singletonList(d), "ok", null);
            eq(null, receipt.causeType());
            expect(UnsupportedOperationException.class, () -> receipt.descriptors().clear());
            ResolutionReceipt emptyReceipt = new ResolutionReceipt("q", Selection.UNIQUE, ResolutionStatus.UNAVAILABLE, coverage, Collections.emptyList(), "missing", null);
            expect(UnsupportedOperationException.class, () -> emptyReceipt.descriptors().clear());
            expect(NullPointerException.class, () -> new ResolutionReceipt("q", Selection.UNIQUE, ResolutionStatus.RESOLVED, coverage, Collections.singletonList(null), "ok", null));
            expect(NullPointerException.class, () -> new ResolutionReceipt("q", Selection.UNIQUE, ResolutionStatus.RESOLVED, coverage, Arrays.asList(d, null), "ok", null));

            ResolvedMember token = new ResolvedMember("scope", 0, 1, d);
            ResolutionResult emptyResult = new ResolutionResult(ResolutionStatus.UNAVAILABLE, Collections.emptyList(), emptyReceipt);
            expect(UnsupportedOperationException.class, () -> emptyResult.members().clear());
            ResolutionResult singleResult = new ResolutionResult(ResolutionStatus.RESOLVED, Collections.singletonList(token), receipt);
            expect(UnsupportedOperationException.class, () -> singleResult.members().clear());
            expect(NullPointerException.class, () -> new ResolutionResult(ResolutionStatus.RESOLVED, Collections.singletonList(null), receipt));
            expect(NullPointerException.class, () -> new ResolutionResult(ResolutionStatus.RESOLVED, Arrays.asList(token, null), receipt));
            for (int size = 0; size <= 2; size++) {
                List<MemberDescriptor> descriptors = new ArrayList<>(Collections.nCopies(size, d));
                List<ResolvedMember> tokens = new ArrayList<>(Collections.nCopies(size, token));
                ResolutionReceipt copiedReceipt = new ResolutionReceipt("q", Selection.ALL, ResolutionStatus.ALL_MATCHES, coverage, descriptors, "ok", null);
                ResolutionResult copiedResult = new ResolutionResult(ResolutionStatus.ALL_MATCHES, tokens, copiedReceipt);
                descriptors.clear(); tokens.clear();
                eq(Collections.nCopies(size, d), copiedReceipt.descriptors());
                eq(Collections.nCopies(size, token), copiedResult.members());
                expect(UnsupportedOperationException.class, () -> copiedReceipt.descriptors().add(d));
                expect(UnsupportedOperationException.class, () -> copiedResult.members().add(token));
            }

            CandidateBatch emptyBatch = new CandidateBatch(Collections.emptyList(), "fp", "u", true);
            expect(UnsupportedOperationException.class, () -> emptyBatch.candidates().clear());
            CandidateBatch singleBatch = new CandidateBatch(Collections.singletonList(d), "fp", "u", true);
            expect(UnsupportedOperationException.class, () -> singleBatch.candidates().clear());
            expect(NullPointerException.class, () -> new CandidateBatch(Collections.singletonList(null), "fp", "u", true));
            expect(NullPointerException.class, () -> new CandidateBatch(Arrays.asList(d, null), "fp", "u", true));

            ProviderDescriptor emptyDeps = new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList());
            expect(UnsupportedOperationException.class, () -> emptyDeps.dependencies().clear());
            ProviderDescriptor singleDep = new ProviderDescriptor("p", "1", 1, 0, "", Collections.singletonList("a"));
            expect(UnsupportedOperationException.class, () -> singleDep.dependencies().clear());
            expect(NullPointerException.class, () -> new ProviderDescriptor("p", "1", 1, 0, "", Collections.singletonList(null)));
            expect(NullPointerException.class, () -> new ProviderDescriptor("p", "1", 1, 0, "", Arrays.asList("a", null)));
        });
        test("query-spec-exact-null-builder-reuse-and-hash", () -> {
            expect(NullPointerException.class, () -> QuerySpec.exact(null));
            Class<?>[] params = {int.class};
            QuerySpec.Builder builder = QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").parameters(params);
            QuerySpec first = builder.build();
            params[0] = long.class;
            builder.name("four").parameters(int.class, int.class, int.class, int.class).returns(int.class).selection(Selection.ALL).candidateBudget(99);
            QuerySpec second = builder.build();
            eq("one", first.name()); eq(1, first.parameterClasses().length); eq(int.class, first.parameterClasses()[0]);
            eq(null, first.returnClass()); eq(Selection.UNIQUE, first.selection()); eq(16384, first.candidateBudget());
            eq("four", second.name()); eq(4, second.parameterClasses().length); eq(int.class, second.returnClass());
            eq(Selection.ALL, second.selection()); eq(99, second.candidateBudget()); check(!first.equals(second), "builder builds are isolated");

            MemberDescriptor d = descriptor("four", "I", "I", "I", "I", "I");
            QuerySpec exact = QuerySpec.exact(d);
            eq(d.owner(), exact.owner()); eq(null, exact.runtimeOwner()); eq(d.kind(), exact.kind()); eq(d.name(), exact.name());
            eq(d, exact.exactDescriptor()); eq(Hierarchy.DECLARED, exact.hierarchy()); eq(Selection.EXACT, exact.selection());
            eq(null, exact.compatibility()); eq(null, exact.staticOnly()); eq(null, exact.bridge()); eq(null, exact.synthetic());
            eq(-1, exact.parameterCount()); eq(16384, exact.candidateBudget()); eq(4096, exact.resultLimit()); eq(256, exact.depthLimit());
            eq(null, exact.providerId()); eq(null, exact.parameterClasses()); eq(null, exact.argumentClasses()); eq(null, exact.returnClass());
            check(exact.portable(), "exact descriptor query is portable");
            int expectedHash = Objects.hash(exact.owner(), exact.name(), exact.kind(), exact.exactDescriptor(),
                    exact.hierarchy(), exact.selection(), exact.compatibility(), exact.staticOnly(), exact.bridge(), exact.synthetic(),
                    exact.parameterCount(), exact.candidateBudget(), exact.resultLimit(), exact.depthLimit(),
                    exact.providerId(), exact.runtimeOwner(), exact.returnClass(), 0, 0);
            eq(expectedHash, exact.hashCode());
            QuerySpec exactCopy = QuerySpec.exact(d);
            eq(exact, exactCopy); eq(exact.hashCode(), exactCopy.hashCode());
        });
        test("code-identity-strong-validation", () -> {
            for (String invalid : new String[]{"a".repeat(63), "a".repeat(65), "A".repeat(64), "a".repeat(63) + "\n", "a".repeat(64) + "\n"}) {
                expect(IllegalArgumentException.class, () -> CodeIdentity.strong(Collections.singletonMap("a", invalid), "cfg", QuerySpec.RULE_VERSION));
            }
            String digest = "0123456789abcdef".repeat(4);
            CodeIdentity first = CodeIdentity.strong(Collections.singletonMap("a", digest), "cfg", QuerySpec.RULE_VERSION);
            CodeIdentity second = CodeIdentity.strong(Collections.singletonMap("a", digest), "cfg", QuerySpec.RULE_VERSION);
            eq(CodeIdentity.Strength.STRONG, first.strength());
            eq(64, first.fingerprint().length()); eq(first.fingerprint().toLowerCase(Locale.ROOT), first.fingerprint());
            eq(first.fingerprint(), second.fingerprint()); check(first.matchesStrong(second), "deterministic strong identity");
        });
        test("provider-registry-null-guards-and-deep-dag", () -> {
            try (ProviderRegistry registry = ProviderRegistry.create(Collections.singletonList(new Provider("a", "")))) {
                eq(null, registry.provider(null));
                registry.close();
                eq(null, registry.provider(null));
            }
            expect(NullPointerException.class, () -> ProviderRegistry.create(Collections.singletonList(new Provider("a", "")), null));
            expect(NullPointerException.class, () -> ProviderRegistry.create(Collections.singletonList(null)));
            Map<String, String> nullOwner = new HashMap<>(); nullOwner.put("cap", null);
            expect(IllegalArgumentException.class, () -> ProviderRegistry.create(Arrays.asList(new Provider("a", "cap"), new Provider("b", "cap")), nullOwner));

            int nodes = 2000;
            List<Provider> chain = new ArrayList<>(nodes);
            for (int i = 0; i < nodes; i++) {
                Provider p = new Provider(String.format(Locale.ROOT, "p%04d", i), "");
                if (i + 1 < nodes) p.dependencies = Collections.singletonList(String.format(Locale.ROOT, "p%04d", i + 1));
                chain.add(p);
            }
            try (ProviderRegistry deep = ProviderRegistry.create(chain)) {
                List<String> order = deep.installationOrder();
                eq(nodes, order.size());
                for (int i = 0; i < nodes; i++) eq(String.format(Locale.ROOT, "p%04d", nodes - 1 - i), order.get(i));
            }
        });
        test("provider-registry-close-error-continues-reverse-and-suppresses", () -> {
            List<String> order = new ArrayList<>();
            IOException firstFailure = new IOException("c failed");
            SyntheticFatal fatal = new SyntheticFatal();
            IllegalStateException laterFailure = new IllegalStateException("a failed");
            Provider a = new Provider("a", ""), b = new Provider("b", ""), c = new Provider("c", "");
            b.dependencies = Collections.singletonList("a"); c.dependencies = Collections.singletonList("b");
            a.closeOrder = order; b.closeOrder = order; c.closeOrder = order;
            c.closeFailure = firstFailure; b.closeFailure = fatal; a.closeFailure = laterFailure;
            ProviderRegistry registry = ProviderRegistry.create(Arrays.asList(a, b, c));
            SyntheticFatal caught = expect(SyntheticFatal.class, registry::close);
            check(caught == fatal, "fatal Error propagated");
            eq(Arrays.asList("c", "b", "a"), order);
            Throwable[] suppressed = caught.getSuppressed();
            eq(2, suppressed.length);
            check(suppressed[0] == firstFailure && suppressed[1] == laterFailure, "prior and subsequent failures suppressed");
        });
        test("provider-unique-and-first-with-result-limit-one", () -> {
            Provider uniqueProvider = new Provider("p", "");
            uniqueProvider.candidates = Collections.singletonList(descriptor("zero", "I"));
            try (CodeScope scope = providerScope(uniqueProvider)) {
                ResolutionResult unique = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").selection(Selection.UNIQUE).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.RESOLVED, unique.status()); check(unique.receipt().coverage().complete(), "unique with limit 1 complete");
                eq(Target.class.getDeclaredMethod("zero"), scope.exportRaw(unique.requireSingle()));
            }
            List<MemberDescriptor> picks = new ArrayList<>();
            for (Method method : Target.class.getDeclaredMethods()) if (method.getName().equals("pick")) picks.add(MemberDescriptor.from(method));
            eq(2, picks.size());
            Provider ambiguousProvider = new Provider("p", ""); ambiguousProvider.candidates = picks;
            try (CodeScope scope = providerScope(ambiguousProvider)) {
                ResolutionResult ambiguous = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.UNIQUE).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.AMBIGUOUS, ambiguous.status()); eq("multiple_matches", ambiguous.receipt().reason());
            }
            List<MemberDescriptor> reversed = new ArrayList<>(picks); Collections.reverse(reversed);
            Provider firstProvider = new Provider("p", ""); firstProvider.candidates = reversed;
            try (CodeScope scope = providerScope(firstProvider)) {
                ResolutionResult direct = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).build());
                ResolutionResult first = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.RESOLVED, first.status()); check(first.receipt().coverage().complete(), "first with limit 1 complete");
                eq(scope.exportRaw(direct.requireSingle()), scope.exportRaw(first.requireSingle()));
            }
            Provider partialFirstProvider = new Provider("p", ""); partialFirstProvider.candidates = picks; partialFirstProvider.complete = false;
            try (CodeScope scope = providerScope(partialFirstProvider)) {
                ResolutionResult partial = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").selection(Selection.FIRST).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.PARTIAL, partial.status()); eq("provider_partial", partial.receipt().reason());
                check(partial.members().size() <= 1, "incomplete FIRST honors resultLimit(1)");
            }
            Provider verifyFailFirstProvider = new Provider("p", ""); verifyFailFirstProvider.candidates = picks;
            try (CodeScope scope = providerScope(verifyFailFirstProvider)) {
                ResolutionResult partial = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).parameterCount(0).selection(Selection.FIRST).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.PARTIAL, partial.status()); eq("provider_coverage_not_proven", partial.receipt().reason());
                check(partial.members().size() <= 1, "unverified FIRST honors resultLimit(1)");
            }
            List<MemberDescriptor> threeMethods = new ArrayList<>();
            for (Method method : Target.class.getDeclaredMethods()) if (method.getParameterCount() <= 1 && threeMethods.size() < 2) threeMethods.add(MemberDescriptor.from(method));
            Provider verifyFailWithTwo = new Provider("p", ""); verifyFailWithTwo.candidates = threeMethods;
            try (CodeScope scope = providerScope(verifyFailWithTwo)) {
                ResolutionResult partial = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).selection(Selection.FIRST).resultLimit(1).provider("p").build());
                eq(ResolutionStatus.PARTIAL, partial.status()); eq("provider_coverage_not_proven", partial.receipt().reason());
                eq(1, partial.members().size());
            }
        });
        test("provider-missing-signature-degrades-safely", () -> {
            MemberDescriptor unavailable = MemberDescriptor.method("fixture.MissingSignatureFixture", "unavailable", "Lfixture/MissingType;", "Lfixture/MissingType;");
            MemberDescriptor missingMember = MemberDescriptor.method("fixture.MissingSignatureFixture", "missing", "Ljava/lang/String;");
            try (URLClassLoader loader = isolated(missing)) {
                for (Hierarchy hierarchy : new Hierarchy[]{Hierarchy.DECLARED, Hierarchy.JAVA_PUBLIC}) {
                    for (MemberDescriptor candidate : hierarchy == Hierarchy.DECLARED ? new MemberDescriptor[]{unavailable} : new MemberDescriptor[]{unavailable, missingMember}) {
                        Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(candidate);
                        try (CodeScope scope = CodeScope.open(loader)) {
                            scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                            QuerySpec query = QuerySpec.builder("fixture.MissingSignatureFixture", MemberKind.METHOD).hierarchy(hierarchy).provider("p").build();
                            ResolutionResult result = scope.resolve(query);
                            eq(ResolutionStatus.PARTIAL, result.status()); check(!result.receipt().coverage().complete(), "missing signature degrades to PARTIAL");
                            eq(0L, scope.diagnostics().get("cachedQueries")); eq(0, memberTables(scope));
                        }
                    }
                }
            }
        });
        test("exact-mismatch-budget-and-interrupt-contracts", () -> {
            ReflectionResolver fieldResolver = new ReflectionResolver(16);
            ReflectionResolver.Outcome fieldMismatch = fieldResolver.resolve(QuerySpec.exact(MemberDescriptor.field(Target.class.getName(), "number", "J")), LOADER, null, null);
            eq(ResolutionStatus.UNAVAILABLE, fieldMismatch.status); eq("field_type_mismatch", fieldMismatch.reason);
            check(fieldMismatch.coverage.inspected() > 0, "field mismatch inspected"); check(fieldResolver.candidateChecks() > 0, "field mismatch checks counted");

            QuerySpec impossibleBridge = exactWithBudget(Child.class, MemberDescriptor.method(Child.class.getName(), "covariant", "Ljava/lang/Integer;"), 1);
            ReflectionResolver budgetResolver = new ReflectionResolver(16);
            ReflectionResolver.Outcome budgeted = budgetResolver.resolve(impossibleBridge, LOADER, null, null);
            eq(ResolutionStatus.PARTIAL, budgeted.status); eq("candidate_budget", budgeted.reason);
            eq(1, budgeted.coverage.inspected()); check(budgetResolver.candidateChecks() > 0, "bridge budget checks counted");

            ReflectionResolver mismatchResolver = new ReflectionResolver(16);
            ReflectionResolver.Outcome methodMismatch = mismatchResolver.resolve(QuerySpec.exact(MemberDescriptor.method(Child.class.getName(), "covariant", "Ljava/lang/Integer;")), LOADER, null, null);
            eq(ResolutionStatus.UNAVAILABLE, methodMismatch.status); eq("method_return_mismatch", methodMismatch.reason);
            check(methodMismatch.coverage.inspected() > 0, "method mismatch inspected"); check(mismatchResolver.candidateChecks() > 0, "method mismatch checks counted");

            Method exactMethod = ReflectionResolver.class.getDeclaredMethod("exact", QuerySpec.class, Class.class, ClassLoader.class, boolean.class);
            exactMethod.setAccessible(true);
            ReflectionResolver interruptResolver = new ReflectionResolver(16);
            try {
                Thread.currentThread().interrupt();
                ReflectionResolver.Outcome outer = interruptResolver.resolve(QuerySpec.exact(descriptor("zero", "I")), LOADER, null, null);
                eq(ResolutionStatus.CANCELLED, outer.status); eq("interrupted", outer.reason);
                check(Thread.currentThread().isInterrupted(), "outer exact interrupt preserved");
                ReflectionResolver.Outcome inner = (ReflectionResolver.Outcome) exactMethod.invoke(interruptResolver, impossibleBridge, Child.class, LOADER, false);
                eq(ResolutionStatus.CANCELLED, inner.status); eq("interrupted", inner.reason);
                check(Thread.currentThread().isInterrupted(), "inner exact interrupt preserved");
            } finally { Thread.interrupted(); }
        });
        test("structural-and-provider-null-name-queries", () -> {
            List<MemberDescriptor> expected = new ArrayList<>();
            for (Method method : Target.class.getDeclaredMethods()) if (method.getParameterCount() == 0) expected.add(MemberDescriptor.from(method));
            Provider provider = new Provider("p", ""); provider.candidates = expected;
            try (CodeScope scope = providerScope(provider)) {
                QuerySpec directQuery = QuerySpec.builder(Target.class, MemberKind.METHOD).parameterCount(0).selection(Selection.ALL).build();
                QuerySpec providerQuery = QuerySpec.builder(Target.class, MemberKind.METHOD).parameterCount(0).selection(Selection.ALL).provider("p").build();
                eq(null, directQuery.name()); eq(null, providerQuery.name());
                ResolutionResult direct = scope.resolve(directQuery);
                ResolutionResult provided = scope.resolve(providerQuery);
                eq(ResolutionStatus.ALL_MATCHES, direct.status()); check(direct.receipt().coverage().complete(), "direct null-name complete");
                eq(ResolutionStatus.ALL_MATCHES, provided.status()); check(provided.receipt().coverage().complete(), "provider null-name complete");
                eq(direct.receipt().descriptors().size(), provided.receipt().descriptors().size());
                eq(new HashSet<>(direct.receipt().descriptors()), new HashSet<>(provided.receipt().descriptors()));
                eq(direct.members().size(), provided.members().size());
                Set<Member> directMembers = new HashSet<>(), providedMembers = new HashSet<>();
                for (ResolvedMember member : direct.members()) directMembers.add(scope.exportRaw(member));
                for (ResolvedMember member : provided.members()) providedMembers.add(scope.exportRaw(member));
                eq(directMembers, providedMembers);
            }
        });
        test("query-coordinator-cycle-depth-1-3-and-acyclic", () -> {
            QueryCoordinator<String, Integer> depth1 = new QueryCoordinator<>(4);
            try {
                IllegalStateException caught = expect(IllegalStateException.class, () -> depth1.execute("k1", () -> {
                    try { return depth1.execute("k1", () -> 2, 1000); }
                    catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
                }, 1000));
                eq("recursive or cyclic query", caught.getMessage());
            } finally { depth1.close(); }

            QueryCoordinator<String, Integer> depth3 = new QueryCoordinator<>(8);
            CountDownLatch k1Owned = new CountDownLatch(1), k2Owned = new CountDownLatch(1), k3Owned = new CountDownLatch(1);
            AtomicReference<Throwable> t1Fail = new AtomicReference<>(), t2Fail = new AtomicReference<>(), t3Fail = new AtomicReference<>();
            AtomicInteger r1 = new AtomicInteger(), r2 = new AtomicInteger(), r3 = new AtomicInteger();
            Thread[] threads = new Thread[3];
            threads[0] = new Thread(() -> {
                try {
                    r1.set(depth3.execute("k1", () -> {
                        k1Owned.countDown();
                        blockingAwait(k2Owned); blockingAwait(k3Owned);
                        awaitCoordinatorWait(depth3, threads[1], threads[2]);
                        awaitCoordinatorWait(depth3, threads[2], threads[0]);
                        try {
                            depth3.execute("k2", () -> 99, 1000);
                            throw new AssertionError("expected depth-3 cycle");
                        } catch (IllegalStateException expected) {
                            eq("recursive or cyclic query", expected.getMessage());
                        } catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
                        return 100;
                    }, 5000));
                } catch (Throwable failure) { t1Fail.set(failure); }
            });
            threads[1] = new Thread(() -> {
                try {
                    await(k1Owned);
                    r2.set(depth3.execute("k2", () -> {
                        k2Owned.countDown(); blockingAwait(k3Owned);
                        try { return depth3.execute("k3", () -> 98, 5000); }
                        catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
                    }, 5000));
                } catch (Throwable failure) { t2Fail.set(failure); }
            });
            threads[2] = new Thread(() -> {
                try {
                    await(k2Owned);
                    r3.set(depth3.execute("k3", () -> {
                        k3Owned.countDown();
                        try { return depth3.execute("k1", () -> 97, 5000); }
                        catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
                    }, 5000));
                } catch (Throwable failure) { t3Fail.set(failure); }
            });
            try {
                for (Thread t : threads) { t.setDaemon(true); t.start(); }
                for (Thread t : threads) { t.join(5000); check(!t.isAlive(), "cycle thread finished"); }
                eq(null, t1Fail.get()); eq(null, t2Fail.get()); eq(null, t3Fail.get());
                eq(100, r1.get()); eq(100, r2.get()); eq(100, r3.get());
            } finally { depth3.close(); for (Thread t : threads) { t.interrupt(); t.join(2000); } }

            QueryCoordinator<String, Integer> acyclic = new QueryCoordinator<>(8);
            CountDownLatch aOwned = new CountDownLatch(1), bOwned = new CountDownLatch(1), release = new CountDownLatch(1);
            AtomicReference<Throwable> af1 = new AtomicReference<>(), af2 = new AtomicReference<>(), af3 = new AtomicReference<>();
            AtomicInteger ar1 = new AtomicInteger(), ar2 = new AtomicInteger(), ar3 = new AtomicInteger();
            Thread w1 = new Thread(() -> {
                try { ar1.set(acyclic.execute("a", () -> { aOwned.countDown(); blockingAwait(release); return 42; }, 5000)); }
                catch (Throwable failure) { af1.set(failure); }
            });
            Thread w2 = new Thread(() -> {
                try {
                    await(aOwned);
                    ar2.set(acyclic.execute("b", () -> {
                        bOwned.countDown();
                        try { return acyclic.execute("a", () -> 0, 5000); }
                        catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
                    }, 5000));
                } catch (Throwable failure) { af2.set(failure); }
            });
            Thread w3 = new Thread(() -> {
                try { await(bOwned); ar3.set(acyclic.execute("b", () -> 0, 5000)); }
                catch (Throwable failure) { af3.set(failure); }
            });
            try {
                for (Thread t : new Thread[]{w1, w2, w3}) { t.setDaemon(true); t.start(); }
                awaitCoordinatorWait(acyclic, w2, w1);
                awaitCoordinatorWait(acyclic, w3, w2);
                release.countDown();
                for (Thread t : new Thread[]{w1, w2, w3}) { t.join(5000); check(!t.isAlive(), "acyclic waiter finished"); }
                eq(null, af1.get()); eq(null, af2.get()); eq(null, af3.get());
                eq(42, ar1.get()); eq(42, ar2.get()); eq(42, ar3.get());
            } finally { release.countDown(); acyclic.close(); for (Thread t : new Thread[]{w1, w2, w3}) { t.interrupt(); t.join(2000); } }
        });
    }
    public static final class PrimitiveHolder {
        public boolean z;
        public byte b;
        public char c;
        public short s;
        public int i;
        public long j;
        public float f;
        public double d;
        private final String secretFinal = "ok";
        public ArrayList<String> listField = new ArrayList<>();
        public PrimitiveHolder() { }
        public PrimitiveHolder(int i) { this.i = i; }
        public String echo1(String a) { return a == null ? "null-arg" : a; }
        public String echo2(String a, int n) { return a + ":" + n; }
        public static String greetStatic(String who) { return "hi:" + who; }
        public ArrayList<String> getList() { return listField; }
    }
    public interface ReturnI1 { String pickFirst(); }
    public interface ReturnI2 { CharSequence pickFirst(); }
    public interface ReturnSub extends ReturnI2, ReturnI1 { }
    private static void v123Contracts() {
        test("direct-structural-fast-path-bypasses-member-tables", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                // exactMethod, exactField, exactConstructor, FIRST+name+params, and missing QuerySpec.method all bypass table enumeration.
                ResolutionResult m = scope.resolve(QuerySpec.exactMethod(Target.class, "four", int.class, int.class, int.class, int.class, int.class));
                eq(ResolutionStatus.RESOLVED, m.status()); eq(0, memberTables(scope)); eq(0L, scope.diagnostics().get("schemas"));
                ResolutionResult f = scope.resolve(QuerySpec.exactField(Target.class, "number", int.class));
                eq(ResolutionStatus.RESOLVED, f.status()); eq(0, memberTables(scope));
                ResolutionResult c = scope.resolve(QuerySpec.exactConstructor(Target.class, int.class));
                eq(ResolutionStatus.RESOLVED, c.status()); eq(0, memberTables(scope));
                ResolutionResult first = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").parameters(int.class).selection(Selection.FIRST).build());
                eq(ResolutionStatus.RESOLVED, first.status()); eq(0, memberTables(scope));
                ResolutionResult missingMethod = scope.resolve(QuerySpec.method(Target.class, "doesNotExist", String.class));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, missingMethod.status()); check(missingMethod.receipt().coverage().complete(), "missing direct method complete"); eq(0, memberTables(scope));
                ResolutionResult missingField = scope.resolve(QuerySpec.exactField(Target.class, "doesNotExist", int.class));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, missingField.status()); eq(0, memberTables(scope));
                ResolutionResult missingCtor = scope.resolve(QuerySpec.exactConstructor(Target.class, String.class, String.class));
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, missingCtor.status()); eq(0, memberTables(scope));
                ResolutionResult pubFirst = scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("one").parameters(int.class).hierarchy(Hierarchy.JAVA_PUBLIC).selection(Selection.FIRST).build());
                eq(ResolutionStatus.RESOLVED, pubFirst.status()); eq(0, memberTables(scope));
                ResolutionResult superFirst = scope.resolve(QuerySpec.builder(Child.class, MemberKind.FIELD).name("shadow").hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).build());
                eq(ResolutionStatus.RESOLVED, superFirst.status()); eq(0, memberTables(scope));
                // Covariant bridge exactMethod falls back cleanly and finds both return types accurately.
                ResolutionResult bridge = scope.resolve(QuerySpec.exactMethod(Child.class, "covariant", Object.class));
                eq(ResolutionStatus.RESOLVED, bridge.status()); eq(Object.class, ((Method) scope.exportRaw(bridge.requireSingle())).getReturnType());
                ResolutionResult real = scope.resolve(QuerySpec.exactMethod(Child.class, "covariant", String.class));
                eq(ResolutionStatus.RESOLVED, real.status()); eq(String.class, ((Method) scope.exportRaw(real.requireSingle())).getReturnType());
                expect(IllegalArgumentException.class, () -> QuerySpec.exactField(Target.class, "number", void.class));
                expect(NullPointerException.class, () -> QuerySpec.exactField(Target.class, "number", null));
            }
        });
        test("modifier-and-assignable-filters-structural-direct-and-provider", () -> {
            expect(IllegalArgumentException.class, () -> QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD)
                    .requiredModifiers(Modifier.PRIVATE).forbiddenModifiers(Modifier.PRIVATE).build());
            expect(NullPointerException.class, () -> QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD).returnAssignableTo(null));
            QuerySpec privFinal = QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD)
                    .requiredModifiers(Modifier.PRIVATE | Modifier.FINAL).forbiddenModifiers(Modifier.STATIC).build();
            check(privFinal.summary().contains(":req="), "non-default modifier summary");
            check(!privFinal.portable(), "runtime Class owner query is not portable");
            QuerySpec portableMod = QuerySpec.builder(PrimitiveHolder.class.getName(), MemberKind.FIELD).requiredModifiers(Modifier.PRIVATE).build();
            check(portableMod.portable(), "portable string query with modifiers");
            QuerySpec listField = QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD).returnAssignableTo(List.class).build();
            check(!listField.portable(), "returnAssignableTo makes query non-portable");
            QuerySpec listMethod = QuerySpec.builder(PrimitiveHolder.class, MemberKind.METHOD).returnAssignableTo(Collection.class).build();
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS)) {
                FieldPlan secret = scope.bindField(privFinal);
                eq("secretFinal", secret.descriptor().name());
                eq("ok", secret.get(new PrimitiveHolder()));
                FieldPlan listPlan = scope.bindField(listField);
                eq("listField", listPlan.descriptor().name());
                MethodPlan methodPlan = scope.bindMethod(listMethod);
                eq("getList", methodPlan.descriptor().name());
                // Direct fast-path respects required/forbidden modifiers.
                ResolutionResult directMismatch = scope.resolve(QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD)
                        .name("secretFinal").returns(String.class).requiredModifiers(Modifier.PUBLIC).build());
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, directMismatch.status());
                // Distinct equals/hashCode for modifier and assignable filters.
                QuerySpec base = QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD).build();
                check(!base.equals(privFinal) && !base.equals(listField), "filters participate in equals");
            }
            Provider p = new Provider("p", "");
            p.candidates = Collections.singletonList(MemberDescriptor.field(PrimitiveHolder.class.getName(), "listField", "Ljava/util/ArrayList;"));
            try (CodeScope scope = providerScope(p)) {
                QuerySpec pq = QuerySpec.builder(PrimitiveHolder.class, MemberKind.FIELD)
                        .requiredModifiers(Modifier.PUBLIC).returnAssignableTo(List.class).provider("p").build();
                ResolutionResult r = scope.resolve(pq);
                eq(ResolutionStatus.RESOLVED, r.status()); check(r.receipt().coverage().complete(), "provider verifier checks modifiers and assignability");
            }
        });
        test("scope-options-negative-cache-raw-cache-and-configurable-timeout", () -> {
            CodeScope.Options defaults = CodeScope.Options.defaults();
            eq(AccessPolicy.PRESERVE_JAVA_ACCESS, defaults.accessPolicy());
            eq(4096, defaults.capacity()); eq(2000L, defaults.singleFlightTimeoutMillis());
            check(!defaults.negativeCache() && !defaults.rawCache(), "defaults false");
            for (int capacity : new int[]{1, 1_000_000}) {
                eq(capacity, defaults.withCapacity(capacity).capacity());
                try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, capacity)) {
                    eq(CodeScope.State.OPEN, scope.state());
                }
            }
            for (int capacity : new int[]{Integer.MIN_VALUE, -1, 0, 1_000_001, Integer.MAX_VALUE}) {
                expect(IllegalArgumentException.class, () -> defaults.withCapacity(capacity));
                expect(IllegalArgumentException.class, () -> CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, capacity));
            }
            for (long millis : new long[]{1L, 600_000L}) {
                CodeScope.Options boundary = defaults.withSingleFlightTimeoutMillis(millis);
                eq(millis, boundary.singleFlightTimeoutMillis());
                try (CodeScope scope = CodeScope.openWithOptions(LOADER, boundary)) {
                    eq(CodeScope.State.OPEN, scope.state());
                }
            }
            for (long millis : new long[]{Long.MIN_VALUE, -1L, 0L, 600_001L, 4_294_967_297L, Long.MAX_VALUE}) {
                expect(IllegalArgumentException.class, () -> defaults.withSingleFlightTimeoutMillis(millis));
            }
            expect(NullPointerException.class, () -> defaults.withAccessPolicy(null));
            expect(NullPointerException.class, () -> CodeScope.open(LOADER, null, 1));
            expect(IllegalArgumentException.class, () -> CodeScope.open(LOADER, null, 0));
            expect(NullPointerException.class, () -> CodeScope.openWithOptions(LOADER, null));
            eq(4096, defaults.capacity()); eq(2000L, defaults.singleFlightTimeoutMillis());

            CodeScope.Options opts = defaults.withNegativeCache(true).withRawCache(true).withSingleFlightTimeoutMillis(150);
            try (CodeScope scope = CodeScope.openWithOptions(LOADER, opts)) {
                QuerySpec miss = QuerySpec.exactMethod(Target.class, "noSuchMethod", void.class);
                ResolutionResult first = scope.resolve(miss);
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, first.status());
                long lookupsAfterFirst = scope.diagnostics().get("lookups");
                ResolutionResult second = scope.resolve(miss);
                check(first == second, "negative cache hit returns same result");
                eq(lookupsAfterFirst, scope.diagnostics().get("lookups"));
                eq(1L, scope.diagnostics().get("cacheHits"));

                QuerySpec exactMiss = QuerySpec.exact(MemberDescriptor.method(Target.class.getName(), "noSuchExact", "V"));
                ResolutionResult em1 = scope.resolve(exactMiss);
                eq(ResolutionStatus.UNAVAILABLE, em1.status());
                long lookupsBeforeEm2 = scope.diagnostics().get("lookups");
                check(scope.resolve(exactMiss) == em1, "exact UNAVAILABLE cached when negativeCache enabled");
                eq(lookupsBeforeEm2, scope.diagnostics().get("lookups"));

                // rawCache caches prepared resolveRaw results without creating bindings.
                QuerySpec rawQuery = QuerySpec.exactMethod(Target.class, "zero", int.class);
                RawResolution r1 = scope.resolveRaw(rawQuery);
                eq(ResolutionStatus.RESOLVED, r1.status()); eq(0L, scope.diagnostics().get("bindings"));
                long lookupsBeforeR2 = scope.diagnostics().get("lookups");
                RawResolution r2 = scope.resolveRaw(rawQuery);
                check(r1 == r2, "rawCache hit returns same RawResolution");
                eq(lookupsBeforeR2, scope.diagnostics().get("lookups"));

                scope.advanceCodeEpoch("clear caches");
                eq(0L, scope.diagnostics().get("cachedQueries"));
                check(scope.resolve(miss) != first, "epoch cleared negative cache");
                check(scope.resolveRaw(rawQuery) != r1, "epoch cleared raw cache");
            }
            // Configurable singleFlightTimeoutMillis actually applies (80ms instead of 2000ms).
            CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
            CandidateProvider slow = new CandidateProvider() {
                @Override public ProviderDescriptor descriptor() { return new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList()); }
                @Override public CandidateBatch discover(CandidateRequest req) throws Exception {
                    entered.countDown(); awaitProviderRelease(release);
                    return new CandidateBatch(Collections.singletonList(CoreContractTest.descriptor("zero", "I")), req.codeFingerprint(), "slow", true);
                }
                @Override public void close() { }
            };
            try (CodeScope scope = CodeScope.openWithOptions(LOADER, defaults.withSingleFlightTimeoutMillis(80))) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(slow)), IDENTITY);
                QuerySpec q = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").provider("p").build();
                try (Workers workers = new Workers(3000, release)) {
                    workers.start(() -> eq(ResolutionStatus.RESOLVED, scope.resolve(q).status()));
                    workers.awaitStart(entered);
                    long startNanos = System.nanoTime();
                    ResolutionResult timedOut = scope.resolve(q);
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                    eq(ResolutionStatus.PARTIAL, timedOut.status()); eq("single_flight_timeout", timedOut.receipt().reason());
                    check(elapsedMs < 1500, "custom timeout fired well before 2000ms default: " + elapsedMs + "ms");
                }
                eq(0L, scope.diagnostics().get("inFlight"));
            }
        });
        test("multi-slot-recent-table-serves-alternating-queries-and-preserves-lru-and-close", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 16)) {
                List<QuerySpec> queries = new ArrayList<>();
                List<ResolutionResult> results = new ArrayList<>();
                for (int i = 0; i < 6; i++) {
                    QuerySpec q = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").candidateBudget(100 + i).build();
                    queries.add(q);
                    results.add(scope.resolve(q));
                }
                // Warm into recentTable via lock hits.
                for (int i = 0; i < queries.size(); i++) check(scope.resolve(queries.get(i)) == results.get(i), "warm " + i);
                Field rtField = field(CodeScope.class, "recentTable");
                check(rtField.get(scope) != null, "recentTable allocated on alternating hits");
                long hitsBefore = scope.diagnostics().get("cacheHits");
                for (int round = 0; round < 10; round++) {
                    for (int i = 0; i < queries.size(); i++) check(scope.resolve(queries.get(i)) == results.get(i), "hot " + i);
                }
                eq(hitsBefore + 60L, scope.diagnostics().get("cacheHits"));
                // Fill cache to capacity (16) and trigger eviction; recentTable clears cleanly and replays touched LRU.
                for (int i = 6; i < 18; i++) {
                    scope.resolve(QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").candidateBudget(100 + i).build());
                }
                eq(null, rtField.get(scope)); eq(16L, scope.diagnostics().get("cachedQueries"));
                scope.advanceCodeEpoch("rt"); eq(null, rtField.get(scope));
                // Re-populate recentTable, then verify advanceCodeEpoch clears it and issues new-epoch tokens.
                QuerySpec qa = QuerySpec.method(Target.class, "zero"), qb = QuerySpec.method(Target.class, "one", int.class);
                scope.resolve(qa); scope.resolve(qb); scope.resolve(qa); scope.resolve(qb);
                check(rtField.get(scope) != null, "recentTable repopulated before epoch");
                scope.advanceCodeEpoch("rt-populated");
                eq(null, rtField.get(scope));
                eq(2L, scope.resolve(qa).members().get(0).codeEpoch());
                // Re-populate again and verify close clears recentTable.
                scope.resolve(qb); scope.resolve(qa); scope.resolve(qb);
                check(rtField.get(scope) != null, "recentTable repopulated before close");
                scope.close();
                eq(null, rtField.get(scope));
                eq(ResolutionStatus.STALE, scope.resolve(qa).status());
                eq(ResolutionStatus.STALE, scope.resolve(qb).status());
            }
        });
        test("multi-slot-recent-table-keeps-colliding-queries", () -> {
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 64)) {
                List<QuerySpec> queries = new ArrayList<>();
                for (int budget = 100; queries.size() < 4; budget++) {
                    QuerySpec q = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").candidateBudget(budget).build();
                    if (((q.hashCode() ^ (q.hashCode() >>> 16)) & 7) == 7) queries.add(q);
                }
                List<ResolutionResult> results = new ArrayList<>();
                for (QuerySpec q : queries) results.add(scope.resolve(q));
                for (int i = 0; i < 4; i++) check(scope.resolve(queries.get(i)) == results.get(i), "warm " + i);
                Field rtField = field(CodeScope.class, "recentTable");
                Object table = rtField.get(scope);
                check(table != null, "recentTable allocated");
                for (int round = 0; round < 10; round++) {
                    for (int i = 0; i < 4; i++) check(scope.resolve(queries.get(i)) == results.get(i), "colliding " + i);
                }
                check(rtField.get(scope) == table, "colliding queries do not replace each other");
                // More queries than slots: overwritten entries fall back to the locked cache with the same results.
                for (int i = 0; i < 8; i++) {
                    QuerySpec q = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").candidateBudget(10000 + i).build();
                    queries.add(q); results.add(scope.resolve(q));
                }
                long hits = scope.diagnostics().get("cacheHits");
                for (int round = 0; round < 5; round++) {
                    for (int i = 0; i < 12; i++) check(scope.resolve(queries.get(i)) == results.get(i), "overfull " + i);
                }
                eq(hits + 60L, scope.diagnostics().get("cacheHits"));
            }
        });
        test("loaded-type-cache-evicts-lru-instead-of-freezing", () -> {
            try (CodeScope small = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec q1 = QuerySpec.exact(MemberDescriptor.method(Target.class.getName(), "zero", "I"));
                QuerySpec q2 = QuerySpec.exact(MemberDescriptor.method(Child.class.getName(), "covariant", "Ljava/lang/String;"));
                QuerySpec q3 = QuerySpec.exact(MemberDescriptor.method(ArityFixture.class.getName(), "choose", "I"));
                QuerySpec q4 = QuerySpec.exact(MemberDescriptor.method(PrimitiveHolder.class.getName(), "echo1", "Ljava/lang/String;", "Ljava/lang/String;"));
                // First lookup is uncached; subsequent lookups populate and evict via LRU bounded by 2.
                small.resolveRaw(q1); small.resolveRaw(q2); small.resolveRaw(q3); small.resolveRaw(q4);
                Map<?, ?> loaded = loadedTypes(small);
                int entries = 0; for (Object names : loaded.values()) entries += ((Map<?, ?>) names).size();
                eq(2, entries);
                // The most recently resolved owner (PrimitiveHolder) must be retained instead of frozen at old entries!
                Map<?, ?> loaderMap = (Map<?, ?>) loaded.get(LOADER);
                check(loaderMap != null && loaderMap.containsKey(PrimitiveHolder.class.getName()), "most recent type retained by LRU: " + loaderMap);
            }
        });
        test("plan-ergonomic-arity-and-zero-boxing-primitive-field-accessors", () -> {
            try (CodeScope scope = CodeScope.open(LOADER)) {
                ConstructorPlan ctor0 = scope.bindConstructor(QuerySpec.exactConstructor(PrimitiveHolder.class));
                ConstructorPlan ctor1 = scope.bindConstructor(QuerySpec.exactConstructor(PrimitiveHolder.class, int.class));
                PrimitiveHolder h0 = (PrimitiveHolder) ctor0.create0(); eq(0, h0.i);
                PrimitiveHolder h1 = (PrimitiveHolder) ctor1.create1(77); eq(77, h1.i);

                MethodPlan m0 = scope.bindMethod(QuerySpec.exactMethod(Target.class, "zero", int.class));
                eq(0, m0.call0(new Target()));
                MethodPlan m1 = scope.bindMethod(QuerySpec.exactMethod(PrimitiveHolder.class, "echo1", String.class, String.class));
                eq("null-arg", m1.call1(h0, null));
                eq("abc", m1.call1(h0, "abc"));
                MethodPlan m2 = scope.bindMethod(QuerySpec.exactMethod(PrimitiveHolder.class, "echo2", String.class, String.class, int.class));
                eq("k:5", m2.call2(h0, "k", 5));
                MethodPlan ms = scope.bindMethod(QuerySpec.exactMethod(PrimitiveHolder.class, "greetStatic", String.class, String.class));
                eq("hi:world", ms.callStatic("world"));

                FieldPlan fz = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "z", boolean.class));
                FieldPlan fb = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "b", byte.class));
                FieldPlan fc = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "c", char.class));
                FieldPlan fs = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "s", short.class));
                FieldPlan fi = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "i", int.class));
                FieldPlan fj = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "j", long.class));
                FieldPlan ff = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "f", float.class));
                FieldPlan fd = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "d", double.class));
                fz.setBoolean(h0, true); eq(true, fz.getBoolean(h0));
                fb.setByte(h0, (byte) 12); eq((byte) 12, fb.getByte(h0));
                fc.setChar(h0, 'Z'); eq('Z', fc.getChar(h0));
                fs.setShort(h0, (short) 321); eq((short) 321, fs.getShort(h0));
                fi.setInt(h0, 123456); eq(123456, fi.getInt(h0));
                fj.setLong(h0, 9876543210L); eq(9876543210L, fj.getLong(h0));
                ff.setFloat(h0, 1.5f); eq(1.5f, ff.getFloat(h0));
                fd.setDouble(h0, 2.25d); eq(2.25d, fd.getDouble(h0));

                Object wrong = new Object();
                expect(IllegalArgumentException.class, () -> fb.getByte(wrong));
                expect(IllegalArgumentException.class, () -> fb.setByte(wrong, (byte) 1));
                expect(IllegalArgumentException.class, () -> fc.getChar(wrong));
                expect(IllegalArgumentException.class, () -> fc.setChar(wrong, 'x'));
                expect(IllegalArgumentException.class, () -> fs.getShort(wrong));
                expect(IllegalArgumentException.class, () -> fs.setShort(wrong, (short) 1));
                expect(IllegalArgumentException.class, () -> fj.getLong(wrong));
                expect(IllegalArgumentException.class, () -> fj.setLong(wrong, 1L));
                expect(IllegalArgumentException.class, () -> ff.getFloat(wrong));
                expect(IllegalArgumentException.class, () -> ff.setFloat(wrong, 1f));
                expect(NullPointerException.class, () -> fb.getByte(null));
                expect(NullPointerException.class, () -> ff.setFloat(null, 1f));
                // Preserve reflection's widening conversions and reject narrowing without changing the field.
                eq((short) 12, fb.getShort(h0));
                eq(90L, fc.getLong(h0));
                eq(321.0f, fs.getFloat(h0));
                eq(123456L, fi.getLong(h0));
                eq(1.5d, ff.getDouble(h0));
                fs.setByte(h0, (byte) -7); eq((short) -7, fs.getShort(h0));
                fj.setShort(h0, (short) 42); eq(42L, fj.getLong(h0));
                ff.setInt(h0, 17); eq(17f, ff.getFloat(h0));
                fd.setFloat(h0, 2.5f); eq(2.5d, fd.getDouble(h0));
                expect(IllegalArgumentException.class, () -> fi.getByte(h0));
                expect(IllegalArgumentException.class, () -> fc.getShort(h0));
                expect(IllegalArgumentException.class, () -> ff.getLong(h0));
                expect(IllegalArgumentException.class, () -> fz.getInt(h0));
                expect(IllegalArgumentException.class, () -> fb.setInt(h0, 1));
                expect(IllegalArgumentException.class, () -> fs.setChar(h0, 'A'));
                expect(IllegalArgumentException.class, () -> fi.setLong(h0, 1L));
                expect(IllegalArgumentException.class, () -> ff.setDouble(h0, 1d));
                expect(IllegalArgumentException.class, () -> fz.setByte(h0, (byte) 1));
                eq((byte) 12, fb.getByte(h0)); eq((short) -7, fs.getShort(h0));
                eq(123456, fi.getInt(h0)); eq(17f, ff.getFloat(h0)); eq(true, fz.getBoolean(h0));
                for (FieldPlan field : new FieldPlan[]{fz, fb, fc, fs, fi, fj, ff, fd}) {
                    Object previous = field.get(h0);
                    expect(IllegalArgumentException.class, () -> field.set(h0, "wrong"));
                    expect(IllegalArgumentException.class, () -> field.set(h0, null));
                    eq(previous, field.get(h0));
                }
                FieldPlan privateField = scope.bindField(QuerySpec.exactField(PrimitiveHolder.class, "secretFinal", String.class));
                expect(IllegalAccessException.class, () -> privateField.get(h0));
                eq(0L, scope.diagnostics().get("inFlight"));

                scope.close();
                expect(StalePlanException.class, () -> fz.getBoolean(h0)); expect(StalePlanException.class, () -> fz.setBoolean(h0, false));
                expect(StalePlanException.class, () -> fb.getByte(h0)); expect(StalePlanException.class, () -> fb.setByte(h0, (byte) 0));
                expect(StalePlanException.class, () -> fc.getChar(h0)); expect(StalePlanException.class, () -> fc.setChar(h0, 'a'));
                expect(StalePlanException.class, () -> fs.getShort(h0)); expect(StalePlanException.class, () -> fs.setShort(h0, (short) 0));
                expect(StalePlanException.class, () -> fi.getInt(h0)); expect(StalePlanException.class, () -> fi.setInt(h0, 1));
                expect(StalePlanException.class, () -> fj.getLong(h0)); expect(StalePlanException.class, () -> fj.setLong(h0, 1L));
                expect(StalePlanException.class, () -> ff.getFloat(h0)); expect(StalePlanException.class, () -> ff.setFloat(h0, 1f));
                expect(StalePlanException.class, () -> fd.getDouble(h0)); expect(StalePlanException.class, () -> fd.setDouble(h0, 1d));
                expect(StalePlanException.class, () -> m0.call0(new Target()));
                expect(StalePlanException.class, () -> ctor0.create0());
            }
            try (CodeScope epochScope = CodeScope.open(LOADER)) {
                PrimitiveHolder holder = new PrimitiveHolder();
                QuerySpec byteField = QuerySpec.exactField(PrimitiveHolder.class, "b", byte.class);
                FieldPlan previous = epochScope.bindField(byteField);
                previous.setByte(holder, (byte) 7);
                epochScope.advanceCodeEpoch("typed field invalidation");
                expect(StalePlanException.class, () -> previous.getByte(holder));
                expect(StalePlanException.class, () -> previous.setByte(holder, (byte) 9));
                FieldPlan current = epochScope.bindField(byteField);
                eq((byte) 7, current.getByte(holder));
                current.setByte(holder, (byte) 11);
                eq((byte) 11, current.getByte(holder));
                expect(StalePlanException.class, () -> previous.getByte(holder));
                eq(0L, epochScope.diagnostics().get("inFlight"));
            }
            try (CodeScope wrongKindScope = CodeScope.open(LOADER)) {
                ResolvedMember methodToken = wrongKindScope.resolve(QuerySpec.exactMethod(Target.class, "zero", int.class)).requireSingle();
                ResolvedMember constructorToken = wrongKindScope.resolve(QuerySpec.constructor(Target.class, int.class)).requireSingle();
                Target receiver = new Target();
                for (ResolvedMember token : new ResolvedMember[]{methodToken, constructorToken}) {
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getBooleanField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setBooleanField(token, receiver, true));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getByteField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setByteField(token, receiver, (byte) 1));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getCharField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setCharField(token, receiver, 'A'));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getShortField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setShortField(token, receiver, (short) 1));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getIntField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setIntField(token, receiver, 1));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getLongField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setLongField(token, receiver, 1L));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getFloatField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setFloatField(token, receiver, 1.0f));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.getDoubleField(token, receiver));
                    expect(IllegalArgumentException.class, () -> wrongKindScope.setDoubleField(token, receiver, 1.0));
                }
            }
        });
        test("v123-review-hardening-contracts", () -> {
            // 1. FIELD directStructural respects non-empty parameterClasses().
            try (CodeScope scope = CodeScope.open(LOADER)) {
                QuerySpec fieldWithParams = QuerySpec.builder(Target.class, MemberKind.FIELD)
                        .name("number").returns(int.class).parameters(int.class).parameterCount(0).build();
                eq(ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, scope.resolve(fieldWithParams).status());
                // Multi-interface FIRST returns a valid matching method with complete == false.
                ResolutionResult ifaceFirst = scope.resolve(QuerySpec.builder(ReturnSub.class, MemberKind.METHOD)
                        .name("pickFirst").parameters().hierarchy(Hierarchy.JAVA_PUBLIC).selection(Selection.FIRST).build());
                eq(ResolutionStatus.RESOLVED, ifaceFirst.status());
                check(!ifaceFirst.receipt().coverage().complete(), "FIRST coverage stays incomplete");
            }
            // 2. QuerySpec staticOnly vs Modifier.STATIC conflict and null varargs/return guards.
            expect(IllegalArgumentException.class, () -> QuerySpec.builder(Target.class, MemberKind.METHOD)
                    .staticOnly(true).forbiddenModifiers(Modifier.STATIC).build());
            expect(IllegalArgumentException.class, () -> QuerySpec.builder(Target.class, MemberKind.METHOD)
                    .staticOnly(false).requiredModifiers(Modifier.STATIC).build());
            expect(NullPointerException.class, () -> QuerySpec.exactMethod(Target.class, "zero", int.class, (Class<?>[]) null));
            expect(NullPointerException.class, () -> QuerySpec.builder(Target.class, MemberKind.METHOD).returns(null));

            // 3. negativeCache never caches PARTIAL, CANCELLED, AMBIGUOUS, or STALE; rawCache respects interruption.
            CodeScope.Options opts = CodeScope.Options.defaults().withNegativeCache(true).withRawCache(true);
            try (CodeScope scope = CodeScope.openWithOptions(LOADER, opts)) {
                QuerySpec partialQ = QuerySpec.builder(Target.class, MemberKind.METHOD).name("missing").candidateBudget(1).build();
                ResolutionResult p1 = scope.resolve(partialQ), p2 = scope.resolve(partialQ);
                eq(ResolutionStatus.PARTIAL, p1.status()); check(p1 != p2, "PARTIAL not cached");
                QuerySpec ambigQ = QuerySpec.builder(Target.class, MemberKind.METHOD).name("pick").build();
                ResolutionResult a1 = scope.resolve(ambigQ), a2 = scope.resolve(ambigQ);
                eq(ResolutionStatus.AMBIGUOUS, a1.status()); check(a1 != a2, "AMBIGUOUS not cached");
                QuerySpec rawQ = QuerySpec.exactMethod(Target.class, "zero", int.class);
                RawResolution cachedRaw = scope.resolveRaw(rawQ);
                eq(ResolutionStatus.RESOLVED, cachedRaw.status());
                try {
                    Thread.currentThread().interrupt();
                    eq(ResolutionStatus.CANCELLED, scope.resolveRaw(rawQ).status());
                    check(Thread.currentThread().isInterrupted(), "rawCache hit checks interrupt");
                } finally { Thread.interrupted(); }
            }
            // 4. resolveRaw hitting token cache preserves recent's LRU tail invariant.
            try (CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 2)) {
                QuerySpec qa = QuerySpec.method(Target.class, "zero"), qb = QuerySpec.method(Target.class, "one", int.class);
                scope.resolve(qa); scope.resolve(qb);
                scope.resolve(qb); // recent points to qb
                scope.resolveRaw(qa); // moves qa to LRU tail in cache -> must clear stale recent!
                Field recentField = field(CodeScope.class, "recent");
                eq(null, recentField.get(scope));
            }
            // 5. recentTable concurrent close race (CoW safe, zero stale hits after close returns).
            for (int round = 0; round < 40; round++) {
                CodeScope scope = CodeScope.open(LOADER, AccessPolicy.PRESERVE_JAVA_ACCESS, 32);
                QuerySpec q1 = QuerySpec.exactMethod(Target.class, "zero", int.class);
                QuerySpec q2 = QuerySpec.exactMethod(Target.class, "one", int.class, int.class);
                ResolutionResult r1 = scope.resolve(q1), r2 = scope.resolve(q2);
                scope.resolve(q1); scope.resolve(q2);
                AtomicBoolean closed = new AtomicBoolean(); AtomicInteger violations = new AtomicInteger();
                CountDownLatch started = new CountDownLatch(4);
                try (Workers workers = new Workers(3000, null); scope) {
                    for (int w = 0; w < 4; w++) {
                        final int id = w;
                        workers.start(() -> {
                            boolean first = true;
                            try {
                                for (int step = 0; step < 50000; step++) {
                                    boolean late = closed.get();
                                    QuerySpec q = ((step + id) & 1) == 0 ? q1 : q2;
                                    ResolutionResult res = scope.resolve(q);
                                    if (res == r1 || res == r2) { if (late) violations.incrementAndGet(); }
                                    else if (res.status() == ResolutionStatus.STALE) return;
                                    else violations.incrementAndGet();
                                    if (first) { first = false; started.countDown(); }
                                }
                            } finally { if (first) started.countDown(); }
                        });
                    }
                    workers.awaitStart(started); scope.close(); closed.set(true);
                }
                eq(0, violations.get()); eq(CodeScope.State.CLOSED, scope.state()); eq(0L, scope.diagnostics().get("inFlight"));
            }
            // 6. Deterministic guard against increment-then-check on closed admission cells (no rejected-caller drain).
            CountDownLatch inFlight = new CountDownLatch(1), finishInFlight = new CountDownLatch(1);
            AtomicInteger providerCloses = new AtomicInteger();
            CandidateProvider blockingProvider = new CandidateProvider() {
                @Override public ProviderDescriptor descriptor() { return new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList()); }
                @Override public CandidateBatch discover(CandidateRequest req) throws Exception {
                    inFlight.countDown(); awaitProviderRelease(finishInFlight);
                    return new CandidateBatch(Collections.singletonList(CoreContractTest.descriptor("zero", "I")), req.codeFingerprint(), "block", true);
                }
                @Override public void close() { providerCloses.incrementAndGet(); }
            };
            CodeScope draining = CodeScope.open(LOADER);
            draining.installProviders(ProviderRegistry.create(Collections.singletonList(blockingProvider)), IDENTITY);
            inflate(draining);
            try (draining; Workers workers = new Workers(5000, finishInFlight)) {
                QuerySpec query = QuerySpec.builder(Target.class, MemberKind.METHOD).name("zero").provider("p").build();
                workers.start(() -> eq(ResolutionStatus.STALE, draining.resolve(query).status()));
                workers.awaitStart(inFlight);
                draining.close();
                eq(0, providerCloses.get()); eq(CodeScope.State.RETIRING, draining.state()); eq(1L, draining.diagnostics().get("inFlight"));
                AtomicInteger[] cellTable = (AtomicInteger[]) field(CodeScope.class, "cells").get(draining);
                Method admitCell = CodeScope.class.getDeclaredMethod("admitCell", AtomicInteger[].class);
                admitCell.setAccessible(true);
                InvocationTargetException rejected = expect(InvocationTargetException.class, () -> admitCell.invoke(draining, (Object) cellTable));
                check(rejected.getCause() instanceof StalePlanException, "closed cell rejects with StalePlanException");
                eq(0, providerCloses.get()); // rejected caller must never decrement PENDING or drain providers early
            }
            eq(1, providerCloses.get()); eq(CodeScope.State.CLOSED, draining.state()); eq(0L, draining.diagnostics().get("inFlight"));
        });
        test("candidate-budget-counts-members-once-on-direct-and-structural-paths", () -> {
            QuerySpec inherited = QuerySpec.builder(EmptyChild.class, MemberKind.METHOD).name("covariant").parameters()
                    .hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).candidateBudget(1).build();
            QuerySpec enumerated = QuerySpec.builder(EmptyChild.class, MemberKind.METHOD).name("covariant").arguments(CompatibilityPolicy.LEGACY_BIL)
                    .hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).candidateBudget(1).build();
            QuerySpec inheritedField = QuerySpec.builder(EmptyChild.class, MemberKind.FIELD).name("shadow")
                    .hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.FIRST).candidateBudget(1).build();
            for (QuerySpec query : Arrays.asList(inherited, enumerated, inheritedField)) {
                ReflectionResolver resolver = new ReflectionResolver(16);
                ReflectionResolver.Outcome outcome = resolver.resolve(query, LOADER, null, null);
                eq(ResolutionStatus.RESOLVED, outcome.status); eq(1, outcome.coverage.inspected()); eq(1L, resolver.candidateChecks());
            }
            ReflectionResolver fallback = new ReflectionResolver(16);
            ReflectionResolver.Outcome budgeted = fallback.resolve(QuerySpec.builder(Child.class, MemberKind.METHOD).name("covariant").parameters()
                    .returns(Integer.class).candidateBudget(1).build(), LOADER, null, null);
            eq(ResolutionStatus.PARTIAL, budgeted.status); eq("candidate_budget", budgeted.reason);
            eq(1, budgeted.coverage.inspected()); eq(1L, fallback.candidateChecks());
        });
        test("first-with-bridge-false-prefers-the-real-method", () -> {
            for (Hierarchy hierarchy : Hierarchy.values()) {
                ReflectionResolver.Outcome outcome = new ReflectionResolver(16).resolve(QuerySpec.builder(Child.class, MemberKind.METHOD)
                        .name("covariant").parameters().hierarchy(hierarchy).selection(Selection.FIRST).bridge(false).build(), LOADER, null, null);
                eq(ResolutionStatus.RESOLVED, outcome.status);
                Method method = (Method) outcome.entries.get(0).member;
                check(!method.isBridge(), "not a bridge"); eq(String.class, method.getReturnType()); eq(Child.class, method.getDeclaringClass());
            }
        });
        test("names-beyond-descriptor-limits-degrade-to-partial", () -> {
            Path root = Files.createDirectories(missing.getParent().resolve("long-names"));
            Path source = Files.createDirectories(root.resolve("fixture")).resolve("LongNames.java");
            Files.writeString(source, "package fixture; public class LongNames { public int " + "f".repeat(1025) + "; public int ok() { return 1; } public int " + "m".repeat(1025) + "() { return 2; } }");
            eq(0, ToolProvider.getSystemJavaCompiler().run(null, System.out, System.err, "--release", "17", "-d", root.toString(), source.toString()));
            try (URLClassLoader loader = isolated(root); CodeScope scope = CodeScope.open(loader)) {
                RawResolution methods = scope.resolveRaw(QuerySpec.builder("fixture.LongNames", MemberKind.METHOD).selection(Selection.ALL).build());
                eq(ResolutionStatus.PARTIAL, methods.status()); eq("candidate_signature_unknown", methods.receipt().reason());
                eq(1, methods.members().size()); eq("ok", methods.members().get(0).getName());
                RawResolution fields = scope.resolveRaw(QuerySpec.builder("fixture.LongNames", MemberKind.FIELD).selection(Selection.ALL).build());
                eq(ResolutionStatus.PARTIAL, fields.status()); eq(0, fields.members().size());
            }
        });
        test("interrupt-during-class-loading-is-cancelled", () -> {
            AtomicBoolean interrupt = new AtomicBoolean(true);
            ClassLoader loader = new ClassLoader(LOADER) {
                @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if (name.equals(Target.class.getName()) && interrupt.getAndSet(false)) Thread.currentThread().interrupt();
                    return super.loadClass(name, resolve);
                }
            };
            QuerySpec query = QuerySpec.exact(descriptor("zero", "I"));
            try (CodeScope scope = CodeScope.open(loader)) {
                ResolutionResult cancelled = scope.resolve(query);
                check(Thread.interrupted(), "interrupt preserved");
                eq(ResolutionStatus.CANCELLED, cancelled.status()); eq("interrupted", cancelled.receipt().reason());
                eq(ResolutionStatus.RESOLVED, scope.resolve(query).status());
            } finally { Thread.interrupted(); }
        });
        test("provider-descriptor-failure-after-discovery-is-partial", () -> {
            for (Throwable failure : new Throwable[]{new IllegalStateException("descriptor"), new NoClassDefFoundError("descriptor"), null}) {
                AtomicBoolean discovered = new AtomicBoolean();
                CandidateProvider provider = new CandidateProvider() {
                    @Override public ProviderDescriptor descriptor() {
                        if (!discovered.get()) return new ProviderDescriptor("p", "1", 1, 0, "", Collections.emptyList());
                        if (failure != null) CoreContractTest.<RuntimeException>sneakyThrow(failure);
                        return null;
                    }
                    @Override public CandidateBatch discover(CandidateRequest request) {
                        discovered.set(true);
                        return new CandidateBatch(Collections.singletonList(CoreContractTest.descriptor("zero", "I")), request.codeFingerprint(), "fixture", true);
                    }
                    @Override public void close() { }
                };
                try (CodeScope scope = CodeScope.open(LOADER)) {
                    scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                    ResolutionResult result = scope.resolve(providerQuery());
                    eq(ResolutionStatus.PARTIAL, result.status()); eq("provider_failed", result.receipt().reason());
                    eq((failure == null ? NullPointerException.class : failure.getClass()).getName(), result.receipt().causeType());
                    check(result.members().isEmpty(), "no members from a failed provider");
                }
            }
        });
        test("query-coordinator-finished-flight-is-not-a-dependency", () -> {
            QueryCoordinator<String, Integer> coordinator = new QueryCoordinator<>(4);
            Field waitsField = field(QueryCoordinator.class, "waits");
            Thread waiter = new Thread(() -> {
                try { coordinator.execute("b", () -> { try { return coordinator.execute("a", () -> 0, 3000); } catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); } }, 3000); }
                catch (InterruptedException | TimeoutException e) { throw new AssertionError(e); }
            });
            waiter.setDaemon(true);
            // Holding the monitor keeps the waiter's edge registered after flight "a" ends; wait() lets it attach first.
            synchronized (coordinator) {
                coordinator.execute("a", () -> {
                    waiter.start();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                    try {
                        for (;;) {
                            Map<?, ?> waits = (Map<?, ?>) waitsField.get(coordinator);
                            if (waits != null && waits.containsKey(waiter)) return 1;
                            check(System.nanoTime() < deadline, "waiter attached");
                            coordinator.wait(10);
                        }
                    } catch (InterruptedException | IllegalAccessException e) { throw new AssertionError(e); }
                }, 3000);
                expect(TimeoutException.class, () -> coordinator.execute("b", () -> 0, 50));
            }
            waiter.join(3000); check(!waiter.isAlive(), "waiter finished");
        });
        test("code-identity-rejects-unpaired-surrogates", () -> {
            for (String text : Arrays.asList("\ud800", "a\udc00", "\ud800x", "\udc00\ud800")) {
                expect(IllegalArgumentException.class, () -> CodeIdentity.unverified(text, "rule"));
                expect(IllegalArgumentException.class, () -> CodeIdentity.unverified("config", text));
                expect(IllegalArgumentException.class, () -> CodeIdentity.weak(Collections.singletonMap(text, "hint"), "config", "rule"));
            }
            eq("\ud83d\ude00", CodeIdentity.unverified("\ud83d\ude00", "rule").loadingConfiguration());
        });
    }
    private static QuerySpec exactWithBudget(Class<?> owner, MemberDescriptor descriptor, int budget) throws ReflectiveOperationException {
        eq(owner.getName(), descriptor.owner());
        QuerySpec query = QuerySpec.exact(descriptor);
        field(QuerySpec.class, "candidateBudget").setInt(query, budget);
        return query;
    }
    private static boolean coordinatorWaitsFor(QueryCoordinator<?, ?> coordinator, Thread waiter, Thread target)
            throws ReflectiveOperationException {
        synchronized (coordinator) {
            Map<?, ?> waits = (Map<?, ?>) field(QueryCoordinator.class, "waits").get(coordinator);
            Object flight = waits == null ? null : waits.get(waiter);
            return flight != null && field(flight.getClass(), "owner").get(flight) == target;
        }
    }
    private static void awaitCoordinatorWait(QueryCoordinator<?, ?> coordinator, Thread waiter, Thread target) {
        try {
            long start = System.nanoTime();
            while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(2)) {
                if (coordinatorWaitsFor(coordinator, waiter, target)) return;
                Thread.yield();
            }
            throw new AssertionError("waiter did not register dependency");
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    @SuppressWarnings("deprecation") private static boolean accessibleFlag(Member member) { return ((AccessibleObject) member).isAccessible(); }
    private static String failureType(Checked action) {
        try { action.run(); return "none"; } catch (Throwable failure) { return failure.getClass().getName() + (failure.getCause() == null ? "" : "<" + failure.getCause().getClass().getName()); }
    }
    private static String outcome(Callable<String> action) {
        try { return "value:" + action.call(); } catch (Exception failure) { return "error:" + failure.getClass().getName() + ":" + failure.getMessage(); }
    }
    /** Verbatim behaviour of TypeDescriptor.of in 1.0.0, kept as an independent oracle. */
    private static String previousTypeOf(String value) {
        Objects.requireNonNull(value, "descriptor");
        if (value.length() == 0 || value.length() > 4096) throw new IllegalArgumentException("descriptor length");
        int dimensions = 0;
        while (dimensions < value.length() && value.charAt(dimensions) == '[') dimensions++;
        if (dimensions > 255 || dimensions == value.length()) throw new IllegalArgumentException("array dimensions");
        String element = value.substring(dimensions);
        if (element.length() == 1 && "VZBCSIJFD".indexOf(element.charAt(0)) >= 0) {
            if (dimensions > 0 && element.equals("V")) throw new IllegalArgumentException("void array");
        } else if (element.startsWith("L") && element.endsWith(";") && element.length() > 2) {
            String name = element.substring(1, element.length() - 1);
            if (name.startsWith("/") || name.endsWith("/") || name.contains("//")) throw new IllegalArgumentException("reference name");
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (c == '.' || c == ';' || c == '[' || c == '(' || c == ')' || Character.isWhitespace(c)) throw new IllegalArgumentException("reference name");
            }
        } else throw new IllegalArgumentException("invalid descriptor: " + value);
        return value;
    }
    private static String previousOwner(String owner) {
        String value = previousTypeOf("L" + Objects.requireNonNull(owner).replace('.', '/') + ";");
        return value.substring(1, value.length() - 1).replace('/', '.');
    }
    /** The 1.0.0 from(): descriptor strings first, then the validating string factories. */
    private static MemberDescriptor previousFrom(Member member) {
        String owner = member.getDeclaringClass().getName();
        if (member instanceof Field) return MemberDescriptor.field(owner, member.getName(), TypeDescriptor.fromClass(((Field) member).getType()).value());
        Class<?>[] params = member instanceof Method ? ((Method) member).getParameterTypes() : ((Constructor<?>) member).getParameterTypes();
        String[] values = new String[params.length];
        for (int i = 0; i < params.length; i++) values[i] = TypeDescriptor.fromClass(params[i]).value();
        return member instanceof Method ? MemberDescriptor.method(owner, member.getName(), TypeDescriptor.fromClass(((Method) member).getReturnType()).value(), values) : MemberDescriptor.constructor(owner, values);
    }
    private static int memberTables(CodeScope scope) throws ReflectiveOperationException {
        Field field = CodeScope.class.getDeclaredField("resolver"); field.setAccessible(true);
        Object resolver = field.get(scope); if (resolver == null) return 0;
        Field members = ReflectionResolver.class.getDeclaredField("tableMembers"); members.setAccessible(true);
        synchronized (resolver) { return members.getInt(resolver); }
    }
    private static int cycle(QueryCoordinator<String,Integer> coordinator, String dependency, CyclicBarrier barrier) {
        try { barrier.await(2,TimeUnit.SECONDS); return coordinator.execute(dependency, () -> 0,1000); } catch (InterruptedException | TimeoutException | BrokenBarrierException e) { throw new AssertionError(e); }
    }
    private static QuerySpec providerQuery() { return QuerySpec.builder(Target.class,MemberKind.METHOD).name("zero").provider("p").build(); }
    private static Provider flightProvider(int expectedDiscoveries) {
        Provider provider = new Provider("p", "");
        provider.entered = new CountDownLatch(expectedDiscoveries);
        provider.exit = new CountDownLatch(1);
        // Allow the controller to observe the dependency and join the interrupted waiter before releasing the owner.
        provider.exitTimeoutSeconds = 10;
        return provider;
    }
    private static CodeScope flightScope(Provider provider) {
        // Keep the test's two-second observation window separate from the waiter's own timeout.
        CodeScope scope = CodeScope.openWithOptions(LOADER, CodeScope.Options.defaults().withSingleFlightTimeoutMillis(10_000));
        scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
        return scope;
    }
    private static RawResolution resolveProviderRaw(CodeScope scope, QuerySpec query) {
        try { return scope.resolveRaw(query); }
        catch (IllegalAccessException failure) { throw new AssertionError("unexpected fixture access failure", failure); }
    }
    private static CodeScope providerScope(Provider provider) { CodeScope scope = CodeScope.open(LOADER); scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY); return scope; }
    private static MemberDescriptor descriptor(String name, String returns, String... parameters) { return MemberDescriptor.method(Target.class.getName(), name, returns, parameters); }
    private static void verifyShadowMembers(ClassLoader loader, Class<?> owner, Class<?> signatureType) throws Exception {
        Class<?> arrayType = java.lang.reflect.Array.newInstance(signatureType, 0).getClass();
        List<Member> expected = Arrays.asList(owner.getDeclaredMethod("method", signatureType), owner.getDeclaredMethod("returns"),
                owner.getDeclaredMethod("arrayMethod", arrayType), owner.getDeclaredMethod("returnsArray"),
                owner.getDeclaredField("field"), owner.getDeclaredField("arrayField"),
                owner.getDeclaredConstructor(signatureType), owner.getDeclaredConstructor(arrayType));
        for (Member member : expected) {
            MemberDescriptor descriptor = MemberDescriptor.from(member); Provider provider = new Provider("p", ""); provider.candidates = Collections.singletonList(descriptor);
            try (CodeScope scope = CodeScope.open(loader)) {
                scope.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), IDENTITY);
                ResolutionResult direct = scope.resolve(shadowQuery(owner, member, false));
                eq(ResolutionStatus.ALL_MATCHES, direct.status()); check(direct.receipt().coverage().complete(), "structural coverage");
                eq(1, direct.members().size()); eq(member, scope.exportRaw(direct.members().get(0)));
                ResolutionResult exact = scope.resolve(QuerySpec.exact(descriptor));
                eq(ResolutionStatus.RESOLVED, exact.status()); eq(member, scope.exportRaw(exact.requireSingle()));
                ResolutionResult supplied = scope.resolve(shadowQuery(owner, member, true));
                eq(ResolutionStatus.ALL_MATCHES, supplied.status()); check(supplied.receipt().coverage().complete(), "provider coverage");
                eq(1, supplied.members().size()); eq(member, scope.exportRaw(supplied.members().get(0)));
            }
        }
    }
    private static QuerySpec shadowQuery(Class<?> owner, Member member, boolean provider) {
        MemberKind kind = member instanceof Method ? MemberKind.METHOD : member instanceof Field ? MemberKind.FIELD : MemberKind.CONSTRUCTOR;
        QuerySpec.Builder builder = QuerySpec.builder(owner, kind).selection(Selection.ALL);
        if (member instanceof Method) {
            Method method = (Method) member; builder.name(method.getName()).parameters(method.getParameterTypes()).returns(method.getReturnType());
        } else if (member instanceof Field) {
            Field field = (Field) member; builder.name(field.getName()).returns(field.getType());
        } else builder.parameters(((Constructor<?>) member).getParameterTypes());
        if (provider) builder.provider("p");
        return builder.build();
    }
    private static void prepareFixtures() throws IOException {
        Path root = Path.of("").toAbsolutePath(); while (!Files.isDirectory(root.resolve("test-fixtures/isolated-src"))) { root = root.getParent(); if (root == null) throw new IOException("test-fixtures not found"); }
        fixtures = Files.createDirectories(root.resolve("ref-core/build/isolated-fixtures/all")); missing = Files.createDirectories(root.resolve("ref-core/build/isolated-fixtures/missing/fixture")).getParent();
        Path sources = root.resolve("test-fixtures/isolated-src/fixture");
        int result = ToolProvider.getSystemJavaCompiler().run(null,System.out,System.err,"--release","17","-d",fixtures.toString(),sources.resolve("LoaderFixture.java").toString(),sources.resolve("MissingType.java").toString(),sources.resolve("MissingSignatureFixture.java").toString(),sources.resolve("ShadowParam.java").toString(),sources.resolve("ShadowOwner.java").toString(),sources.resolve("ShadowPeer.java").toString());
        if (result != 0) throw new IOException("fixture compilation failed: " + result);
        Files.copy(fixtures.resolve("fixture/MissingSignatureFixture.class"), missing.resolve("fixture/MissingSignatureFixture.class"), StandardCopyOption.REPLACE_EXISTING);
        Path completeJar = root.resolve("ref-core/build/isolated-fixtures/complete-fixture.jar");
        fixtureJar(completeJar, fixtures, "fixture/LoaderFixture.class", "fixture/MissingType.class", "fixture/MissingSignatureFixture.class", "fixture/ShadowParam.class", "fixture/ShadowOwner.class", "fixture/ShadowPeer.class");
        Path missingJar = root.resolve("ref-core/build/isolated-fixtures/missing-signature-fixture.jar");
        fixtureJar(missingJar, missing, "fixture/MissingSignatureFixture.class");
        fixtures = completeJar; missing = missingJar;
    }
    private static void fixtureJar(Path output, Path directory, String... entries) throws IOException {
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(output))) {
            for (String entry : entries) { JarEntry item = new JarEntry(entry); item.setTime(0); jar.putNextEntry(item); Files.copy(directory.resolve(entry), jar); jar.closeEntry(); }
        }
    }
    private static URLClassLoader isolated(Path directory) throws MalformedURLException { return new URLClassLoader(new URL[]{directory.toUri().toURL()}, null); }
    /** Defines the named fixture classes itself and delegates every other name to its parent. */
    private static class ChildFirstLoader extends URLClassLoader {
        private final Set<String> local;
        ChildFirstLoader(URL location, ClassLoader parent, String... local) { super(new URL[]{location}, parent); this.local = new HashSet<>(Arrays.asList(local)); }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (!local.contains(name)) return super.loadClass(name, resolve);
                Class<?> type = findLoadedClass(name); if (type == null) type = findClass(name);
                if (resolve) resolveClass(type); return type;
            }
        }
    }
    /** Child-first for ShadowPeer; the first lookup of the flaky name fails, later ones delegate to the parent. */
    private static final class FlakyLoader extends ChildFirstLoader {
        private final String flaky; final AtomicInteger failures = new AtomicInteger();
        FlakyLoader(URL location, ClassLoader parent, String flaky) { super(location, parent, "fixture.ShadowPeer"); this.flaky = flaky; }
        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals(flaky) && failures.compareAndSet(0, 1)) throw new ClassNotFoundException(name + " (first lookup fails)");
            return super.loadClass(name, resolve);
        }
    }
    private static Map<?, ?> loadedTypes(CodeScope scope) throws ReflectiveOperationException {
        Object resolver = field(CodeScope.class, "resolver").get(scope); if (resolver == null) return null;
        synchronized (resolver) {
            Map<?, ?> loaded = (Map<?, ?>) field(ReflectionResolver.class, "loaded").get(resolver);
            Map<?, ?> lru = (Map<?, ?>) field(ReflectionResolver.class, "loadedLru").get(resolver);
            if (loaded == null) { eq(null, lru); return null; }
            check(lru != null, "type cache has a global LRU");
            int entries = 0;
            // Snapshot the cache as loader identity -> name -> Class, without refreshing the LRU.
            Map<Object, Map<Object, Class<?>>> snapshot = new IdentityHashMap<>();
            for (Map.Entry<?, ?> partition : loaded.entrySet()) {
                Map<Object, Class<?>> names = new HashMap<>();
                for (Map.Entry<?, ?> item : ((Map<?, ?>) partition.getValue()).entrySet()) {
                    Object entry = item.getValue();
                    check(lru.containsKey(entry), "name index entry is also present in global LRU");
                    entries++;
                    names.put(item.getKey(), (Class<?>) field(entry.getClass(), "type").get(entry));
                }
                check(!names.isEmpty(), "empty loader partition");
                snapshot.put(partition.getKey(), names);
            }
            eq(entries, lru.size());
            return snapshot;
        }
    }
    private static final class ShadowLoader extends URLClassLoader {
        private final boolean childOwner;
        ShadowLoader(URL location, ClassLoader parent, boolean childOwner) { super(new URL[]{location}, parent); this.childOwner = childOwner; }
        @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.equals("fixture.ShadowParam") || (childOwner && name.equals("fixture.ShadowOwner"))) {
                Class<?> type = findLoadedClass(name); if (type == null) type = findClass(name);
                if (resolve) resolveClass(type); return type;
            }
            return super.loadClass(name, resolve);
        }
    }
    private static Object[] closedPlan() throws Exception {
        URLClassLoader loader = isolated(fixtures); WeakReference<ClassLoader> weak = new WeakReference<>(loader); CodeScope scope = CodeScope.open(loader);
        MethodPlan plan = scope.bindMethod(scope.resolve(QuerySpec.exact(MemberDescriptor.method("fixture.LoaderFixture","value","Ljava/lang/String;"))).requireSingle()); scope.close(); loader.close(); return new Object[]{weak,plan};
    }
    // Fixed BIL baseline matcher: boxing + isInstance, no widening; deliberately independent of production policy.
    private static Method oldBilMatch(Class<?> owner, String name, Object[] args) {
        for (Method method : owner.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterTypes().length != args.length) continue;
            boolean accepted = true;
            for (int i = 0; i < args.length; i++) {
                Class<?> type = method.getParameterTypes()[i]; Object arg = args[i];
                if (arg == null ? type.isPrimitive() : !(type == int.class ? Integer.class : type).isInstance(arg)) { accepted = false; break; }
            }
            if (accepted) return method;
        }
        return null;
    }
    private static void test(String name, Checked test) {
        long start = System.nanoTime(); String error = null; count++;
        try { test.run(); System.out.println("PASS " + name); } catch (Throwable failure) { failures++; error = failure.toString(); System.err.println("FAIL " + name); failure.printStackTrace(); }
        xml.add("<testcase name=\"" + escape(name) + "\" classname=\"CoreContractTest\" time=\"" + (System.nanoTime()-start)/1_000_000_000.0 + "\">" + (error == null ? "" : "<failure message=\"" + escape(error) + "\"/>") + "</testcase>");
    }
    private static String escape(String text) { return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;"); }
    private static void check(boolean value, String reason) { if (!value) throw new AssertionError(reason); }
    private static void eq(Object expected, Object actual) { if (!Objects.equals(expected, actual)) throw new AssertionError("expected="+expected+" actual="+actual); }
    private static <T extends Throwable> T expect(Class<T> type, Checked action) throws Exception { try { action.run(); } catch (Throwable failure) { if (type.isInstance(failure)) return type.cast(failure); throw new AssertionError("expected "+type+", got "+failure, failure); } throw new AssertionError("expected "+type.getName()); }
    private static void await(CountDownLatch latch) throws InterruptedException { check(latch.await(3,TimeUnit.SECONDS), "latch timeout"); }
    private static void awaitProviderRelease(CountDownLatch latch) {
        try { check(latch.await(5, TimeUnit.SECONDS), "provider release timeout"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }
    // Close after releasing any monitor. Try-with-resources keeps a test failure primary if cleanup also fails.
    private static final class Workers implements AutoCloseable {
        private final List<Thread> threads = new ArrayList<>();
        private final AtomicReference<Throwable> failure = new AtomicReference<>();
        private final long joinMillis;
        private final CountDownLatch release;
        private InterruptedException interrupted;
        Workers(long joinMillis, CountDownLatch release) { this.joinMillis = joinMillis; this.release = release; }
        Thread start(Runnable task) {
            Thread thread = new Thread(() -> {
                try { task.run(); } catch (Throwable error) { failure.compareAndSet(null, error); }
            });
            thread.setDaemon(true); threads.add(thread); thread.start(); return thread;
        }
        void awaitStart(CountDownLatch started) {
            try { blockingAwait(started); }
            catch (AssertionError error) {
                // An owner can fail before reaching discover(). Keep that cause on the startup timeout.
                if (error.getCause() == null) error.initCause(failure.getAndSet(null));
                throw error;
            }
        }
        private void joinFor(Thread thread, long millis) {
            long remaining = TimeUnit.MILLISECONDS.toNanos(millis), deadline = System.nanoTime() + remaining;
            while (thread.isAlive() && remaining > 0) {
                try { TimeUnit.NANOSECONDS.timedJoin(thread, remaining); }
                catch (InterruptedException e) { if (interrupted == null) interrupted = e; }
                remaining = deadline - System.nanoTime();
            }
        }
        @Override public void close() {
            if (release != null) release.countDown();
            AssertionError timeout = null;
            try {
                for (Thread thread : threads) {
                    joinFor(thread, joinMillis);
                    if (!thread.isAlive()) continue;
                    thread.interrupt(); joinFor(thread, 1000);
                    AssertionError late = new AssertionError(thread.getName() + " join timeout; alive after interrupt=" + thread.isAlive());
                    if (timeout == null) timeout = late; else timeout.addSuppressed(late);
                }
            } finally { if (interrupted != null) Thread.currentThread().interrupt(); }
            Throwable cause = failure.get();
            AssertionError error = cause == null ? timeout : new AssertionError("worker failed", cause);
            if (cause != null && timeout != null) error.addSuppressed(timeout);
            if (interrupted != null) {
                if (error == null) throw new AssertionError(interrupted);
                error.addSuppressed(interrupted);
            }
            if (error != null) throw error;
        }
    }
    private static void awaitScopeWaiter(CodeScope scope, Thread waiter) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (System.nanoTime() < deadline && (scope.diagnostics().get("inFlight") < 2 || waiter.getState() != Thread.State.TIMED_WAITING)) Thread.yield();
        check(scope.diagnostics().get("inFlight") == 2 && waiter.getState() == Thread.State.TIMED_WAITING, "waiter entered single-flight wait");
    }
    @SuppressWarnings("unchecked") private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T { throw (T) failure; }
    private static void blockingAwait(CountDownLatch latch) { try { await(latch); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); } }
    private interface Checked { void run() throws Exception; }
    public static class Target {
        public int number, calls;
        public Target() { }
        public Target(int number) { if (number < 0) throw new IllegalArgumentException("negative"); this.number = number; }
        public int zero() { return 0; }
        public int one(int a) { return a; }
        public int four(int a,int b,int c,int d) { return a+b+c+d; }
        public int eight(int a,int b,int c,int d,int e,int f,int g,int h) { return a+b+c+d+e+f+g+h; }
        public long wide(long value) { return value; }
        public String pick(String value) { return "string"; }
        public String pick(Number value) { return "number"; }
        public int varargs(String... values) { return values.length; }
        public Object nullable() { return null; }
        public void throwOnce() { calls++; throw new IllegalStateException("target"); }
        private int privateValue() { return 42; }
    }
    public static final class EmptyTarget { }
    public interface DiamondRoot { int ROOT = 1; void root(); }
    public interface DiamondLeft extends DiamondRoot { int LEFT = 2; void left(); }
    public interface DiamondRight extends DiamondRoot { int RIGHT = 3; void right(); }
    public interface DiamondLeaf extends DiamondLeft, DiamondRight { int LEAF = 4; void leaf(); }
    public static class Parent { public int shadow; public Object covariant() { return "parent"; } }
    public static final class EmptyChild extends Parent { }
    public static final class Child extends Parent { public String shadow; @Override public String covariant() { return "child"; } }
    /** Counts entered target calls; ADMITTED marks that the current thread's call reached the target. */
    public static final class Counting {
        static final ThreadLocal<Boolean> ADMITTED = ThreadLocal.withInitial(() -> false);
        final AtomicInteger inFlight = new AtomicInteger(), calls = new AtomicInteger(), enteredAfterProviderClose = new AtomicInteger();
        final AtomicBoolean providerClosed = new AtomicBoolean();
        public int run() {
            ADMITTED.set(true); inFlight.incrementAndGet(); calls.incrementAndGet();
            try { if (providerClosed.get()) enteredAfterProviderClose.incrementAndGet(); Thread.onSpinWait(); return 1; }
            finally { inFlight.decrementAndGet(); }
        }
    }
    public static final class Blocking { final CountDownLatch entered = new CountDownLatch(1), exit = new CountDownLatch(1); public int run() { entered.countDown(); blockingAwait(exit); return 1; } }
    public static final class ClosingTarget { private final CodeScope scope; ClosingTarget(CodeScope scope) { this.scope=scope; } public void run() { scope.close(); throw new IllegalArgumentException("original target"); } }
    private static final class SyntheticFatal extends VirtualMachineError { }
    public static final class ArityFixture {
        public int first;
        public String second;
        public ArityFixture() { }
        public ArityFixture(int value) { }
        public ArityFixture(String value) { }
        public ArityFixture(int first, int second) { }
        public void choose() { }
        public void choose(int value) { }
        public void choose(String value) { }
        public void choose(int first, int second) { }
    }
    private static final class Provider implements CandidateProvider {
        final String id, capability; int major=1; List<String> dependencies=Collections.emptyList(); List<MemberDescriptor> candidates=Collections.singletonList(CoreContractTest.descriptor("zero","I")); boolean complete=true; String fingerprint=IDENTITY.fingerprint();
        final AtomicInteger discoveries=new AtomicInteger(),closes=new AtomicInteger(); CountDownLatch entered,exit; boolean failClose, cancel, interruptAfterWait, interruptDescriptorAfterDiscovery, interruptBeforeReturn, interruptFlagDescriptorAfterDiscovery;
        Throwable closeFailure; List<String> closeOrder; boolean clearInterruptOnClose; final AtomicBoolean closeSawInterrupt = new AtomicBoolean();
        int exitTimeoutSeconds = 3;
        Provider(String id,String capability) { this.id=id; this.capability=capability; }
        public ProviderDescriptor descriptor() { if (interruptDescriptorAfterDiscovery && discoveries.get() > 0) CoreContractTest.<RuntimeException>sneakyThrow(new InterruptedException("descriptor")); if (interruptFlagDescriptorAfterDiscovery && discoveries.get() > 0) Thread.currentThread().interrupt(); return new ProviderDescriptor(id,"fixture-1",major,0,capability,dependencies); }
        public CandidateBatch discover(CandidateRequest request) throws InterruptedException {
            discoveries.incrementAndGet();
            if (cancel) throw new CancellationException("fixture");
            if (entered != null) entered.countDown();
            if (exit != null) check(exit.await(exitTimeoutSeconds, TimeUnit.SECONDS), "latch timeout");
            if (interruptAfterWait) throw new InterruptedException("provider");
            if (interruptBeforeReturn) Thread.currentThread().interrupt();
            return new CandidateBatch(candidates, fingerprint, "finite-handwritten-fixture", complete);
        }
        Runnable onClose;
        public void close() { closes.incrementAndGet(); if (onClose != null) onClose.run(); if (closeOrder != null) closeOrder.add(id); if (clearInterruptOnClose) closeSawInterrupt.set(Thread.interrupted()); if (closeFailure != null) CoreContractTest.<RuntimeException>sneakyThrow(closeFailure); if (failClose) throw new IllegalStateException("provider close"); }
    }
}
