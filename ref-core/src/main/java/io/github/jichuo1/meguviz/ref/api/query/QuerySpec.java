// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.query;

import io.github.jichuo1.meguviz.ref.api.descriptor.*;
import java.util.*;

/** Immutable query. Class-valued builders are explicitly runtime-only. No receiver or argument values are retained. */
public final class QuerySpec {
    public static final int SCHEMA_MAJOR = 1;
    public static final String RULE_VERSION = "mvx-ref-1";
    private static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private final String owner, name;
    private final Class<?> runtimeOwner, returnClass;
    private final Class<?>[] parameterClasses, argumentClasses;
    private final MemberKind kind;
    private final MemberDescriptor exact;
    private final Hierarchy hierarchy;
    private final Selection selection;
    private final CompatibilityPolicy compatibility;
    private final Boolean staticOnly, bridge, synthetic;
    private final int parameterCount, candidateBudget, resultLimit, depthLimit, requiredModifiers, forbiddenModifiers;
    private final Class<?> returnAssignableTo;
    private final String providerId;
    private final int hash;
    /** Memoized summary(); racy single-check of an immutable String. */
    private String summary;
    private QuerySpec(Builder b) {
        owner = b.owner; runtimeOwner = b.runtimeOwner; kind = b.kind; name = b.name;
        parameterClasses = b.parameterClasses;
        argumentClasses = b.argumentClasses;
        returnClass = b.returnClass; returnAssignableTo = b.returnAssignableTo; exact = null; hierarchy = b.hierarchy; selection = b.selection;
        compatibility = b.compatibility; staticOnly = b.staticOnly; bridge = b.bridge; synthetic = b.synthetic;
        parameterCount = b.parameterCount; candidateBudget = b.candidateBudget; resultLimit = b.resultLimit; depthLimit = b.depthLimit;
        requiredModifiers = b.requiredModifiers; forbiddenModifiers = b.forbiddenModifiers; providerId = b.providerId;
        if (selection == Selection.EXACT) throw new IllegalArgumentException("EXACT requires a complete portable descriptor");
        if (kind == MemberKind.CONSTRUCTOR && hierarchy != Hierarchy.DECLARED) throw new IllegalArgumentException("constructors are not inherited");
        if ((requiredModifiers & forbiddenModifiers) != 0) throw new IllegalArgumentException("conflicting modifiers");
        if (staticOnly != null) {
            if (staticOnly && (forbiddenModifiers & java.lang.reflect.Modifier.STATIC) != 0) throw new IllegalArgumentException("conflicting modifiers");
            if (!staticOnly && (requiredModifiers & java.lang.reflect.Modifier.STATIC) != 0) throw new IllegalArgumentException("conflicting modifiers");
        }
        hash = computeHash(owner, name, kind, exact, hierarchy, selection, compatibility, staticOnly, bridge, synthetic,
                parameterCount, candidateBudget, resultLimit, depthLimit, providerId, runtimeOwner, returnClass, parameterClasses, argumentClasses,
                requiredModifiers, forbiddenModifiers, returnAssignableTo);
    }
    private QuerySpec(MemberDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        owner = descriptor.owner(); runtimeOwner = null; kind = descriptor.kind(); name = descriptor.name();
        parameterClasses = null; argumentClasses = null; returnClass = null; returnAssignableTo = null; exact = descriptor;
        hierarchy = Hierarchy.DECLARED; selection = Selection.EXACT; compatibility = null;
        staticOnly = null; bridge = null; synthetic = null;
        parameterCount = -1; candidateBudget = 16384; resultLimit = 4096; depthLimit = 256;
        requiredModifiers = 0; forbiddenModifiers = 0; providerId = null;
        hash = computeHash(owner, name, kind, exact, hierarchy, selection, compatibility, staticOnly, bridge, synthetic,
                parameterCount, candidateBudget, resultLimit, depthLimit, providerId, runtimeOwner, returnClass, parameterClasses, argumentClasses,
                0, 0, null);
    }
    private static int computeHash(String owner, String name, MemberKind kind, MemberDescriptor exact,
                                   Hierarchy hierarchy, Selection selection, CompatibilityPolicy compatibility,
                                   Boolean staticOnly, Boolean bridge, Boolean synthetic,
                                   int parameterCount, int candidateBudget, int resultLimit, int depthLimit,
                                   String providerId, Class<?> runtimeOwner, Class<?> returnClass,
                                   Class<?>[] parameterClasses, Class<?>[] argumentClasses,
                                   int requiredModifiers, int forbiddenModifiers, Class<?> returnAssignableTo) {
        // Same values and order as Objects.hash, without its varargs array and integer boxing.
        int value = 1;
        value = 31 * value + Objects.hashCode(owner);
        value = 31 * value + Objects.hashCode(name);
        value = 31 * value + Objects.hashCode(kind);
        value = 31 * value + Objects.hashCode(exact);
        value = 31 * value + Objects.hashCode(hierarchy);
        value = 31 * value + Objects.hashCode(selection);
        value = 31 * value + Objects.hashCode(compatibility);
        value = 31 * value + Objects.hashCode(staticOnly);
        value = 31 * value + Objects.hashCode(bridge);
        value = 31 * value + Objects.hashCode(synthetic);
        value = 31 * value + parameterCount;
        value = 31 * value + candidateBudget;
        value = 31 * value + resultLimit;
        value = 31 * value + depthLimit;
        value = 31 * value + Objects.hashCode(providerId);
        value = 31 * value + Objects.hashCode(runtimeOwner);
        value = 31 * value + Objects.hashCode(returnClass);
        value = 31 * value + Arrays.hashCode(parameterClasses);
        value = 31 * value + Arrays.hashCode(argumentClasses);
        if (requiredModifiers != 0 || forbiddenModifiers != 0 || returnAssignableTo != null) {
            value = 31 * value + requiredModifiers;
            value = 31 * value + forbiddenModifiers;
            value = 31 * value + Objects.hashCode(returnAssignableTo);
        }
        return value;
    }
    public static QuerySpec exact(MemberDescriptor descriptor) {
        return new QuerySpec(descriptor);
    }
    public static Builder builder(Class<?> owner, MemberKind kind) { return new Builder(owner.getName(), owner, kind); }
    /** {@code builder(owner, METHOD).name(name).parameters(parameters).build()}: UNIQUE, DECLARED, exact parameter Class identities. */
    public static QuerySpec method(Class<?> owner, String name, Class<?>... parameters) { return builder(owner, MemberKind.METHOD).name(name).parameters(parameters).build(); }
    /** Runtime-exact declared method lookup with return type; bypasses full declared-method table enumeration when unique. */
    public static QuerySpec exactMethod(Class<?> owner, String name, Class<?> returnType, Class<?>... parameters) {
        return builder(owner, MemberKind.METHOD).name(name).returns(returnType).parameters(parameters).build();
    }
    /** {@code builder(owner, FIELD).name(name).build()}: UNIQUE, DECLARED. */
    public static QuerySpec field(Class<?> owner, String name) { return builder(owner, MemberKind.FIELD).name(name).build(); }
    /** Runtime-exact declared field lookup with field type; bypasses full declared-field table enumeration. */
    public static QuerySpec exactField(Class<?> owner, String name, Class<?> fieldType) {
        if (Objects.requireNonNull(fieldType, "fieldType") == void.class) throw new IllegalArgumentException("field type");
        return builder(owner, MemberKind.FIELD).name(name).returns(fieldType).build();
    }
    /** {@code builder(owner, CONSTRUCTOR).parameters(parameters).build()}: UNIQUE, exact parameter Class identities. */
    public static QuerySpec constructor(Class<?> owner, Class<?>... parameters) { return builder(owner, MemberKind.CONSTRUCTOR).parameters(parameters).build(); }
    /** Runtime-exact declared constructor lookup; alias for {@link #constructor(Class, Class[])}. */
    public static QuerySpec exactConstructor(Class<?> owner, Class<?>... parameters) { return constructor(owner, parameters); }
    public static Builder builder(String owner, MemberKind kind) { return new Builder(owner, null, kind); }
    public String owner() { return owner; }
    public String name() { return name; }
    public Class<?> runtimeOwner() { return runtimeOwner; }
    public MemberKind kind() { return kind; }
    public MemberDescriptor exactDescriptor() { return exact; }
    public Hierarchy hierarchy() { return hierarchy; }
    public Selection selection() { return selection; }
    public CompatibilityPolicy compatibility() { return compatibility; }
    public Boolean staticOnly() { return staticOnly; }
    public Boolean bridge() { return bridge; }
    public Boolean synthetic() { return synthetic; }
    public int parameterCount() { return parameterCount; }
    public int candidateBudget() { return candidateBudget; }
    public int resultLimit() { return resultLimit; }
    public int depthLimit() { return depthLimit; }
    public int requiredModifiers() { return requiredModifiers; }
    public int forbiddenModifiers() { return forbiddenModifiers; }
    public String providerId() { return providerId; }
    public Class<?>[] parameterClasses() { return parameterClasses == null ? null : parameterClasses.length == 0 ? EMPTY_CLASSES : parameterClasses.clone(); }
    public Class<?>[] argumentClasses() { return argumentClasses == null ? null : argumentClasses.length == 0 ? EMPTY_CLASSES : argumentClasses.clone(); }
    public Class<?> returnClass() { return returnClass; }
    public Class<?> returnAssignableTo() { return returnAssignableTo; }
    public boolean portable() { return runtimeOwner == null && parameterClasses == null && argumentClasses == null && returnClass == null && returnAssignableTo == null; }
    /** Descriptive value only, never a runtime cache key (Class identity is significant). */
    public String summary() {
        String value = summary;
        if (value == null) summary = value = describe();
        return value;
    }
    /** One presized builder: every uncached lookup builds this text, and on ART plain concatenation regrows its buffer. */
    private String describe() {
        int types = (parameterClasses == null ? 0 : parameterClasses.length) + (argumentClasses == null ? 0 : argumentClasses.length);
        StringBuilder text = new StringBuilder(112 + owner.length() + (name == null ? 0 : name.length()) + 12 * types);
        text.append(RULE_VERSION).append(':').append(kind.name()).append(':').append(owner).append(':').append(name)
                .append(':').append(selection.name()).append(':').append(hierarchy.name()).append(':').append(exact)
                .append(':').append(staticOnly).append(':').append(bridge).append(':').append(synthetic)
                .append(':').append(parameterCount).append(':').append(candidateBudget).append(':').append(resultLimit).append(':').append(depthLimit)
                .append(':').append(compatibility).append(':');
        appendTypes(text, parameterClasses);
        text.append(':');
        appendTypes(text, argumentClasses);
        text.append(':').append(returnClass).append(':').append(providerId);
        if (requiredModifiers != 0 || forbiddenModifiers != 0 || returnAssignableTo != null) {
            text.append(":req=").append(requiredModifiers).append(":forb=").append(forbiddenModifiers).append(":assign=").append(returnAssignableTo);
        }
        return text.toString();
    }
    /** Same text as {@link Arrays#toString(Object[])}. */
    private static void appendTypes(StringBuilder text, Class<?>[] types) {
        if (types == null) { text.append((String) null); return; }
        text.append('[');
        for (int i = 0; i < types.length; i++) {
            if (i != 0) text.append(", ");
            text.append(types[i]);
        }
        text.append(']');
    }
    @Override public boolean equals(Object other) {
        if (!(other instanceof QuerySpec)) return false;
        QuerySpec q = (QuerySpec) other;
        return runtimeOwner == q.runtimeOwner && returnClass == q.returnClass && returnAssignableTo == q.returnAssignableTo
                && requiredModifiers == q.requiredModifiers && forbiddenModifiers == q.forbiddenModifiers
                && Arrays.equals(parameterClasses, q.parameterClasses) && Arrays.equals(argumentClasses, q.argumentClasses)
                && owner.equals(q.owner) && Objects.equals(name, q.name) && kind == q.kind && Objects.equals(exact, q.exact)
                && hierarchy == q.hierarchy && selection == q.selection && compatibility == q.compatibility
                && Objects.equals(staticOnly, q.staticOnly) && Objects.equals(bridge, q.bridge) && Objects.equals(synthetic, q.synthetic)
                && parameterCount == q.parameterCount && candidateBudget == q.candidateBudget && resultLimit == q.resultLimit
                && depthLimit == q.depthLimit && Objects.equals(providerId, q.providerId);
    }
    @Override public int hashCode() { return hash; }
    public static final class Builder {
        private final String owner;
        private final Class<?> runtimeOwner;
        private final MemberKind kind;
        private String name, providerId;
        private Class<?> returnClass, returnAssignableTo;
        private Class<?>[] parameterClasses, argumentClasses;
        private Hierarchy hierarchy = Hierarchy.DECLARED;
        private Selection selection = Selection.UNIQUE;
        private CompatibilityPolicy compatibility;
        private Boolean staticOnly, bridge, synthetic;
        private int parameterCount = -1, candidateBudget = 16384, resultLimit = 4096, depthLimit = 256, requiredModifiers, forbiddenModifiers;
        private Builder(String owner, Class<?> runtimeOwner, MemberKind kind) {
            validateOwner(Objects.requireNonNull(owner));
            this.owner = owner.replace('/', '.'); // same result as the former substring/replace round trip
            this.runtimeOwner = runtimeOwner; this.kind = Objects.requireNonNull(kind);
        }
        public Builder name(String value) { if (value == null || value.length() > 1024 || value.isEmpty()) throw new IllegalArgumentException("name"); name = value; return this; }
        public Builder parameters(Class<?>... values) {
            Objects.requireNonNull(values, "parameters");
            if (values.length > 255) throw new IllegalArgumentException("parameters");
            Class<?>[] copy = values.length == 0 ? EMPTY_CLASSES : values.clone();
            for (Class<?> value : copy) if (value == null || value == void.class) throw new IllegalArgumentException("parameter type");
            parameterClasses = copy; parameterCount = copy.length; return this;
        }
        public Builder arguments(CompatibilityPolicy policy, Object... arguments) {
            Objects.requireNonNull(policy, "policy");
            Objects.requireNonNull(arguments, "arguments");
            if (arguments.length > 255) throw new IllegalArgumentException("arguments");
            compatibility = policy;
            if (arguments.length == 0) {
                argumentClasses = EMPTY_CLASSES;
            } else {
                Class<?>[] copy = new Class<?>[arguments.length];
                for (int i = 0; i < arguments.length; i++) copy[i] = arguments[i] == null ? null : arguments[i].getClass();
                argumentClasses = copy;
            }
            parameterCount = arguments.length; return this;
        }
        public Builder returns(Class<?> type) { returnClass = Objects.requireNonNull(type, "returnType"); return this; }
        /** Requires the member's return or field type to be assignable to {@code type} ({@code type.isAssignableFrom(memberType)}). */
        public Builder returnAssignableTo(Class<?> type) { returnAssignableTo = Objects.requireNonNull(type, "returnAssignableTo"); return this; }
        public Builder hierarchy(Hierarchy value) { hierarchy = Objects.requireNonNull(value); return this; }
        public Builder selection(Selection value) { selection = Objects.requireNonNull(value); return this; }
        public Builder staticOnly(boolean value) { staticOnly = value; return this; }
        public Builder bridge(boolean value) { bridge = value; return this; }
        public Builder synthetic(boolean value) { synthetic = value; return this; }
        public Builder requiredModifiers(int mask) { requiredModifiers = mask; return this; }
        public Builder forbiddenModifiers(int mask) { forbiddenModifiers = mask; return this; }
        public Builder parameterCount(int count) { if (count < 0 || count > 255) throw new IllegalArgumentException("arity"); parameterCount = count; return this; }
        public Builder candidateBudget(int count) { if (count < 1 || count > 1000000) throw new IllegalArgumentException("budget"); candidateBudget = count; return this; }
        public Builder resultLimit(int count) { if (count < 1 || count > 1000000) throw new IllegalArgumentException("limit"); resultLimit = count; return this; }
        public Builder depthLimit(int count) { if (count < 1 || count > 1024) throw new IllegalArgumentException("depth"); depthLimit = count; return this; }
        public Builder provider(String id) { if (id == null || id.isEmpty() || id.length() > 256) throw new IllegalArgumentException("provider ID"); providerId = id; return this; }
        public QuerySpec build() { return new QuerySpec(this); }
        /**
         * Same checks and messages as {@code TypeDescriptor.of("L" + owner.replace('.', '/') + ";")} without building
         * the string (a copy of TypeDescriptor's package-private validator; both are tested against the 1.0.0 oracle).
         */
        private static void validateOwner(String owner) {
            int length = owner.length();
            if (length > 4094) throw new IllegalArgumentException("descriptor length");
            if (length == 0) throw new IllegalArgumentException("invalid descriptor: L;");
            boolean previousSeparator = true;
            for (int i = 0; i < length; i++) {
                char c = owner.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) { previousSeparator = false; continue; }
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= length || !Character.isLowSurrogate(owner.charAt(i + 1))) throw new IllegalArgumentException("reference name");
                    i++;
                    previousSeparator = false;
                    continue;
                }
                boolean separator = c == '.' || c == '/';
                if ((separator && previousSeparator) || c == '\0' || Character.isLowSurrogate(c) || c == ';' || c == '[' || c == '(' || c == ')' || Character.isWhitespace(c)) throw new IllegalArgumentException("reference name");
                previousSeparator = separator;
            }
            if (previousSeparator) throw new IllegalArgumentException("reference name");
        }
    }
}
