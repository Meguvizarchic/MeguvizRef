// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.runtime.resolve;

import io.github.jichuo1.meguviz.ref.api.descriptor.*;
import java.lang.reflect.*;
import java.util.Objects;

/** A private signature snapshot; callers cannot mutate the stored parameter array. */
public final class MethodSchema {
    static final Class<?>[] EMPTY_CLASSES = new Class<?>[0];
    private final Member member;
    private final Class<?>[] parameters;
    private final Class<?> type;
    private final MemberDescriptor descriptor;
    public MethodSchema(Member member) {
        this.member = Objects.requireNonNull(member, "member");
        MemberKind kind;
        String name;
        if (member instanceof Method) {
            Method method = (Method) member;
            kind = MemberKind.METHOD;
            name = method.getName();
            parameters = method.getParameterCount() == 0 ? EMPTY_CLASSES : method.getParameterTypes();
            type = method.getReturnType();
        } else if (member instanceof Constructor<?>) {
            Constructor<?> constructor = (Constructor<?>) member;
            kind = MemberKind.CONSTRUCTOR;
            name = "<init>";
            parameters = constructor.getParameterCount() == 0 ? EMPTY_CLASSES : constructor.getParameterTypes();
            type = void.class;
        } else if (member instanceof Field) {
            kind = MemberKind.FIELD;
            name = member.getName();
            parameters = EMPTY_CLASSES;
            type = ((Field) member).getType();
        } else {
            throw new IllegalArgumentException("unsupported member type: " + member.getClass().getName());
        }
        // Reuse resolved runtime classes directly without a second reflection array allocation.
        descriptor = MemberDescriptor.fromClasses(kind, member.getDeclaringClass(), name, type, parameters);
    }
    public Class<?>[] parameterTypes() { return parameters.length == 0 ? EMPTY_CLASSES : parameters.clone(); }
    public Class<?> type() { return type; }
    public MemberDescriptor descriptor() { return descriptor; }
    public Member rawMember() { return member; }
    boolean parametersEqual(Class<?>[] requested) {
        if (requested.length != parameters.length) return false;
        for (int i = 0; i < parameters.length; i++) if (parameters[i] != requested[i]) return false;
        return true;
    }
    boolean argumentsMatch(Class<?>[] arguments, io.github.jichuo1.meguviz.ref.api.query.CompatibilityPolicy policy) {
        if (arguments.length != parameters.length) return false;
        for (int i = 0; i < parameters.length; i++) if (!policy.accepts(parameters[i], arguments[i])) return false;
        return true;
    }
}
