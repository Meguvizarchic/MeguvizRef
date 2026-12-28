// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.spi;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Optional portable storage. Implementations must bound keys, records and capacity. */
public interface ReceiptStore {
    Optional<byte[]> read(String key) throws IOException;
    void write(String key, byte[] record) throws IOException;
    /** Removes the record for {@code key}, returning {@code true} if an entry existed. */
    default boolean delete(String key) throws IOException {
        throw new UnsupportedOperationException("delete not supported");
    }
    /** Removes all records currently stored in this store. */
    default void clear() throws IOException {
        throw new UnsupportedOperationException("clear not supported");
    }
    /** Writes all entries in {@code records}; batch-capable stores override this to coalesce persistence. */
    default void writeAll(Map<String, byte[]> records) throws IOException {
        Objects.requireNonNull(records, "records");
        for (Map.Entry<String, byte[]> entry : records.entrySet()) {
            write(entry.getKey(), entry.getValue());
        }
    }
}
