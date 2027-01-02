// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.evidence;

import io.github.jichuo1.meguviz.ref.api.descriptor.MemberDescriptor;
import io.github.jichuo1.meguviz.ref.api.query.Selection;
import io.github.jichuo1.meguviz.ref.api.result.*;
import java.util.*;

/** Diagnostic values only. Runtime identities and Throwable objects are deliberately excluded. */
public final class ResolutionReceipt {
    public static final int SCHEMA_MAJOR = 1;
    private static final List<MemberDescriptor> EMPTY_DESCRIPTORS = Collections.unmodifiableList(Collections.emptyList());
    /** Per-call runtime evidence; UNKNOWN includes owner work and reconstructed receipts. */
    public enum InterruptionOrigin { UNKNOWN, SINGLE_FLIGHT_WAITER }
    private final String querySummary, reason, causeType;
    private final Selection selection;
    private final ResolutionStatus status;
    private final Coverage coverage;
    private final List<MemberDescriptor> descriptors;
    private final InterruptionOrigin interruptionOrigin;
    public ResolutionReceipt(String querySummary, Selection selection, ResolutionStatus status, Coverage coverage, List<MemberDescriptor> descriptors, String reason, String causeType) {
        this(querySummary, selection, status, coverage, descriptors, reason, causeType, InterruptionOrigin.UNKNOWN);
    }
    public ResolutionReceipt(String querySummary, Selection selection, ResolutionStatus status, Coverage coverage, List<MemberDescriptor> descriptors, String reason, String causeType, InterruptionOrigin interruptionOrigin) {
        this.querySummary = Objects.requireNonNull(querySummary); this.selection = Objects.requireNonNull(selection);
        this.status = Objects.requireNonNull(status); this.coverage = Objects.requireNonNull(coverage);
        int count = descriptors.size();
        if (count == 0) this.descriptors = EMPTY_DESCRIPTORS;
        else if (count == 1) this.descriptors = Collections.singletonList(Objects.requireNonNull(descriptors.get(0)));
        else {
            ArrayList<MemberDescriptor> copy = new ArrayList<>(descriptors);
            for (MemberDescriptor descriptor : copy) Objects.requireNonNull(descriptor);
            this.descriptors = Collections.unmodifiableList(copy);
        }
        this.reason = Objects.requireNonNull(reason); this.causeType = causeType;
        this.interruptionOrigin = Objects.requireNonNull(interruptionOrigin);
    }
    public String querySummary() { return querySummary; }
    public Selection selection() { return selection; }
    public ResolutionStatus status() { return status; }
    public Coverage coverage() { return coverage; }
    public List<MemberDescriptor> descriptors() { return descriptors; }
    public String reason() { return reason; }
    public String causeType() { return causeType; }
    public InterruptionOrigin interruptionOrigin() { return interruptionOrigin; }
}
