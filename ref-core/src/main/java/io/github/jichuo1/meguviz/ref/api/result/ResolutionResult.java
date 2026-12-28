// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.result;

import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import java.util.*;

public final class ResolutionResult {
    private static final List<ResolvedMember> EMPTY_MEMBERS = Collections.unmodifiableList(Collections.emptyList());
    private final ResolutionStatus status;
    private final List<ResolvedMember> members;
    private final ResolutionReceipt receipt;
    public ResolutionResult(ResolutionStatus status, List<ResolvedMember> members, ResolutionReceipt receipt) {
        this.status = Objects.requireNonNull(status);
        int count = members.size();
        if (count == 0) this.members = EMPTY_MEMBERS;
        else if (count == 1) this.members = Collections.singletonList(Objects.requireNonNull(members.get(0)));
        else {
            ArrayList<ResolvedMember> copy = new ArrayList<>(members);
            for (ResolvedMember member : copy) Objects.requireNonNull(member);
            this.members = Collections.unmodifiableList(copy);
        }
        this.receipt = Objects.requireNonNull(receipt);
    }
    public ResolutionStatus status() { return status; }
    public List<ResolvedMember> members() { return members; }
    public ResolutionReceipt receipt() { return receipt; }
    public ResolvedMember requireSingle() {
        if (status != ResolutionStatus.RESOLVED || members.size() != 1) throw new ResolutionException(status, receipt.reason());
        return members.get(0);
    }
}
