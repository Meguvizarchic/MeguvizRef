// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package example.meguviz;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Build;
import android.os.Bundle;
import android.os.Debug;
import android.os.ParcelFileDescriptor;
import android.view.WindowManager;
import com.highcapable.kavaref.KavaRef;
import com.highcapable.kavaref.condition.MethodCondition;
import com.highcapable.kavaref.resolver.MethodResolver;
import dalvik.system.InMemoryDexClassLoader;
import io.github.jichuo1.meguviz.ref.android.AndroidCodeIdentities;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionResult;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.runtime.invoke.MethodPlan;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import io.github.jichuo1.meguviz.ref.spi.CandidateBatch;
import io.github.jichuo1.meguviz.ref.spi.CandidateProvider;
import io.github.jichuo1.meguviz.ref.spi.CandidateRequest;
import io.github.jichuo1.meguviz.ref.spi.ProviderDescriptor;
import io.github.jichuo1.meguviz.ref.spi.ProviderRegistry;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import org.json.JSONArray;
import org.json.JSONObject;

/** On-device measurements only. No timing values are manufactured on the host. */
public final class BenchmarkInstrumentation extends Instrumentation {
    private static final int WARMUP = 2000;
    /** Cache hits settle only after far more calls than the other scenarios; shorter warm-ups gave unstable medians. */
    private static final int CACHE_HIT_WARMUP = 1_000_000;
    private static final int SAMPLES = 40;
    private static final int ENUMERATION_WARMUP = 100;
    private static final int TABLE_PASS_WARMUP = 20;
    private static final int THREADS = 4;
    private static final Object[] ARGUMENTS = {1, 2, 3, 4};
    private static volatile int sink;
    private int rows;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            enterForeground();
            runMeasurements();
            result.putString("stream", "\nMVX_BENCHMARK_DONE\t" + rows + "\n");
            result.putInt("meguviz_benchmark_rows", rows);
            finish(-1, result);
        } catch (Throwable failure) {
            result.putString("stream", "\nMVX_BENCHMARK_FAILED\t" + failure + "\n");
            result.putInt("meguviz_benchmark_rows", rows);
            finish(0, result);
        }
    }

    /** Vendor power managers freeze background processes within seconds and pin them to slower cores. */
    private void enterForeground() throws Exception {
        ActivityMonitor monitor = addMonitor("example.meguviz.MainActivity", null, false);
        // Started as shell: an app-initiated start is a background launch here, which vendors may silently drop.
        try (ParcelFileDescriptor.AutoCloseInputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).executeShellCommand("am start -n example.meguviz/.MainActivity"))) {
            while (output.read() >= 0) { }
        }
        Activity activity = waitForMonitorWithTimeout(monitor, 10_000);
        removeMonitor(monitor);
        require(activity != null, "MainActivity did not reach the foreground within 10 s; unlock the device");
        runOnMainSync(() -> activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        ActivityManager.RunningAppProcessInfo state = new ActivityManager.RunningAppProcessInfo();
        for (int attempt = 0; attempt < 20; attempt++) {
            ActivityManager.getMyMemoryState(state);
            if (state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) break;
            Thread.sleep(100);
        }
        require(state.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND, "benchmark process is not in the foreground (importance " + state.importance + "); unlock the device");
    }

    private void runMeasurements() throws Exception {
        Class<Fixture> owner = Fixture.class;
        Fixture fixture = new Fixture();
        CodeIdentity targetId = AndroidCodeIdentities.fromContext(getTargetContext(), "instrumentation-loader:target");
        CodeIdentity testId = AndroidCodeIdentities.fromContext(getContext(), "instrumentation-loader:test");
        Map<String, String> content = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : targetId.artifacts().entrySet()) content.put("target:" + entry.getKey(), entry.getValue());
        for (Map.Entry<String, String> entry : testId.artifacts().entrySet()) content.put("test:" + entry.getKey(), entry.getValue());
        String fixtureHash = testId.artifacts().get("base");
        CodeIdentity identity = CodeIdentity.strong(content, "instrumentation-loader:target-and-test-apks", QuerySpec.RULE_VERSION);
        List<Method> oldMembers = new ArrayList<>();
        for (MethodResolver<Fixture> method : KavaRef.resolveClass(owner).method(new MethodCondition<Fixture>())) oldMembers.add(method.getSelf());
        MemberDescriptor descriptor = MemberDescriptor.method(owner.getName(), "target", "I", "I", "I", "I", "I");
        QuerySpec exact = QuerySpec.exact(descriptor);
        try (CodeScope scope = CodeScope.open(owner.getClassLoader()); CodeScope extended = CodeScope.open(owner.getClassLoader())) {
            List<Method> fresh = rawMethods(scope, QuerySpec.builder(owner, MemberKind.METHOD).selection(Selection.ALL).build());
            List<MemberDescriptor> candidates = new ArrayList<>();
            for (Method method : fresh) candidates.add(MemberDescriptor.from(method));
            CandidateProvider provider = new CandidateProvider() {
                public ProviderDescriptor descriptor() { return new ProviderDescriptor("fixture", "1", 1, 0, "", Collections.emptyList()); }
                public CandidateBatch discover(CandidateRequest request) { return new CandidateBatch(candidates, identity.fingerprint(), "benchmark fixture visible declared methods", true); }
                public void close() { }
            };
            extended.installProviders(ProviderRegistry.create(Collections.singletonList(provider)), identity);
            List<Method> provided = rawMethods(extended, QuerySpec.builder(owner, MemberKind.METHOD).provider("fixture").selection(Selection.ALL).build());
            require(signatures(oldMembers).equals(signatures(fresh)), "old/new candidate domains differ");
            require(signatures(oldMembers).equals(signatures(provided)), "provider candidate domain differs");
            Method raw = match(oldMembers, true);
            MethodPlan plan = scope.bindMethod(scope.resolve(exact).requireSingle());
            require(Integer.valueOf(10).equals(raw.invoke(fixture, ARGUMENTS)), "baseline target behavior");
            require(Integer.valueOf(10).equals(plan.invoke(fixture, ARGUMENTS)), "core target behavior");
            emitHeader(fixtureHash, identity.fingerprint());
            ClassLoader loader = owner.getClassLoader();
            LinkedHashMap<String, Operation> groups = new LinkedHashMap<>();
            groups.put("A", n -> repeatMatch(oldMembers, false, n));
            groups.put("B", n -> repeatMatch(oldMembers, true, n));
            groups.put("C", n -> repeatMatch(fresh, false, n));
            groups.put("D", n -> repeatMatch(fresh, true, n));
            groups.put("E", n -> repeatMatch(provided, true, n));
            measure("warm-compatible-lookup-cached-collection", groups, 1000, WARMUP);
            groups.clear();
            groups.put("B", n -> BenchmarkWorkloads.invokeDirect(raw, fixture, ARGUMENTS, n));
            groups.put("D", n -> BenchmarkWorkloads.invokePlan(plan, fixture, ARGUMENTS, n));
            measure("bound-invoke", groups, 1000, WARMUP);
            measureContended("bound-invoke-4threads-contended", groups);
            groups.clear();
            groups.put("C", n -> BenchmarkWorkloads.resolveInFreshScope(loader, exact, n));
            measure("cold-library-exact-query", groups, 50, WARMUP);
            groups.clear();
            groups.put("D", n -> BenchmarkWorkloads.resolve(scope, exact, n));
            measure("warm-exact-query", groups, 1000, CACHE_HIT_WARMUP);
            QuerySpec directExact = QuerySpec.exactMethod(owner, "target", int.class, int.class, int.class, int.class, int.class);
            require(BenchmarkWorkloads.resolveRawInFreshScope(loader, directExact, 1) == 1, "direct exact lookup did not find its target");
            groups.clear();
            groups.put("C", n -> BenchmarkWorkloads.resolveRawInFreshScope(loader, directExact, n));
            measure("cold-direct-exact-method-raw", groups, 50, WARMUP);
            measureWideClass(loader);
            measureTablePass(loader);
            coldClassMeasurements();
        }
    }

    /** B: plain reflection. C: one short scope per operation. D: one scope shared by all operations. */
    private void measureWideClass(ClassLoader loader) throws Exception {
        Class<?> wide = android.view.View.class;
        String name = "setPadding";
        Class<?>[] parameters = {int.class, int.class, int.class, int.class};
        try (CodeScope shared = CodeScope.open(loader)) {
            int visible = BenchmarkWorkloads.enumerateDirect(wide, 1);
            require(visible > 100 && visible == BenchmarkWorkloads.enumerate(shared, wide, 1)
                    && visible == BenchmarkWorkloads.enumerateInFreshScope(loader, wide, 1), "wide class member tables differ");
            LinkedHashMap<String, Operation> groups = new LinkedHashMap<>();
            groups.put("B", n -> BenchmarkWorkloads.lookupDirect(wide, name, parameters, n));
            groups.put("C", n -> BenchmarkWorkloads.lookupInFreshScope(loader, wide, name, parameters, n));
            groups.put("D", n -> BenchmarkWorkloads.lookup(shared, wide, name, parameters, n));
            measure("wide-class-exact-lookup", groups, 50, WARMUP);
            groups.clear();
            groups.put("B", n -> BenchmarkWorkloads.enumerateDirect(wide, n));
            groups.put("C", n -> BenchmarkWorkloads.enumerateInFreshScope(loader, wide, n));
            groups.put("D", n -> BenchmarkWorkloads.enumerate(shared, wide, n));
            measure("wide-class-enumeration", groups, 5, ENUMERATION_WARMUP);
        }
    }

    /** One operation reads the tables of two class hierarchies and a few small classes. C: a scope per table. D: a scope per pass. */
    private void measureTablePass(ClassLoader loader) throws Exception {
        Set<Class<?>> types = new LinkedHashSet<>();
        for (Class<?> leaf : new Class<?>[]{android.widget.Button.class, Activity.class, android.graphics.Rect.class, android.util.SparseArray.class,
                android.util.Pair.class, android.content.ComponentName.class, Fixture.class}) {
            for (Class<?> type = leaf; type != null; type = type.getSuperclass()) types.add(type);
        }
        Class<?>[] owners = types.toArray(new Class<?>[0]);
        int visible = BenchmarkWorkloads.tablesDirect(owners, 1);
        require(visible == BenchmarkWorkloads.tablesInFreshScopes(loader, owners, 1)
                && visible == BenchmarkWorkloads.tablesInBatchScope(loader, owners, 1), "table pass member counts differ");
        LinkedHashMap<String, Operation> groups = new LinkedHashMap<>();
        groups.put("B", n -> BenchmarkWorkloads.tablesDirect(owners, n));
        groups.put("C", n -> BenchmarkWorkloads.tablesInFreshScopes(loader, owners, n));
        groups.put("D", n -> BenchmarkWorkloads.tablesInBatchScope(loader, owners, n));
        measure("table-pass", groups, 1, TABLE_PASS_WARMUP);
    }

    private void measureContended(String scenario, LinkedHashMap<String, Operation> groups) throws Exception {
        List<Map.Entry<String, Operation>> entries = new ArrayList<>(groups.entrySet());
        for (Map.Entry<String, Operation> entry : entries) contended(entry.getValue(), WARMUP / THREADS);
        for (int sample = 0; sample < SAMPLES; sample++) {
            for (int offset = 0; offset < entries.size(); offset++) {
                Map.Entry<String, Operation> entry = entries.get((sample + offset) % entries.size());
                sample(scenario, entry.getKey(), "ns", THREADS * 500, WARMUP, sample, contended(entry.getValue(), 500));
            }
        }
    }

    /** Mean time per operation inside the worker threads; thread start-up is excluded by the ready barrier. */
    private static double contended(Operation operation, int operationsPerThread) throws Exception {
        CountDownLatch ready = new CountDownLatch(THREADS), start = new CountDownLatch(1), done = new CountDownLatch(THREADS);
        Throwable[] errors = new Throwable[THREADS];
        long[] elapsed = new long[THREADS];
        for (int t = 0; t < THREADS; t++) {
            final int index = t;
            new Thread(() -> {
                try {
                    ready.countDown();
                    start.await();
                    long begin = System.nanoTime();
                    sink = operation.run(operationsPerThread);
                    elapsed[index] = System.nanoTime() - begin;
                } catch (Throwable failure) {
                    errors[index] = failure;
                } finally {
                    done.countDown();
                }
            }, "bench-contended-" + t).start();
        }
        ready.await();
        start.countDown();
        done.await();
        for (Throwable error : errors) if (error != null) throw new AssertionError(error);
        long total = 0;
        for (long value : elapsed) total += value;
        return (double) total / (THREADS * operationsPerThread);
    }

    private void measure(String scenario, LinkedHashMap<String, Operation> groups, int operations, int warmup) throws Exception {
        List<Map.Entry<String, Operation>> entries = new ArrayList<>(groups.entrySet());
        for (Map.Entry<String, Operation> entry : entries) for (int i = 0; i < warmup; i += operations) sink = entry.getValue().run(operations);
        for (int sample = 0; sample < SAMPLES; sample++) {
            for (int offset = 0; offset < entries.size(); offset++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException("benchmark cancelled");
                Map.Entry<String, Operation> entry = entries.get((sample + offset) % entries.size());
                long allocationBefore = allocatedBytes();
                long start = System.nanoTime();
                sink = entry.getValue().run(operations);
                long elapsed = System.nanoTime() - start;
                long allocationAfter = allocatedBytes();
                sample(scenario, entry.getKey(), "ns", operations, warmup, sample, (double) elapsed / operations);
                if (allocationBefore >= 0 && allocationAfter >= allocationBefore) {
                    sample(scenario, entry.getKey(), "bytes", operations, warmup, sample, (double) (allocationAfter - allocationBefore) / operations);
                }
            }
        }
    }

    private void coldClassMeasurements() throws Exception {
        byte[] dex;
        try (InputStream input = getContext().getAssets().open("classes.dex"); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            dex = output.toByteArray();
        }
        QuerySpec query = QuerySpec.exact(MemberDescriptor.method("fixture.SameName", "read", "I"));
        Set<Class<?>> identities = new HashSet<>();
        for (int i = 0; i < 10; i++) {
            ClassLoader loader = new InMemoryDexClassLoader(ByteBuffer.wrap(dex), getTargetContext().getClassLoader());
            try (CodeScope scope = CodeScope.open(loader)) {
                long start = System.nanoTime();
                var member = scope.resolve(query).requireSingle();
                long elapsed = System.nanoTime() - start;
                require(identities.add(scope.exportRaw(member).getDeclaringClass()), "cold-class loader delegated to an existing class");
                sample("cold-class-first-query", "C", "ns", 1, 0, i, elapsed);
            }
        }
    }

    private void emitHeader(String fixtureHash, String codeFingerprint) throws Exception {
        JSONObject header = new JSONObject();
        header.put("schema_version", 1);
        header.put("platform", "android");
        header.put("android_api", Build.VERSION.SDK_INT);
        header.put("target_sdk", getTargetContext().getApplicationInfo().targetSdkVersion);
        header.put("host_target_sdk", getTargetContext().getApplicationInfo().targetSdkVersion);
        header.put("abi", Build.SUPPORTED_ABIS.length == 0 ? "unknown" : Build.SUPPORTED_ABIS[0]);
        header.put("device_or_host", Build.MANUFACTURER + " " + Build.MODEL);
        header.put("os_version", Build.VERSION.RELEASE);
        header.put("runtime_version", System.getProperty("java.vm.version", "unknown"));
        header.put("compilation_state", "ART default install/JIT; no forced compilation; target release/R8; library loops run in the target APK");
        header.put("thermal_state", "unknown/unmeasured; groups rotated; no CPU pinning or speedup claim");
        header.put("fixture_sha256", fixtureHash);
        header.put("code_fingerprint", codeFingerprint);
        header.put("operations_per_sample", 1000);
        header.put("warmup_count", WARMUP);
        header.put("sample_count", SAMPLES);
        header.put("old_baseline", "KavaRef 1.1.1; test APK only");
        header.put("allocation_metric", "process-wide art.gc.bytes-allocated delta; may include background/statistics overhead; omitted when unavailable");
        JSONObject scenarios = new JSONObject();
        scenarios.put("warm-compatible-lookup-cached-collection", scenario(1000, WARMUP, SAMPLES, "A", "B", "C", "D", "E"));
        scenarios.put("bound-invoke", scenario(1000, WARMUP, SAMPLES, "B", "D"));
        scenarios.put("cold-library-exact-query", scenario(50, WARMUP, SAMPLES, "C"));
        scenarios.put("warm-exact-query", scenario(1000, CACHE_HIT_WARMUP, SAMPLES, "D"));
        scenarios.put("cold-direct-exact-method-raw", scenario(50, WARMUP, SAMPLES, "C"));
        scenarios.put("bound-invoke-4threads-contended", scenario(THREADS * 500, WARMUP, SAMPLES, "B", "D"));
        scenarios.put("wide-class-exact-lookup", scenario(50, WARMUP, SAMPLES, "B", "C", "D"));
        scenarios.put("wide-class-enumeration", scenario(5, ENUMERATION_WARMUP, SAMPLES, "B", "C", "D"));
        scenarios.put("table-pass", scenario(1, TABLE_PASS_WARMUP, SAMPLES, "B", "C", "D"));
        scenarios.put("cold-class-first-query", scenario(1, 0, 10, "C"));
        header.put("scenarios", scenarios);
        line("MVX_BENCHMARK_HEADER\t" + header);
    }

    private static JSONObject scenario(int operations, int warmup, int samples, String... groups) throws Exception {
        JSONObject value = new JSONObject();
        value.put("operations_per_sample", operations); value.put("warmup_count", warmup); value.put("sample_count", samples);
        value.put("groups", new JSONArray(Arrays.asList(groups))); return value;
    }
    private void sample(String scenario, String group, String unit, int operations, int warmup, int sample, double value) {
        if (!Double.isFinite(value) || value < 0) throw new AssertionError("invalid measured sample");
        line("MVX_BENCHMARK_SAMPLE\t" + scenario + "\t" + group + "\t" + unit + "\t" + operations + "\t" + warmup + "\t" + sample + "\t" + value); rows++;
    }
    private void line(String line) { Bundle event = new Bundle(); event.putString("stream", "\n" + line + "\n"); sendStatus(0, event); }
    private static long allocatedBytes() {
        String stat = Debug.getRuntimeStat("art.gc.bytes-allocated");
        if (stat == null) return -1;
        try { return Long.parseLong(stat); } catch (NumberFormatException unsupported) { return -1; }
    }
    private static List<Method> rawMethods(CodeScope scope, QuerySpec query) throws IllegalAccessException {
        ResolutionResult result = scope.resolve(query);
        require(result.status() == ResolutionStatus.ALL_MATCHES && result.receipt().coverage().complete(), "complete candidate collection required");
        List<Method> methods = new ArrayList<>();
        for (var member : result.members()) methods.add((Method) scope.exportRaw(member));
        return methods;
    }
    private static Set<String> signatures(List<Method> methods) {
        Set<String> values = new HashSet<>(); for (Method method : methods) values.add(method.toGenericString()); return values;
    }
    private static int repeatMatch(List<Method> methods, boolean snapshot, int n) {
        int sum = 0;
        for (int i = 0; i < n; i++) sum += match(methods, snapshot).getName().length();
        return sum;
    }
    private static Method match(List<Method> methods, boolean snapshot) {
        for (Method method : methods) {
            if (!method.getName().equals("target") || Modifier.isStatic(method.getModifiers())) continue;
            if (snapshot) {
                Class<?>[] types = method.getParameterTypes();
                if (types.length != 4) continue;
                boolean valid = true; for (int i = 0; i < types.length; i++) if (types[i] != int.class || !(ARGUMENTS[i] instanceof Integer)) { valid = false; break; }
                if (valid) return method;
            } else {
                if (method.getParameterTypes().length != 4) continue;
                int length = method.getParameterTypes().length;
                boolean valid = true; for (int i = 0; i < length; i++) if (method.getParameterTypes()[i] != int.class || !(ARGUMENTS[i] instanceof Integer)) { valid = false; break; }
                if (valid) return method;
            }
        }
        throw new AssertionError("matching target missing");
    }
    private static void require(boolean valid, String reason) { if (!valid) throw new AssertionError(reason); }
    private interface Operation { int run(int operations) throws Exception; }
    public static final class Fixture {
        public int target(int a, int b, int c, int d) { return a + b + c + d; }
        public int other(String value) { return value.length(); }
    }
}
