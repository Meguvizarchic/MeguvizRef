// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.spi.ReceiptStore;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** An exclusively-owned store directory. Atomic replacement is required, never silently downgraded. */
public final class FileReceiptStore implements ReceiptStore {
    private static final String TEMPORARY_PREFIX = ".receipt-";
    private static final String LABEL = "record";
    private final Path directory;
    private final int capacity;
    /** Number of records on disk, or -1 when the next new record must recount them. */
    private int knownCount = -1;
    public FileReceiptStore(Path directory, int capacity) throws IOException {
        MemoryReceiptStore.validateCapacity(capacity);
        this.directory = ReceiptFiles.openDirectory(directory, TEMPORARY_PREFIX);
        this.capacity = capacity;
    }
    @Override public synchronized Optional<byte[]> read(String key) throws IOException {
        Path file = path(key);
        ReceiptFiles.checkInterrupted();
        ByteBuffer content = ReceiptFiles.read(file, BoundedJson.MAX_BYTES, LABEL);
        return content == null ? Optional.empty() : Optional.of(Arrays.copyOf(content.array(), content.limit()));
    }
    @Override public synchronized void write(String key, byte[] record) throws IOException {
        Path target = path(key);
        Objects.requireNonNull(record, "record");
        if (record.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
        ReceiptFiles.checkInterrupted();
        boolean exists = ReceiptFiles.existsRegular(target, LABEL);
        if (!exists) requireRoom(1);
        ReceiptFiles.replace(directory, target, record, TEMPORARY_PREFIX);
        if (!exists) knownCount++;
    }
    @Override public synchronized boolean delete(String key) throws IOException {
        Path target = path(key);
        ReceiptFiles.checkInterrupted();
        if (!ReceiptFiles.existsRegular(target, LABEL)) return false;
        boolean deleted = Files.deleteIfExists(target);
        if (deleted && knownCount > 0) knownCount--;
        return deleted;
    }
    @Override public synchronized void clear() throws IOException {
        ReceiptFiles.checkInterrupted();
        knownCount = -1;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path entry : files) {
                ReceiptFiles.checkInterrupted();
                if (ReceiptFiles.existsRegular(entry, LABEL)) Files.deleteIfExists(entry);
            }
        }
        knownCount = 0;
    }
    /** Validates every record and the capacity first; an I/O failure afterwards can leave earlier records written. */
    @Override public synchronized void writeAll(Map<String, byte[]> records) throws IOException {
        Objects.requireNonNull(records, "records");
        ReceiptFiles.checkInterrupted();
        if (records.isEmpty()) return;
        Map<String, byte[]> validated = new LinkedHashMap<>(records.size());
        Set<Path> newTargets = new HashSet<>();
        for (Map.Entry<String, byte[]> entry : records.entrySet()) {
            String key = entry.getKey();
            byte[] value = entry.getValue();
            Path target = path(key);
            Objects.requireNonNull(value, "record");
            if (value.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
            if (!ReceiptFiles.existsRegular(target, LABEL)) {
                newTargets.add(target);
                if (newTargets.size() > capacity) throw new IOException("store capacity reached");
            }
            validated.put(key, value.clone());
        }
        if (!newTargets.isEmpty()) requireRoom(newTargets.size());
        for (Map.Entry<String, byte[]> entry : validated.entrySet()) write(entry.getKey(), entry.getValue());
    }
    /** Recounts when the count is unknown or looks full; a rejection forgets the count because the scan stops early. */
    private void requireRoom(int incoming) throws IOException {
        if (knownCount >= 0 && (long) knownCount + incoming <= capacity) return;
        knownCount = -1;
        int count = 0;
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path ignored : files) {
                if ((long) ++count + incoming > capacity) throw new IOException("store capacity reached");
            }
        }
        knownCount = count;
    }
    private Path path(String key) {
        MemoryReceiptStore.validateKey(key);
        return directory.resolve(CodeIdentities.sha256(key.getBytes(StandardCharsets.UTF_8)) + ".json");
    }
}
