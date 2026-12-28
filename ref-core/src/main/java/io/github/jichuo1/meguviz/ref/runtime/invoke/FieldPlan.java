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
    public boolean getBoolean(Object receiver) throws IllegalAccessException { return scope.getBooleanField(member, receiver); }
    public void setBoolean(Object receiver, boolean value) throws IllegalAccessException { scope.setBooleanField(member, receiver, value); }
    public byte getByte(Object receiver) throws IllegalAccessException { return scope.getByteField(member, receiver); }
    public void setByte(Object receiver, byte value) throws IllegalAccessException { scope.setByteField(member, receiver, value); }
    public char getChar(Object receiver) throws IllegalAccessException { return scope.getCharField(member, receiver); }
    public void setChar(Object receiver, char value) throws IllegalAccessException { scope.setCharField(member, receiver, value); }
    public short getShort(Object receiver) throws IllegalAccessException { return scope.getShortField(member, receiver); }
    public void setShort(Object receiver, short value) throws IllegalAccessException { scope.setShortField(member, receiver, value); }
    public int getInt(Object receiver) throws IllegalAccessException { return scope.getIntField(member, receiver); }
    public void setInt(Object receiver, int value) throws IllegalAccessException { scope.setIntField(member, receiver, value); }
    public long getLong(Object receiver) throws IllegalAccessException { return scope.getLongField(member, receiver); }
    public void setLong(Object receiver, long value) throws IllegalAccessException { scope.setLongField(member, receiver, value); }
    public float getFloat(Object receiver) throws IllegalAccessException { return scope.getFloatField(member, receiver); }
    public void setFloat(Object receiver, float value) throws IllegalAccessException { scope.setFloatField(member, receiver, value); }
    public double getDouble(Object receiver) throws IllegalAccessException { return scope.getDoubleField(member, receiver); }
    public void setDouble(Object receiver, double value) throws IllegalAccessException { scope.setDoubleField(member, receiver, value); }
}
