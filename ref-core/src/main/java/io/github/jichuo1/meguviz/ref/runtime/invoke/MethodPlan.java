// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.runtime.invoke;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.descriptor.MemberKind;
import io.github.jichuo1.meguviz.ref.api.result.ResolvedMember;
import io.github.jichuo1.meguviz.ref.scope.CodeScope;
import java.lang.reflect.InvocationTargetException;
import java.util.Objects;

public final class MethodPlan {
    private final CodeScope scope;
    private final ResolvedMember member;
    public MethodPlan(CodeScope scope, ResolvedMember member) {
        this.scope = Objects.requireNonNull(scope, "scope");
        this.member = Objects.requireNonNull(member, "member");
        if (member.descriptor().kind() != MemberKind.METHOD) throw new IllegalArgumentException("wrong member kind");
    }
    public MemberDescriptor descriptor() { return member.descriptor(); }
    public Object invoke(Object receiver, Object[] arguments) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, receiver, arguments); }
    /** Varargs form of {@link #invoke}, with Method.invoke's array convention; same conversion and exceptions. */
    public Object call(Object receiver, Object... arguments) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, receiver, arguments); }
}
