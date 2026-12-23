// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.spi;

import java.io.IOException;
import java.util.Optional;

/** Optional portable storage. Implementations must bound keys, records and capacity. */
public interface ReceiptStore {
    Optional<byte[]> read(String key) throws IOException;
    void write(String key, byte[] record) throws IOException;
}
