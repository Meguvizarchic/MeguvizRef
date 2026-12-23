// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.result;

import java.util.Objects;

/** Completeness is limited to the named visible universe, never a physical-existence proof. */
public final class Coverage {
    private final String universe;
    private final boolean complete;
    private final int inspected;
    private final String reason;
    public Coverage(String universe, boolean complete, int inspected, String reason) {
        this.universe = Objects.requireNonNull(universe); this.complete = complete;
        if (inspected < 0) throw new IllegalArgumentException("inspected");
        this.inspected = inspected; this.reason = Objects.requireNonNull(reason);
    }
    public String universe() { return universe; }
    public boolean complete() { return complete; }
    public int inspected() { return inspected; }
    public String reason() { return reason; }
}
