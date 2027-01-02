// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.descriptor;

import java.lang.reflect.*;
import java.util.*;

/** Portable identity includes the declaring owner and full return/field type. */
public final class MemberDescriptor {
    private static final List<TypeDescriptor> EMPTY_PARAMETERS = Collections.unmodifiableList(Collections.emptyList());
    private static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private final MemberKind kind;
    private final String owner, name;
    private final List<TypeDescriptor> parameters;
    private final TypeDescriptor type;
    /** Memoized {@link Objects#hash} value; 0 means not computed yet (racy single-check, value is deterministic). */
    private int hash;
    /**
     * {@code parameters} must be a fresh list owned by this instance when size > 1, or already-immutable
     * {@link Collections#emptyList()} / {@link Collections#singletonList(Object)} when size <= 1.
     */
    private MemberDescriptor(MemberKind kind, String owner, String name, TypeDescriptor type, List<TypeDescriptor> parameters) {
        this.kind = Objects.requireNonNull(kind);
        TypeDescriptor.validateOwner(Objects.requireNonNull(owner)); // same checks as of("L" + owner.replace('.', '/') + ";")
        // Equals the old substring/replace round trip: every '/' becomes '.', and '.' stays.
        this.owner = owner.replace('/', '.');
        this.name = Objects.requireNonNull(name);
        if (name.isEmpty() || name.length() > 1024) throw new IllegalArgumentException("member name");
        if (!(kind == MemberKind.CONSTRUCTOR && name.equals("<init>"))) {
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) continue;
                if (Character.isHighSurrogate(c)) {
                    if (i + 1 >= name.length() || !Character.isLowSurrogate(name.charAt(i + 1))) throw new IllegalArgumentException("member name");
                    i++;
                    continue;
                }
                if (c == '\0' || Character.isLowSurrogate(c) || ".;[/<>".indexOf(c) >= 0) throw new IllegalArgumentException("member name");
            }
        }
        if (parameters.size() > 255) throw new IllegalArgumentException("parameter count");
        // The private constructor receives only random-access lists built by the factories below.
        for (int i = 0, n = parameters.size(); i < n; i++) {
            if (parameters.get(i).isVoid()) throw new IllegalArgumentException("void parameter");
        }
        if (kind == MemberKind.FIELD && (type.isVoid() || !parameters.isEmpty())) throw new IllegalArgumentException("field signature");
        if (kind == MemberKind.CONSTRUCTOR && (!name.equals("<init>") || !type.isVoid())) throw new IllegalArgumentException("constructor signature");
        this.type = Objects.requireNonNull(type);
        this.parameters = parameters.isEmpty() ? EMPTY_PARAMETERS
                : parameters.size() == 1 ? parameters
                : Collections.unmodifiableList(parameters);
    }
    public static MemberDescriptor method(String owner, String name, String returnType, String... parameters) { return create(MemberKind.METHOD, owner, name, returnType, parameters); }
    public static MemberDescriptor field(String owner, String name, String type) { return create(MemberKind.FIELD, owner, name, type); }
    public static MemberDescriptor constructor(String owner, String... parameters) { return create(MemberKind.CONSTRUCTOR, owner, "<init>", "V", parameters); }
    public static MemberDescriptor create(MemberKind kind, String owner, String name, String type, String... parameters) {
        List<TypeDescriptor> values;
        if (parameters.length == 0) values = EMPTY_PARAMETERS;
        else if (parameters.length == 1) values = Collections.singletonList(TypeDescriptor.of(parameters[0]));
        else {
            values = new ArrayList<>(parameters.length);
            for (String parameter : parameters) values.add(TypeDescriptor.of(parameter));
        }
        return new MemberDescriptor(kind, owner, name, TypeDescriptor.of(type), values);
    }
    /** Each type is validated once by fromClass; failures and their order match the former string round trip. */
    public static MemberDescriptor from(Member member) {
        Objects.requireNonNull(member, "member");
        if (member instanceof Field) return fromClasses(MemberKind.FIELD, member.getDeclaringClass(), member.getName(), ((Field) member).getType(), EMPTY_CLASSES);
        if (member instanceof Method) {
            Method method = (Method) member;
            Class<?>[] params = method.getParameterCount() == 0 ? EMPTY_CLASSES : method.getParameterTypes();
            return fromClasses(MemberKind.METHOD, method.getDeclaringClass(), method.getName(), method.getReturnType(), params);
        }
        if (member instanceof Constructor<?>) {
            Constructor<?> constructor = (Constructor<?>) member;
            Class<?>[] params = constructor.getParameterCount() == 0 ? EMPTY_CLASSES : constructor.getParameterTypes();
            return fromClasses(MemberKind.CONSTRUCTOR, constructor.getDeclaringClass(), "<init>", void.class, params);
        }
        throw new IllegalArgumentException("unsupported member type: " + member.getClass().getName());
    }
    /** Builds a descriptor directly from already-resolved runtime classes without repeating reflection array copies. */
    public static MemberDescriptor fromClasses(MemberKind kind, Class<?> owner, String name, Class<?> type, Class<?>... parameters) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(owner, "owner");
        if (owner.isPrimitive() || owner.isArray()) throw new IllegalArgumentException("owner class");
        Objects.requireNonNull(type, "type");
        List<TypeDescriptor> values = parameterDescriptors(parameters);
        return new MemberDescriptor(kind, owner.getName(), name, TypeDescriptor.fromClass(type), values);
    }
    private static List<TypeDescriptor> parameterDescriptors(Class<?>[] params) {
        Objects.requireNonNull(params, "parameters");
        if (params.length == 0) return EMPTY_PARAMETERS;
        if (params.length == 1) return Collections.singletonList(TypeDescriptor.fromClass(Objects.requireNonNull(params[0], "parameter")));
        List<TypeDescriptor> values = new ArrayList<>(params.length);
        for (int i = 0; i < params.length; i++) values.add(TypeDescriptor.fromClass(Objects.requireNonNull(params[i], "parameter")));
        return values;
    }
    public MemberKind kind() { return kind; }
    public String owner() { return owner; }
    public String name() { return name; }
    public List<TypeDescriptor> parameters() { return parameters; }
    public TypeDescriptor type() { return type; }
    public String signature() {
        String typeValue = type.value();
        int length = owner.length() + 1 + name.length() + 1 + typeValue.length();
        if (kind != MemberKind.FIELD) {
            length++;
            for (int i = 0, n = parameters.size(); i < n; i++) length += parameters.get(i).value().length();
        }
        StringBuilder value = new StringBuilder(length).append(owner).append('#').append(name);
        if (kind != MemberKind.FIELD) {
            value.append('(');
            for (int i = 0, n = parameters.size(); i < n; i++) value.append(parameters.get(i).value());
            value.append(')');
        } else {
            value.append(':');
        }
        return value.append(typeValue).toString();
    }
    @Override public boolean equals(Object other) {
        if (!(other instanceof MemberDescriptor)) return false;
        MemberDescriptor d = (MemberDescriptor) other;
        return kind == d.kind && owner.equals(d.owner) && name.equals(d.name) && parameters.equals(d.parameters) && type.equals(d.type);
    }
    @Override public int hashCode() {
        int value = hash;
        if (value == 0) {
            // Same values and order as Objects.hash, without its varargs array.
            value = 1;
            value = 31 * value + Objects.hashCode(kind);
            value = 31 * value + Objects.hashCode(owner);
            value = 31 * value + Objects.hashCode(name);
            value = 31 * value + Objects.hashCode(parameters);
            value = 31 * value + Objects.hashCode(type);
            hash = value;
        }
        return value;
    }
    @Override public String toString() { return signature(); }
}
