// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package example.meguviz;

import android.app.Instrumentation;
import android.os.Bundle;
import io.github.jichuo1.meguviz.ref.android.AndroidCodeIdentities;
import io.github.jichuo1.meguviz.ref.android.AndroidEnvironment;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import dalvik.system.InMemoryDexClassLoader;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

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
                var raw = isolated.resolveRaw(isolatedQuery);
                require(raw.status() == ResolutionStatus.RESOLVED && raw.members().size() == 1, "raw cached resolution");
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
                require(oldEpoch, "epoch invalidates previous plan"); count++;
            }
            result.putString("stream", "\nOK (" + count + " tests)\n");
            result.putInt("meguviz_tests", count);
            finish(-1, result);
        } catch (Throwable failure) {
            result.putString("stream", "\nFAILURES!!! " + failure + "\n");
            result.putInt("meguviz_tests", count);
            finish(0, result);
        }
    }
    private static void require(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
    }
}
