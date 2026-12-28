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

public final class ConstructorPlan {
    private static final Object[] EMPTY_ARGS = new Object[0];
    private final CodeScope scope;
    private final ResolvedMember member;
    public ConstructorPlan(CodeScope scope, ResolvedMember member) {
        this.scope = Objects.requireNonNull(scope, "scope");
        this.member = Objects.requireNonNull(member, "member");
        if (member.descriptor().kind() != MemberKind.CONSTRUCTOR) throw new IllegalArgumentException("wrong member kind");
    }
    public MemberDescriptor descriptor() { return member.descriptor(); }
    public Object newInstance(Object[] arguments) throws IllegalAccessException, InvocationTargetException, InstantiationException { return scope.construct(member, arguments); }
    /** Varargs form of {@link #newInstance}, with Constructor.newInstance's array convention. */
    public Object create(Object... arguments) throws IllegalAccessException, InvocationTargetException, InstantiationException { return scope.construct(member, arguments); }
    /** Zero-argument construction without varargs array allocation. */
    public Object create0() throws IllegalAccessException, InvocationTargetException, InstantiationException { return scope.construct(member, EMPTY_ARGS); }
    /** Single-argument construction that avoids Java/Kotlin varargs {@code null} ambiguity. */
    public Object create1(Object arg0) throws IllegalAccessException, InvocationTargetException, InstantiationException { return scope.construct(member, new Object[]{arg0}); }
}
