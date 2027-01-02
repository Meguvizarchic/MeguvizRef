// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Independent public-reflection enumeration for finite fixtures; deliberately does not use the core selector. */
public final class IndependentVerifier {
    public enum Status { VERIFIED, MISMATCH, UNAVAILABLE }
    private static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private static final String[] EMPTY_STRINGS = new String[0];
    private IndependentVerifier() { }
    public static Status verify(ClassLoader loader, MemberDescriptor descriptor, int required, int forbidden) {
        Objects.requireNonNull(descriptor, "descriptor");
        try {
            Class<?> owner = Class.forName(descriptor.owner(), false, loader);
            MemberKind kind = descriptor.kind();
            if (kind == MemberKind.FIELD) {
                try {
                    Field direct = owner.getDeclaredField(descriptor.name());
                    if (typeMatches(direct.getType(), descriptor.type().value())) {
                        return modifiersMatch(direct, required, forbidden) ? Status.VERIFIED : Status.MISMATCH;
                    }
                } catch (NoSuchFieldException absent) {
                    return Status.MISMATCH;
                }
                return scanDeclared(owner.getDeclaredFields(), descriptor, required, forbidden);
            }
            Class<?>[] paramClasses = resolveParameters(owner, descriptor);
            if (paramClasses != null) {
                if (kind == MemberKind.METHOD) {
                    try {
                        Method direct = owner.getDeclaredMethod(descriptor.name(), paramClasses);
                        if (typeMatches(direct.getReturnType(), descriptor.type().value())) {
                            return modifiersMatch(direct, required, forbidden) ? Status.VERIFIED : Status.MISMATCH;
                        }
                    } catch (NoSuchMethodException absent) {
                        return Status.MISMATCH;
                    }
                    return scanDeclared(owner.getDeclaredMethods(), descriptor, required, forbidden);
                }
                try {
                    Constructor<?> direct = owner.getDeclaredConstructor(paramClasses);
                    return modifiersMatch(direct, required, forbidden) ? Status.VERIFIED : Status.MISMATCH;
                } catch (NoSuchMethodException absent) {
                    return Status.MISMATCH;
                }
            }
            if (kind == MemberKind.METHOD) {
                return scanDeclared(owner.getDeclaredMethods(), descriptor, required, forbidden);
            }
            return scanDeclared(owner.getDeclaredConstructors(), descriptor, required, forbidden);
        } catch (ClassNotFoundException | LinkageError | SecurityException unavailable) { return Status.UNAVAILABLE; }
    }
    private static Status scanDeclared(Member[] candidates, MemberDescriptor descriptor, int required, int forbidden) {
        for (Member candidate : candidates) {
            if (same(candidate, descriptor)) {
                return modifiersMatch(candidate, required, forbidden) ? Status.VERIFIED : Status.MISMATCH;
            }
        }
        return Status.MISMATCH;
    }
    private static boolean modifiersMatch(Member member, int required, int forbidden) {
        int modifiers = member.getModifiers();
        return (modifiers & required) == required && (modifiers & forbidden) == 0;
    }
    private static Class<?>[] resolveParameters(Class<?> owner, MemberDescriptor descriptor) {
        int count = descriptor.parameters().size();
        if (count == 0) return EMPTY_CLASSES;
        ClassLoader ownerLoader;
        try { ownerLoader = owner.getClassLoader(); }
        catch (SecurityException denied) { return null; }
        Class<?>[] resolved = new Class<?>[count];
        for (int i = 0; i < count; i++) {
            try { resolved[i] = descriptor.parameters().get(i).resolve(ownerLoader); }
            catch (ClassNotFoundException | LinkageError | SecurityException fallback) { return null; }
        }
        return resolved;
    }
    private static Member[] copyAsMembers(Object[] source) {
        int len = source.length;
        if (len == 0) return new Member[0];
        Member[] copy = new Member[len];
        System.arraycopy(source, 0, copy, 0, len);
        return copy;
    }
    /** Checks provider completeness against a caller-owned finite fixture universe, without accepting its complete flag. */
    public static Status verifyFiniteUniverse(Class<?> fixture, MemberKind kind, List<MemberDescriptor> expected) {
        try {
            Member[] candidates;
            if (kind == MemberKind.METHOD) candidates = copyAsMembers(fixture.getDeclaredMethods());
            else if (kind == MemberKind.FIELD) candidates = copyAsMembers(fixture.getDeclaredFields());
            else candidates = copyAsMembers(fixture.getDeclaredConstructors());
            if (candidates.length != expected.size()) return Status.MISMATCH;
            if (candidates.length == 0) return Status.VERIFIED;
            if (candidates.length == 1) {
                MemberDescriptor descriptor = Objects.requireNonNull(expected.get(0), "descriptor");
                return same(candidates[0], descriptor) ? Status.VERIFIED : Status.MISMATCH;
            }
            Map<SignatureKey, Integer> counts = new HashMap<>(candidates.length * 2);
            for (MemberDescriptor descriptor : expected) {
                Objects.requireNonNull(descriptor, "descriptor");
                SignatureKey key = SignatureKey.of(descriptor);
                Integer previous = counts.get(key);
                counts.put(key, previous == null ? 1 : previous + 1);
            }
            for (Member candidate : candidates) {
                SignatureKey key = SignatureKey.of(candidate);
                Integer remaining = counts.get(key);
                if (remaining == null) return Status.MISMATCH;
                if (remaining == 1) counts.remove(key);
                else counts.put(key, remaining - 1);
            }
            return counts.isEmpty() ? Status.VERIFIED : Status.MISMATCH;
        } catch (LinkageError | SecurityException unavailable) { return Status.UNAVAILABLE; }
    }
    private static boolean same(Member member, MemberDescriptor expected) {
        MemberKind kind = expected.kind();
        if (member instanceof Method) {
            if (kind != MemberKind.METHOD) return false;
            Method method = (Method) member;
            if (!method.getName().equals(expected.name())) return false;
            if (!method.getDeclaringClass().getName().equals(expected.owner())) return false;
            if (!typeMatches(method.getReturnType(), expected.type().value())) return false;
            int count = expected.parameters().size();
            if (method.getParameterCount() != count) return false;
            if (count == 0) return true;
            Class<?>[] parameters = method.getParameterTypes();
            for (int i = 0; i < count; i++) {
                if (!typeMatches(parameters[i], expected.parameters().get(i).value())) return false;
            }
            return true;
        } else if (member instanceof Field) {
            if (kind != MemberKind.FIELD) return false;
            Field field = (Field) member;
            if (!field.getName().equals(expected.name())) return false;
            if (!field.getDeclaringClass().getName().equals(expected.owner())) return false;
            return expected.parameters().isEmpty() && typeMatches(field.getType(), expected.type().value());
        } else {
            if (kind != MemberKind.CONSTRUCTOR) return false;
            Constructor<?> constructor = (Constructor<?>) member;
            if (!"<init>".equals(expected.name())) return false;
            if (!constructor.getDeclaringClass().getName().equals(expected.owner())) return false;
            if (!typeMatches(void.class, expected.type().value())) return false;
            int count = expected.parameters().size();
            if (constructor.getParameterCount() != count) return false;
            if (count == 0) return true;
            Class<?>[] parameters = constructor.getParameterTypes();
            for (int i = 0; i < count; i++) {
                if (!typeMatches(parameters[i], expected.parameters().get(i).value())) return false;
            }
            return true;
        }
    }
    private static boolean typeMatches(Class<?> type, String descriptor) {
        if (type.isPrimitive()) {
            if (descriptor.length() != 1) return false;
            char code = descriptor.charAt(0);
            if (type == void.class) return code == 'V';
            if (type == boolean.class) return code == 'Z';
            if (type == byte.class) return code == 'B';
            if (type == char.class) return code == 'C';
            if (type == short.class) return code == 'S';
            if (type == int.class) return code == 'I';
            if (type == long.class) return code == 'J';
            if (type == float.class) return code == 'F';
            return code == 'D';
        }
        String name = type.getName();
        int nameLen = name.length();
        if (type.isArray()) {
            if (descriptor.length() != nameLen) return false;
            for (int i = 0; i < nameLen; i++) {
                char nc = name.charAt(i);
                if ((nc == '.' ? '/' : nc) != descriptor.charAt(i)) return false;
            }
            return true;
        }
        if (descriptor.length() != nameLen + 2 || descriptor.charAt(0) != 'L' || descriptor.charAt(nameLen + 1) != ';') {
            return false;
        }
        for (int i = 0; i < nameLen; i++) {
            char nc = name.charAt(i);
            if ((nc == '.' ? '/' : nc) != descriptor.charAt(i + 1)) return false;
        }
        return true;
    }
    private static String type(Class<?> type) {
        if (type.isArray()) return type.getName().replace('.', '/');
        if (!type.isPrimitive()) return "L" + type.getName().replace('.', '/') + ";";
        if (type == void.class) return "V";
        if (type == boolean.class) return "Z";
        if (type == byte.class) return "B";
        if (type == char.class) return "C";
        if (type == short.class) return "S";
        if (type == int.class) return "I";
        if (type == long.class) return "J";
        if (type == float.class) return "F";
        return "D";
    }
    private static final class SignatureKey {
        private final MemberKind kind;
        private final String owner;
        private final String name;
        private final String returnType;
        private final String[] parameterTypes;
        private final int hash;

        private SignatureKey(MemberKind kind, String owner, String name, String returnType, String[] parameterTypes) {
            this.kind = kind;
            this.owner = owner;
            this.name = name;
            this.returnType = returnType;
            this.parameterTypes = parameterTypes;
            int result = kind.hashCode();
            result = 31 * result + owner.hashCode();
            result = 31 * result + name.hashCode();
            result = 31 * result + returnType.hashCode();
            result = 31 * result + Arrays.hashCode(parameterTypes);
            this.hash = result;
        }

        static SignatureKey of(MemberDescriptor descriptor) {
            int count = descriptor.parameters().size();
            String[] params = count == 0 ? EMPTY_STRINGS : new String[count];
            for (int i = 0; i < count; i++) params[i] = descriptor.parameters().get(i).value();
            return new SignatureKey(descriptor.kind(), descriptor.owner(), descriptor.name(),
                    descriptor.type().value(), params);
        }

        static SignatureKey of(Member member) {
            final MemberKind kind;
            final String name;
            final Class<?> result;
            final Class<?>[] parameters;
            if (member instanceof Method) {
                Method method = (Method) member;
                kind = MemberKind.METHOD;
                name = method.getName();
                result = method.getReturnType();
                parameters = method.getParameterCount() == 0 ? EMPTY_CLASSES : method.getParameterTypes();
            } else if (member instanceof Field) {
                kind = MemberKind.FIELD;
                name = member.getName();
                result = ((Field) member).getType();
                parameters = EMPTY_CLASSES;
            } else {
                Constructor<?> constructor = (Constructor<?>) member;
                kind = MemberKind.CONSTRUCTOR;
                name = "<init>";
                result = void.class;
                parameters = constructor.getParameterCount() == 0 ? EMPTY_CLASSES : constructor.getParameterTypes();
            }
            String[] params = parameters.length == 0 ? EMPTY_STRINGS : new String[parameters.length];
            for (int i = 0; i < parameters.length; i++) params[i] = type(parameters[i]);
            return new SignatureKey(kind, member.getDeclaringClass().getName(), name, type(result), params);
        }

        @Override public int hashCode() { return hash; }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SignatureKey)) return false;
            SignatureKey that = (SignatureKey) other;
            return hash == that.hash && kind == that.kind && owner.equals(that.owner)
                    && name.equals(that.name) && returnType.equals(that.returnType)
                    && Arrays.equals(parameterTypes, that.parameterTypes);
        }
    }
}
