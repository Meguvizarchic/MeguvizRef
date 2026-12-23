// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.runtime.resolve;

import io.github.jichuo1.meguviz.ref.api.descriptor.*;
import io.github.jichuo1.meguviz.ref.api.query.*;
import java.lang.reflect.*;
import java.util.*;

/** Independent cold-path visible-domain replay. A provider's complete flag alone is never a uniqueness proof. */
final class ProviderCoverageVerifier {
    static Verification verify(QuerySpec query, Class<?> owner, Set<Member> provided) {
        Set<Member> expected = new HashSet<>();
        Member first = null;
        Class<?>[] requiredParameters = query.parameterClasses(), argumentTypes = query.argumentClasses();
        int depth = 0, inspected = 0;
        try {
            for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
                if (++depth > query.depthLimit()) return null;
                boolean javaPublic = query.hierarchy() == Hierarchy.JAVA_PUBLIC;
                Member[] domain;
                if (query.kind() == MemberKind.METHOD) domain = javaPublic ? current.getMethods() : current.getDeclaredMethods();
                else if (query.kind() == MemberKind.FIELD) domain = javaPublic ? current.getFields() : current.getDeclaredFields();
                else domain = current.getDeclaredConstructors();
                for (Member member : domain) {
                    if (Thread.currentThread().isInterrupted() || ++inspected > query.candidateBudget()) return null;
                    String name = member instanceof Constructor<?> ? "<init>" : member.getName();
                    if (query.name() != null && !query.name().equals(name)) continue;
                    if (query.staticOnly() != null && query.staticOnly() != Modifier.isStatic(member.getModifiers())) continue;
                    if (query.synthetic() != null && query.synthetic() != member.isSynthetic()) continue;
                    if (query.bridge() != null && query.bridge() != (member instanceof Method && ((Method) member).isBridge())) continue;
                    if (query.parameterCount() >= 0) {
                        int count = member instanceof Method ? ((Method) member).getParameterCount()
                                : member instanceof Constructor<?> ? ((Constructor<?>) member).getParameterCount() : 0;
                        if (count != query.parameterCount()) continue;
                    }
                    Class<?>[] parameters;
                    Class<?> type;
                    if (member instanceof Method) { parameters = ((Method) member).getParameterTypes(); type = ((Method) member).getReturnType(); }
                    else if (member instanceof Constructor<?>) { parameters = ((Constructor<?>) member).getParameterTypes(); type = void.class; }
                    else { parameters = new Class<?>[0]; type = ((Field) member).getType(); }
                    if (requiredParameters != null && !Arrays.equals(parameters, requiredParameters)) continue;
                    if (query.returnClass() != null && type != query.returnClass()) continue;
                    if (argumentTypes != null) {
                        if (parameters.length != argumentTypes.length) continue;
                        boolean compatible = true;
                        for (int i = 0; i < parameters.length; i++) if (!query.compatibility().accepts(parameters[i], argumentTypes[i])) { compatible = false; break; }
                        if (!compatible) continue;
                    }
                    if (query.exactDescriptor() != null && !query.exactDescriptor().equals(MemberDescriptor.from(member))) continue;
                    if (expected.add(member) && first == null) first = member;
                }
                if (query.hierarchy() != Hierarchy.SUPERCLASSES) break;
            }
        } catch (LinkageError | SecurityException failure) { return null; }
        return expected.equals(provided) ? new Verification(first) : null;
    }
    static final class Verification {
        final Member first;
        Verification(Member first) { this.first = first; }
    }
}
