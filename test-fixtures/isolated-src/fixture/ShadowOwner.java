// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package fixture;

public final class ShadowOwner {
    public ShadowParam field;
    public ShadowParam[] arrayField;

    public ShadowOwner(ShadowParam value) { }
    public ShadowOwner(ShadowParam[] value) { }
    public ShadowParam method(ShadowParam value) { return value; }
    public ShadowParam[] arrayMethod(ShadowParam[] value) { return value; }
    public ShadowParam returns() { return null; }
    public ShadowParam[] returnsArray() { return null; }
}
