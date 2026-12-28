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
import java.util.Objects;

public final class FieldPlan {
    private final CodeScope scope;
    private final ResolvedMember member;
    public FieldPlan(CodeScope scope, ResolvedMember member) {
        this.scope = Objects.requireNonNull(scope, "scope");
        this.member = Objects.requireNonNull(member, "member");
        if (member.descriptor().kind() != MemberKind.FIELD) throw new IllegalArgumentException("wrong member kind");
    }
    public MemberDescriptor descriptor() { return member.descriptor(); }
    public Object get(Object receiver) throws IllegalAccessException { return scope.getField(member, receiver); }
    public void set(Object receiver, Object value) throws IllegalAccessException { scope.setField(member, receiver, value); }
}
