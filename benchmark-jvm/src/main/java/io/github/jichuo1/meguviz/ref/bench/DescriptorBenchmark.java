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
import io.github.jichuo1.meguviz.ref.api.descriptor.TypeDescriptor;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.runtime.resolve.MethodSchema;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.*;

/** Per-miss metadata work: schema snapshots, portable descriptors, query summaries and hashes. */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Benchmark)
public class DescriptorBenchmark {
    Method threeInts, oneString, zero;
    Constructor<WideTarget> zeroConstructor;
    MemberDescriptor descriptor;
    QuerySpec query;
    final TypeDescriptor stringType = TypeDescriptor.of("Ljava/lang/String;");
    final ClassLoader appLoader = WideTarget.class.getClassLoader();

    @State(Scope.Thread)
    public static class Owners {
        // Prepare inputs outside the measured operation and read them from mutable benchmark state.
        String dotted, slash, shortName, unicode, longName;
        String[] distinct, rotating;
        int cursor;

        String next(String[] names) {
            int index = cursor;
            cursor = index + 1 == names.length ? 0 : index + 1;
            return names[index];
        }

        @Setup
        public void verify() {
            dotted = WideTarget.class.getName();
            slash = dotted.replace('.', '/');
            shortName = "a.B";
            unicode = "example.\u4e2d\u6587.\u7c7b";
            longName = "longpackage.".repeat(21) + "Type";
            distinct = new String[]{new String(dotted), new String(dotted), new String(dotted)};
            rotating = new String[]{dotted, DescriptorBenchmark.class.getName(), RawResolveBenchmark.class.getName()};
            cursor = 0;
            for (int i = 0; i < distinct.length; i++) {
                if (!dotted.equals(distinct[i]) || dotted == distinct[i]) throw new AssertionError("owner copy fixture");
                for (int j = 0; j < i; j++) {
                    if (distinct[i] == distinct[j] || rotating[i].equals(rotating[j])) {
                        throw new AssertionError("owner rotation fixture");
                    }
                }
            }
            if (slash.equals(dotted) || longName.length() != 256) throw new AssertionError("owner shape fixture");
            for (String input : new String[]{dotted, slash, shortName, unicode, longName, rotating[1], rotating[2]}) {
                if (!MemberDescriptor.field(input, "f", "I").owner().equals(input.replace('/', '.'))) {
                    throw new AssertionError("unexpected normalized owner");
                }
            }
        }
    }

    @Benchmark
    public MemberDescriptor ownerDotted(Owners state) { return MemberDescriptor.field(state.dotted, "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerDistinct(Owners state) { return MemberDescriptor.field(state.next(state.distinct), "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerRotating(Owners state) { return MemberDescriptor.field(state.next(state.rotating), "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerSlash(Owners state) { return MemberDescriptor.field(state.slash, "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerShort(Owners state) { return MemberDescriptor.field(state.shortName, "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerUnicode(Owners state) { return MemberDescriptor.field(state.unicode, "f", "I"); }

    @Benchmark
    public MemberDescriptor ownerLong(Owners state) { return MemberDescriptor.field(state.longName, "f", "I"); }

    @Setup
    public void setUp() throws Exception {
        threeInts = WideTarget.class.getMethod("m003", int.class, int.class, int.class);
        oneString = WideTarget.class.getMethod("pick", String.class);
        zero = WideTarget.class.getDeclaredMethod("m000");
        zeroConstructor = WideTarget.class.getDeclaredConstructor();
        String owner = WideTarget.class.getName();
        if (!MemberDescriptor.method(owner, "m000", "I").equals(MemberDescriptor.from(zero))
                || !MemberDescriptor.constructor(owner).equals(MemberDescriptor.from(zeroConstructor))
                || !MemberDescriptor.from(zero).equals(new MethodSchema(zero).descriptor())) {
            throw new AssertionError("zero-parameter descriptor fixture");
        }
        descriptor = MemberDescriptor.from(oneString);
        query = QuerySpec.builder(WideTarget.class, MemberKind.METHOD).name("pick").selection(Selection.ALL)
                .resultLimit(4096).bridge(false).synthetic(false).parameterCount(1).build();
    }

    @Benchmark
    public MethodSchema methodSchemaThreeInts() { return new MethodSchema(threeInts); }

    @Benchmark
    public MethodSchema methodSchemaZero() { return new MethodSchema(zero); }

    @Benchmark
    public MemberDescriptor descriptorFromZero() { return MemberDescriptor.from(zero); }

    @Benchmark
    public MemberDescriptor descriptorFromZeroConstructor() { return MemberDescriptor.from(zeroConstructor); }

    @Benchmark
    public MethodSchema methodSchemaOneString() { return new MethodSchema(oneString); }

    @Benchmark
    public MemberDescriptor descriptorFromOneString() { return MemberDescriptor.from(oneString); }

    @Benchmark
    public int descriptorHashCode() { return descriptor.hashCode(); }

    @Benchmark
    public String querySummary() { return query.summary(); }

    /** One reference type of an exact descriptor, resolved through the owner's (application) loader on every miss. */
    @Benchmark
    public Class<?> typeResolveReference() throws Exception { return stringType.resolve(appLoader); }

    /** The Hook bridge builds one query like this per resolve. */
    @Benchmark
    public QuerySpec bridgeQueryBuild() {
        return QuerySpec.builder(WideTarget.class, MemberKind.METHOD).name("pick").selection(Selection.ALL)
                .resultLimit(4096).bridge(false).synthetic(false).parameterCount(1).build();
    }
}
