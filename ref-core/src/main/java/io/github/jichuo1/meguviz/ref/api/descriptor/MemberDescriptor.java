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
    /** Private backing lists. The standard unmodifiable wrapper still owns all public mutation behavior. */
    private static class ParameterPair extends AbstractList<TypeDescriptor> implements RandomAccess {
        private final TypeDescriptor first, second;
        ParameterPair(TypeDescriptor first, TypeDescriptor second) {
            this.first = first;
            this.second = second;
        }
        @Override public int size() { return 2; }
        @Override public TypeDescriptor get(int index) {
            if (index == 0) return first;
            if (index == 1) return second;
            throw new IndexOutOfBoundsException("index: " + index);
        }
        @Override public int hashCode() {
            int result = 1;
            for (int i = 0, n = size(); i < n; i++) result = 31 * result + get(i).hashCode();
            return result;
        }
        @Override public boolean equals(Object other) {
            if (other == this) return true;
            if (!(other instanceof List<?>)) return false;
            if (!(other instanceof RandomAccess)) return super.equals(other);
            List<?> list = (List<?>) other;
            int n = size();
            if (list.size() != n) return false;
            for (int i = 0; i < n; i++) if (!get(i).equals(list.get(i))) return false;
            return true;
        }
    }
    private static final class ParameterTriple extends ParameterPair {
        private final TypeDescriptor third;
        ParameterTriple(TypeDescriptor first, TypeDescriptor second, TypeDescriptor third) {
            super(first, second);
            this.third = third;
        }
        @Override public int size() { return 3; }
        @Override public TypeDescriptor get(int index) { return index == 2 ? third : super.get(index); }
    }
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
        else if (parameters.length == 2) values = new ParameterPair(TypeDescriptor.of(parameters[0]), TypeDescriptor.of(parameters[1]));
        else if (parameters.length == 3) values = new ParameterTriple(TypeDescriptor.of(parameters[0]),
                TypeDescriptor.of(parameters[1]), TypeDescriptor.of(parameters[2]));
        else {
            values = new ArrayList<>(parameters.length);
            for (String parameter : parameters) values.add(TypeDescriptor.of(parameter));
        }
        return new MemberDescriptor(kind, owner, name, TypeDescriptor.of(type), values);
    }
    /** Each type is validated once by fromClass; failures and their order match the former string round trip. */
    public static MemberDescriptor from(Member member) {
        Objects.requireNonNull(member, "member");
        if (member instanceof Field) return new MemberDescriptor(MemberKind.FIELD, member.getDeclaringClass().getName(), member.getName(), TypeDescriptor.fromClass(((Field) member).getType()), EMPTY_PARAMETERS);
        if (!(member instanceof Method) && !(member instanceof Constructor<?>)) throw new IllegalArgumentException("unsupported member type: " + member.getClass().getName());
        String owner = member.getDeclaringClass().getName();
        List<TypeDescriptor> values = parameterDescriptors((Executable) member);
        return member instanceof Method
                ? new MemberDescriptor(MemberKind.METHOD, owner, member.getName(), TypeDescriptor.fromClass(((Method) member).getReturnType()), values)
                : new MemberDescriptor(MemberKind.CONSTRUCTOR, owner, "<init>", TypeDescriptor.fromClass(void.class), values);
    }
    private static List<TypeDescriptor> parameterDescriptors(Executable executable) {
        // Avoid requesting a defensive parameter array when there are no formal parameters.
        if (executable.getParameterCount() == 0) return EMPTY_PARAMETERS;
        Class<?>[] params = executable.getParameterTypes();
        if (params.length == 1) return Collections.singletonList(TypeDescriptor.fromClass(params[0]));
        if (params.length == 2) return new ParameterPair(TypeDescriptor.fromClass(params[0]), TypeDescriptor.fromClass(params[1]));
        if (params.length == 3) return new ParameterTriple(TypeDescriptor.fromClass(params[0]),
                TypeDescriptor.fromClass(params[1]), TypeDescriptor.fromClass(params[2]));
        List<TypeDescriptor> values = new ArrayList<>(params.length);
        for (Class<?> param : params) values.add(TypeDescriptor.fromClass(param));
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
