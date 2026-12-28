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
                Member[] domain = ReflectionResolver.members(current, query);
                for (Member member : domain) {
                    if (Thread.currentThread().isInterrupted() || ++inspected > query.candidateBudget()) return null;
                    if (!ReflectionResolver.cheapMatches(member, query)) continue;
                    if (query.returnClass() != null || query.returnAssignableTo() != null) {
                        Class<?> type;
                        if (member instanceof Method) type = ((Method) member).getReturnType();
                        else if (member instanceof Constructor<?>) type = void.class;
                        else type = ((Field) member).getType();
                        if (query.returnClass() != null && type != query.returnClass()) continue;
                        if (query.returnAssignableTo() != null && !query.returnAssignableTo().isAssignableFrom(type)) continue;
                    }
                    if (requiredParameters != null || argumentTypes != null) {
                        Class<?>[] parameters;
                        if (member instanceof Method) parameters = ((Method) member).getParameterTypes();
                        else if (member instanceof Constructor<?>) parameters = ((Constructor<?>) member).getParameterTypes();
                        else parameters = MethodSchema.EMPTY_CLASSES;
                        if (requiredParameters != null && !Arrays.equals(parameters, requiredParameters)) continue;
                        if (argumentTypes != null) {
                            if (parameters.length != argumentTypes.length) continue;
                            boolean compatible = true;
                            for (int i = 0; i < parameters.length; i++) if (!query.compatibility().accepts(parameters[i], argumentTypes[i])) { compatible = false; break; }
                            if (!compatible) continue;
                        }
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
