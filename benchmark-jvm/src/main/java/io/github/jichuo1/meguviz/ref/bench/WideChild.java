// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.bench;

/** Two-level hierarchy (WideChild -> WideTarget -> Object) for SUPERCLASSES walks. */
public class WideChild extends WideTarget {
    public int childValue;
    public int child(int a) { return a + childValue; }
    @Override public int sum(int a, int b) { return a - b; }
}
