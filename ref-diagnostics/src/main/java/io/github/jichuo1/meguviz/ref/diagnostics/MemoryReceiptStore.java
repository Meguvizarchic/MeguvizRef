// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.spi.ReceiptStore;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MemoryReceiptStore implements ReceiptStore {
    private final int capacity;
    private final Map<String, byte[]> records = new LinkedHashMap<>(16, 0.75f, true);
    public MemoryReceiptStore(int capacity) {
        validateCapacity(capacity);
        this.capacity = capacity;
    }
    @Override public synchronized Optional<byte[]> read(String key) {
        validateKey(key);
        byte[] bytes = records.get(key);
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }
    @Override public synchronized void write(String key, byte[] record) {
        validateKey(key);
        Objects.requireNonNull(record, "record");
        if (record.length > BoundedJson.MAX_BYTES) throw new IllegalArgumentException("record too large");
        records.put(key, record.clone());
        while (records.size() > capacity) records.remove(records.keySet().iterator().next());
    }
    @Override public synchronized boolean delete(String key) {
        validateKey(key);
        return records.remove(key) != null;
    }
    @Override public synchronized void clear() {
        records.clear();
    }
    @Override public synchronized void writeAll(Map<String, byte[]> batch) {
        Objects.requireNonNull(batch, "records");
        Map<String, byte[]> validated = new LinkedHashMap<>(batch.size());
        for (Map.Entry<String, byte[]> entry : batch.entrySet()) {
            String key = entry.getKey();
            byte[] value = entry.getValue();
            validateKey(key);
            Objects.requireNonNull(value, "record");
            if (value.length > BoundedJson.MAX_BYTES) throw new IllegalArgumentException("record too large");
            validated.put(key, value.clone());
        }
        records.putAll(validated);
        while (records.size() > capacity) records.remove(records.keySet().iterator().next());
    }
    static void validateCapacity(int capacity) {
        if (capacity < 1 || capacity > 10000) throw new IllegalArgumentException("capacity");
    }
    static void validateKey(String key) {
        if (key == null || key.isEmpty() || key.length() > 4096) throw new IllegalArgumentException("key");
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (++i >= key.length() || !Character.isLowSurrogate(key.charAt(i))) {
                    throw new IllegalArgumentException("key");
                }
            } else if (Character.isLowSurrogate(c)) {
                throw new IllegalArgumentException("key");
            }
        }
    }
}
