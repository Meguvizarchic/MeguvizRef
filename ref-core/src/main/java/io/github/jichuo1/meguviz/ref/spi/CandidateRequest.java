// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.spi;

import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import java.util.Objects;

public final class CandidateRequest {
    private final QuerySpec query;
    private final String codeFingerprint;
    public CandidateRequest(QuerySpec query, String codeFingerprint) { this.query = Objects.requireNonNull(query); this.codeFingerprint = Objects.requireNonNull(codeFingerprint); }
    public QuerySpec query() { return query; }
    public String codeFingerprint() { return codeFingerprint; }
    public int candidateBudget() { return query.candidateBudget(); }
    public boolean isCancelled() { return Thread.currentThread().isInterrupted(); }
}
