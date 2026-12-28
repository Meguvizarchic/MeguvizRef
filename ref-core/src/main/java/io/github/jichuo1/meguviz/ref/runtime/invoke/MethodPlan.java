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
    private static final Object[] EMPTY_ARGS = new Object[0];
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
    /** Zero-argument call without varargs array allocation. */
    public Object call0(Object receiver) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, receiver, EMPTY_ARGS); }
    /** Single-argument call that avoids Java/Kotlin varargs {@code null} ambiguity. */
    public Object call1(Object receiver, Object arg0) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, receiver, new Object[]{arg0}); }
    /** Two-argument call without varargs overload ambiguity. */
    public Object call2(Object receiver, Object arg0, Object arg1) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, receiver, new Object[]{arg0, arg1}); }
    /** Static-method shortcut equivalent to {@code call(null, arguments)}. */
    public Object callStatic(Object... arguments) throws IllegalAccessException, InvocationTargetException { return scope.invokeMethod(member, null, arguments); }
}
