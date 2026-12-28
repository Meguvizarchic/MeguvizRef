// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.scope;

import io.github.jichuo1.meguviz.ref.api.evidence.ResolutionReceipt;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionResult;
import io.github.jichuo1.meguviz.ref.api.result.ResolutionStatus;
import java.lang.reflect.Member;
import java.util.*;

/**
 * Result of {@link CodeScope#resolveRaw}: the same status and receipt as {@link CodeScope#resolve}, with raw members in
 * resolution order instead of scope tokens. Every member is an explicit ownership escape, like exportRaw; only
 * CodeScope creates instances.
 */
public final class RawResolution {
    private static final List<Member> EMPTY_MEMBERS = Collections.unmodifiableList(Collections.emptyList());
    private final ResolutionStatus status;
    private final List<Member> members;
    private final ResolutionReceipt receipt;
    RawResolution(ResolutionStatus status, List<Member> members, ResolutionReceipt receipt) {
        this.status = Objects.requireNonNull(status);
        this.members = members.isEmpty() ? EMPTY_MEMBERS
                : members.size() == 1 ? members
                : Collections.unmodifiableList(members);
        this.receipt = Objects.requireNonNull(receipt);
    }
    static RawResolution failed(ResolutionResult failure) { return new RawResolution(failure.status(), EMPTY_MEMBERS, failure.receipt()); }
    public ResolutionStatus status() { return status; }
    /** Unmodifiable; scope close or epoch changes do not revoke these references. */
    public List<Member> members() { return members; }
    public ResolutionReceipt receipt() { return receipt; }
}
