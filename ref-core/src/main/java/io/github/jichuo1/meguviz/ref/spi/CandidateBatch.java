// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.spi;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import java.util.*;

/** complete is a provider claim about its universe; runtime verification never upgrades it to global coverage. */
public final class CandidateBatch {
    private static final List<MemberDescriptor> EMPTY_CANDIDATES = Collections.unmodifiableList(Collections.emptyList());
    private final List<MemberDescriptor> candidates;
    private final String codeFingerprint, universe;
    private final boolean complete;
    public CandidateBatch(List<MemberDescriptor> candidates, String codeFingerprint, String universe, boolean complete) {
        Objects.requireNonNull(candidates, "candidates");
        if (candidates.size() > 1_000_000) throw new IllegalArgumentException("candidate limit");
        ArrayList<MemberDescriptor> copy = new ArrayList<>(candidates);
        if (copy.size() > 1_000_000) throw new IllegalArgumentException("candidate limit");
        for (MemberDescriptor candidate : copy) Objects.requireNonNull(candidate, "candidate descriptor");
        this.candidates = copy.isEmpty() ? EMPTY_CANDIDATES
                : copy.size() == 1 ? Collections.singletonList(copy.get(0))
                : Collections.unmodifiableList(copy);
        this.codeFingerprint = Objects.requireNonNull(codeFingerprint); this.universe = Objects.requireNonNull(universe); this.complete = complete;
    }
    public List<MemberDescriptor> candidates() { return candidates; }
    public String codeFingerprint() { return codeFingerprint; }
    public String universe() { return universe; }
    public boolean complete() { return complete; }
}
