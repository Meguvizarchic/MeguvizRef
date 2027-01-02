// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package example.meguviz;

import android.app.Instrumentation;
import android.os.Build;
import android.os.Bundle;
import io.github.jichuo1.meguviz.ref.android.AndroidCodeIdentities;
import io.github.jichuo1.meguviz.ref.android.AndroidEnvironment;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.AccessPolicy;
import io.github.jichuo1.meguviz.ref.api.query.Hierarchy;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import dalvik.system.InMemoryDexClassLoader;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public final class ContractInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        int count = 0;
        try {
            CodeScope scope = CodeScope.open(getTargetContext().getClassLoader());
            var spec = QuerySpec.exact(MemberDescriptor.method("example.meguviz.ReflectTarget", "message", "Ljava/lang/String;", "Ljava/lang/String;"));
            var plan = scope.bindMethod(scope.resolve(spec).requireSingle());
            require("MeguvizRef test".equals(plan.invoke(null, new Object[]{"test"})), "release reflective invocation"); count++;
            require("MeguvizRef direct".equals(plan.call1(null, "direct")), "call1 invocation"); count++;
            scope.close();
            boolean stale = false;
            try { plan.invoke(null, new Object[]{"stale"}); } catch (IllegalStateException expected) { stale = true; }
            require(stale, "closed plan"); count++;
            AndroidEnvironment env = AndroidEnvironment.capture(getTargetContext());
            require(env.api() >= 27 && env.targetSdk() == 37 && !env.codePaths().isEmpty(), "platform snapshot"); count++;
            require("unknown".equals(env.artImplementation()) && env.vmVersion() != null && !env.vmVersion().isEmpty(), "vm version without inferred ART fork"); count++;
            String cfg = AndroidCodeIdentities.defaultLoadingConfiguration(getTargetContext());
            CodeIdentity apkIdentity = AndroidCodeIdentities.fromContext(getTargetContext(), cfg);
            require(apkIdentity.strength() == CodeIdentity.Strength.STRONG && apkIdentity.artifacts().containsKey("base"), "strong apk identity"); count++;
            byte[] dex;
            try (var stream = getContext().getAssets().open("classes.dex"); var bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int length;
                while ((length = stream.read(buffer)) != -1) bytes.write(buffer, 0, length);
                dex = bytes.toByteArray();
            }
            ClassLoader first = new InMemoryDexClassLoader(ByteBuffer.wrap(dex), getTargetContext().getClassLoader());
            ClassLoader second = new InMemoryDexClassLoader(ByteBuffer.wrap(dex), getTargetContext().getClassLoader());
            Class<?> firstType = first.loadClass("fixture.SameName");
            Class<?> secondType = second.loadClass("fixture.SameName");
            require(firstType != secondType, "same-name loader identity");
            CodeScope.Options opts = CodeScope.Options.defaults().withNegativeCache(true).withRawCache(true);
            try (CodeScope isolated = CodeScope.openWithOptions(first, opts)) {
                var isolatedQuery = QuerySpec.exactMethod(firstType, "read", int.class);
                var isolatedPlan = isolated.bindMethod(isolatedQuery);
                Object instance = isolated.bindConstructor(QuerySpec.exactConstructor(firstType)).create0();
                require(Integer.valueOf(7).equals(isolatedPlan.call0(instance)), "fixture exactMethod + call0 invocation");
                // A query never resolved as a token, so only the raw cache can return the same instance.
                var rawQuery = QuerySpec.exactField(firstType, "value", int.class);
                var raw = isolated.resolveRaw(rawQuery);
                require(raw.status() == ResolutionStatus.RESOLVED && raw.members().size() == 1 && isolated.resolveRaw(rawQuery) == raw, "raw cached resolution");
                var missing = isolated.resolve(QuerySpec.exactMethod(firstType, "absentMethod", void.class));
                require(missing.status() == ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, "negative cached miss");
                require(isolated.resolve(QuerySpec.exactMethod(firstType, "absentMethod", void.class)) == missing, "negative cache hit");
                boolean wrongReceiver = false;
                try { isolatedPlan.invoke(secondType.getConstructor().newInstance(), new Object[0]); }
                catch (IllegalArgumentException expected) { wrongReceiver = true; }
                require(wrongReceiver, "cross-loader receiver rejection"); count++;
                isolated.advanceCodeEpoch("fixture reload notification");
                boolean oldEpoch = false;
                try { isolatedPlan.invoke(firstType.getConstructor().newInstance(), new Object[0]); }
                catch (IllegalStateException expected) { oldEpoch = true; }
                require(oldEpoch, "epoch invalidates previous plan");
                var refreshed = isolated.resolveRaw(rawQuery);
                require(refreshed != raw && refreshed.members().equals(raw.members()), "epoch clears raw cache"); count++;
            }
            fieldPlans(); count++;
            accessPolicies(); count++;
            bridgeMethods(); count++;
            inheritedMembers(); count++;
            receiptSnapshots(); count++;
            hiddenApiParity(); count++;
            concurrentClose(); count++;
            result.putString("stream", "\nOK (" + count + " tests)\n");
            result.putInt("meguviz_tests", count);
            finish(-1, result);
        } catch (Throwable failure) {
            result.putString("stream", "\nFAILURES!!! " + failure + "\n");
            result.putInt("meguviz_tests", count);
            finish(0, result);
        }
    }
    private static void fieldPlans() throws Exception {
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            Derived target = new Derived();
            var number = scope.bindField(QuerySpec.exactField(Derived.class, "number", int.class));
            number.setInt(target, 41);
            require(number.getInt(target) == 41 && Integer.valueOf(41).equals(number.get(target)), "primitive field plan");
            var text = scope.bindField(QuerySpec.exactField(Derived.class, "text", String.class));
            text.set(target, "changed");
            require("changed".equals(text.get(target)) && "changed".equals(target.text), "reference field plan");
            boolean rejected = false;
            try { text.set(target, 1); } catch (IllegalArgumentException expected) { rejected = true; }
            require(rejected && "changed".equals(target.text), "field type mismatch");
            var shared = scope.bindField(QuerySpec.exactField(Derived.class, "shared", int.class));
            shared.setInt(null, 5);
            require(shared.getInt(null) == 5 && Derived.shared == 5, "static field plan");
        }
    }
    /** Private and final members follow Java access checks unless the scope asks to suppress them. */
    private static void accessPolicies() throws Exception {
        var secret = QuerySpec.exactMethod(Derived.class, "secret", int.class, int.class);
        var fixed = QuerySpec.exactField(Derived.class, "fixed", int.class);
        Derived target = new Derived();
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            boolean denied = false;
            try { scope.bindMethod(secret).call1(target, 1); } catch (IllegalAccessException expected) { denied = true; }
            require(denied, "private method denied");
            var plan = scope.bindField(fixed);
            denied = false;
            try { plan.setInt(target, 9); } catch (IllegalAccessException expected) { denied = true; }
            require(denied && plan.getInt(target) == 3, "final field is read-only");
        }
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader(), AccessPolicy.TRY_SUPPRESS_JAVA_CHECKS)) {
            require(Integer.valueOf(11).equals(scope.bindMethod(secret).call1(target, 1)), "private method with suppressed checks");
            var plan = scope.bindField(fixed);
            plan.setInt(target, 9);
            require(plan.getInt(target) == 9, "final instance field with suppressed checks");
        }
    }
    private static void bridgeMethods() throws Exception {
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            Method real = (Method) scope.resolveRaw(QuerySpec.exactMethod(Derived.class, "value", String.class)).members().get(0);
            Method bridge = (Method) scope.resolveRaw(QuerySpec.exactMethod(Derived.class, "value", Object.class)).members().get(0);
            require(!real.isBridge() && real.getReturnType() == String.class, "covariant method");
            require(bridge.isBridge() && bridge.getReturnType() == Object.class, "covariant bridge");
            require(scope.resolve(QuerySpec.method(Derived.class, "value")).status() == ResolutionStatus.AMBIGUOUS, "untyped covariant lookup");
        }
    }
    private static void inheritedMembers() throws Exception {
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            require(scope.resolve(QuerySpec.exactMethod(Derived.class, "inherited", int.class, int.class)).status() == ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE, "declared domain");
            var query = QuerySpec.builder(Derived.class, MemberKind.METHOD).name("inherited").returns(int.class).parameters(int.class).hierarchy(Hierarchy.SUPERCLASSES).build();
            require(Integer.valueOf(8).equals(scope.bindMethod(query).call1(new Derived(), 7)), "superclass invocation");
        }
        // Exercise the structural path on the test APK's own retained classes, including the covariant bridge.
        List<Method> declared = Arrays.asList(Derived.class.getDeclaredMethods());
        require(declared.size() >= 3 && new HashSet<>(declared).size() == declared.size(), "distinct declared methods");
        List<Method> inherited = new ArrayList<>();
        for (Class<?> type : new Class<?>[]{Derived.class, Base.class}) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getName().equals("value")) inherited.add(method);
            }
        }
        require(inherited.size() == 3 && new HashSet<>(inherited).size() == inherited.size(), "distinct covariant declarations");
        var table = QuerySpec.builder(Derived.class, MemberKind.METHOD).selection(Selection.ALL).build();
        var values = QuerySpec.builder(Derived.class, MemberKind.METHOD).name("value")
                .hierarchy(Hierarchy.SUPERCLASSES).selection(Selection.ALL).build();
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            for (int pass = 0; pass < 2; pass++) {
                var actual = scope.resolveRaw(table);
                require(actual.status() == ResolutionStatus.ALL_MATCHES && declared.equals(actual.members()), "declared method order");
                var chain = scope.resolveRaw(values);
                require(chain.status() == ResolutionStatus.ALL_MATCHES && inherited.equals(chain.members()), "covariant hierarchy order");
            }
            require(Long.valueOf(0).equals(scope.diagnostics().get("bindings")), "raw enumeration creates no bindings");
            require(Long.valueOf(0).equals(scope.diagnostics().get("cacheHits")), "raw enumeration bypasses completed results");
            var bound = scope.resolve(values);
            require(bound.status() == ResolutionStatus.ALL_MATCHES && bound.receipt().coverage().complete(), "complete inherited bindings");
            require(bound.members().size() == inherited.size(), "one binding per declaration");
            for (int i = 0; i < inherited.size(); i++) {
                require(inherited.get(i).equals(scope.exportRaw(bound.members().get(i))), "inherited binding order");
            }
        }
    }
    /** Exercise both result shapes against the retained fixture on the device's actual reflection order. */
    private static void receiptSnapshots() throws Exception {
        descriptorParameterSnapshots();
        var fullQuery = QuerySpec.builder(Derived.class, MemberKind.METHOD).selection(Selection.ALL).build();
        var limited = QuerySpec.builder(Derived.class, MemberKind.METHOD).selection(Selection.ALL).resultLimit(2).build();
        List<MemberDescriptor> expected = new ArrayList<>();
        List<MemberDescriptor> rawSnapshot;
        List<MemberDescriptor> boundSnapshot;
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            var full = scope.resolveRaw(fullQuery);
            require(full.status() == ResolutionStatus.ALL_MATCHES && full.members().size() > 2, "receipt fixture size");
            for (int i = 0; i < 2; i++) expected.add(MemberDescriptor.from(full.members().get(i)));
            require(!expected.get(0).equals(expected.get(1)), "distinct receipt descriptors");
            var raw = scope.resolveRaw(limited);
            require(raw.status() == ResolutionStatus.PARTIAL && !raw.receipt().coverage().complete(), "raw partial coverage");
            require(raw.members().size() == 2 && Long.valueOf(0).equals(scope.diagnostics().get("bindings")), "raw partial ownership");
            var bound = scope.resolve(limited);
            require(bound.status() == ResolutionStatus.PARTIAL && !bound.receipt().coverage().complete(), "bound partial coverage");
            require(bound.members().size() == 2, "bound partial member count");
            for (int i = 0; i < 2; i++) {
                require(full.members().get(i).equals(raw.members().get(i)), "raw partial order");
                require(raw.members().get(i).equals(scope.exportRaw(bound.members().get(i))), "bound partial order");
            }
            rawSnapshot = raw.receipt().descriptors();
            boundSnapshot = bound.receipt().descriptors();
            require(expected.equals(rawSnapshot) && expected.equals(boundSnapshot), "ordered receipt descriptors");
            scope.advanceCodeEpoch("receipt fixture reset");
            require(expected.equals(rawSnapshot) && expected.equals(boundSnapshot), "receipt survives epoch change");
        }
        for (List<MemberDescriptor> snapshot : Arrays.asList(rawSnapshot, boundSnapshot)) {
            require(expected.equals(snapshot), "receipt survives close");
            boolean rejected = false;
            try { snapshot.set(0, expected.get(1)); }
            catch (UnsupportedOperationException immutable) { rejected = true; }
            require(rejected && expected.equals(snapshot), "receipt rejects replacement");
            rejected = false;
            try { snapshot.subList(0, 1).clear(); }
            catch (UnsupportedOperationException immutable) { rejected = true; }
            require(rejected && expected.equals(snapshot), "receipt rejects sublist mutation");
        }
    }
    private static void descriptorParameterSnapshots() throws Exception {
        MemberDescriptor pair = MemberDescriptor.from(String.class.getDeclaredMethod("indexOf", String.class, int.class));
        MemberDescriptor triple = MemberDescriptor.from(String.class.getDeclaredMethod("valueOf", char[].class, int.class, int.class));
        require(pair.signature().equals("java.lang.String#indexOf(Ljava/lang/String;I)I"), "mixed pair signature");
        require(triple.signature().equals("java.lang.String#valueOf([CII)Ljava/lang/String;"), "array triple signature");
        require(pair.equals(MemberDescriptor.method("java.lang.String", "indexOf", "I", "Ljava/lang/String;", "I")), "mixed pair equality");
        require(triple.equals(MemberDescriptor.method("java.lang.String", "valueOf", "Ljava/lang/String;", "[C", "I", "I")), "array triple equality");
        for (MemberDescriptor descriptor : Arrays.asList(pair, triple)) {
            List<?> values = descriptor.parameters();
            require(values instanceof java.util.RandomAccess, "indexed descriptor parameters");
            List<?> copy = new ArrayList<>(values);
            List<?> control = java.util.Collections.unmodifiableList(new ArrayList<>(values));
            require(parameterMutationBehavior(values) == parameterMutationBehavior(control), "parameter mutation parity");
            int hash = descriptor.hashCode();
            Object[] elements = values.toArray();
            elements[0] = null;
            require(values.equals(copy) && copy.equals(values) && !values.contains(null), "parameter snapshot isolation");
            boolean rejected = false;
            try { values.subList(0, 1).clear(); }
            catch (UnsupportedOperationException immutable) { rejected = true; }
            require(rejected, "parameter sublist mutation rejected");
            java.util.Iterator<?> iterator = values.iterator();
            iterator.next();
            rejected = false;
            try { iterator.remove(); }
            catch (UnsupportedOperationException immutable) { rejected = true; }
            require(rejected && values.equals(copy) && descriptor.hashCode() == hash, "parameter iterator mutation rejected");
        }
    }
    /** Compare no-op mutators with the original wrapper on the same Android runtime. */
    private static <T> int parameterMutationBehavior(List<T> values) {
        int rejected = 0;
        try { values.removeIf(value -> false); }
        catch (UnsupportedOperationException expected) { rejected |= 1; }
        try { values.replaceAll(value -> value); }
        catch (UnsupportedOperationException expected) { rejected |= 2; }
        try { values.sort((left, right) -> 0); }
        catch (UnsupportedOperationException expected) { rejected |= 4; }
        try { values.subList(0, 0).clear(); }
        catch (UnsupportedOperationException expected) { rejected |= 8; }
        try { values.remove(null); }
        catch (UnsupportedOperationException expected) { rejected |= 16; }
        return rejected;
    }
    /** The library must see exactly what platform reflection shows this app, never more. */
    private static void hiddenApiParity() throws Exception {
        Class<?> owner = Class.forName("dalvik.system.VMRuntime");
        boolean visible = true;
        try { owner.getDeclaredMethod("setHiddenApiExemptions", String[].class); } catch (NoSuchMethodException filtered) { visible = false; }
        require(!visible || Build.VERSION.SDK_INT < 28, "platform hidden API filter");
        try (CodeScope scope = CodeScope.open(Derived.class.getClassLoader())) {
            var exact = scope.resolve(QuerySpec.exact(MemberDescriptor.method("dalvik.system.VMRuntime", "setHiddenApiExemptions", "V", "[Ljava/lang/String;")));
            require(exact.status() == (visible ? ResolutionStatus.RESOLVED : ResolutionStatus.UNAVAILABLE), "hidden API descriptor lookup");
            var typed = scope.resolve(QuerySpec.exactMethod(owner, "setHiddenApiExemptions", void.class, String[].class));
            require(typed.status() == (visible ? ResolutionStatus.RESOLVED : ResolutionStatus.NOT_FOUND_IN_VISIBLE_UNIVERSE), "hidden API typed lookup");
            var all = scope.resolve(QuerySpec.builder(owner, MemberKind.METHOD).selection(Selection.ALL).build());
            require(all.members().size() == owner.getDeclaredMethods().length, "hidden API enumeration");
        }
    }
    /** Four callers share one plan while the scope closes: calls either complete or are rejected, and all of them drain. */
    private static void concurrentClose() throws Exception {
        for (int round = 0; round < 50; round++) {
            CodeScope scope = CodeScope.open(Base.class.getClassLoader());
            var plan = scope.bindMethod(QuerySpec.exactMethod(Base.class, "inherited", int.class, int.class));
            Base target = new Base();
            CountDownLatch running = new CountDownLatch(4);
            AtomicReference<Throwable> unexpected = new AtomicReference<>();
            AtomicBoolean closing = new AtomicBoolean();
            Thread[] callers = new Thread[4];
            for (int i = 0; i < callers.length; i++) {
                callers[i] = new Thread(() -> {
                    try {
                        for (int call = 0; ; call++) {
                            if (!Integer.valueOf(2).equals(plan.call1(target, 1))) throw new AssertionError("wrong result");
                            if (call == 100) running.countDown();
                        }
                    } catch (IllegalStateException closed) {
                        if (!closing.get()) unexpected.compareAndSet(null, closed); // expected only once close has started
                    } catch (Throwable failure) { unexpected.compareAndSet(null, failure); }
                }, "contract-close-" + i);
                callers[i].setDaemon(true);
                callers[i].start();
            }
            require(running.await(10, TimeUnit.SECONDS), "callers running before close");
            closing.set(true);
            scope.close();
            for (Thread caller : callers) { caller.join(10000); require(!caller.isAlive(), "caller stopped after close"); }
            if (unexpected.get() != null) throw new AssertionError("concurrent close", unexpected.get());
            require(Long.valueOf(0).equals(scope.diagnostics().get("inFlight")), "calls drained after close");
        }
    }
    private static void require(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
    public static class Base {
        public Object value() { return "base"; }
        public int inherited(int value) { return value + 1; }
    }
    public static final class Derived extends Base {
        public int number;
        public String text = "initial";
        public static int shared;
        public final int fixed;
        public Derived() { fixed = 3; }
        private int secret(int value) { return value + 10; }
        @Override public String value() { return "derived"; }
    }
}
