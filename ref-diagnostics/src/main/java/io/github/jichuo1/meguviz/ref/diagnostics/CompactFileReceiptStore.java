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
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Single-file atomic snapshot ReceiptStore optimized for batched persistence (one temp file, one fsync, and one
 * atomic move per {@link #writeAll}). Rejects symlinks, non-regular files, oversized files, and corrupted snapshots.
 * The directory must be exclusively owned by one instance: every write replaces the whole snapshot with this
 * instance's entries, so a second instance or process on the same directory loses updates.
 */
public final class CompactFileReceiptStore implements ReceiptStore {
    private static final byte[] MAGIC = {'M', 'V', 'X', 'R'};
    private static final short FORMAT_VERSION = 1;
    private static final int KEY_HASH_BYTES = 32;
    private static final int ENTRY_HEADER_BYTES = KEY_HASH_BYTES + 4;
    private static final int HEADER_BYTES = 4 + 2 + 4;
    private static final int TRAILER_BYTES = 32;
    private static final int MAX_FILE_BYTES = 32 * 1024 * 1024;
    private static final String TEMPORARY_PREFIX = ".receipts-";
    private static final String LABEL = "snapshot";

    private final Path directory;
    private final Path snapshotFile;
    private final int capacity;
    private final boolean evictWhenFull;
    private Map<String, byte[]> entries = new LinkedHashMap<>(16, 0.75f, true);

    /** Creates a compact store with LRU eviction when full (recommended for long-lived app caches). */
    public CompactFileReceiptStore(Path directory, int capacity) throws IOException {
        this(directory, capacity, true);
    }

    /**
     * Creates a compact store with explicit capacity policy (LRU eviction vs fail-closed rejection). A snapshot with
     * more than {@code capacity} entries drops its eldest ones under LRU eviction and is rejected otherwise.
     */
    public CompactFileReceiptStore(Path directory, int capacity, boolean evictWhenFull) throws IOException {
        Objects.requireNonNull(directory, "directory");
        MemoryReceiptStore.validateCapacity(capacity);
        this.directory = ReceiptFiles.openDirectory(directory, TEMPORARY_PREFIX);
        this.snapshotFile = this.directory.resolve("receipts.mvxr");
        this.capacity = capacity;
        this.evictWhenFull = evictWhenFull;
        loadSnapshot();
    }

    public synchronized int size() { return entries.size(); }

    @Override public synchronized Optional<byte[]> read(String key) throws IOException {
        ReceiptFiles.checkInterrupted();
        byte[] value = entries.get(keyHashHex(key));
        return value == null ? Optional.empty() : Optional.of(value.clone());
    }

    @Override public synchronized void write(String key, byte[] record) throws IOException {
        ReceiptFiles.checkInterrupted();
        Objects.requireNonNull(record, "record");
        if (record.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
        String hash = keyHashHex(key);
        if (!entries.containsKey(hash) && !evictWhenFull && entries.size() >= capacity) {
            throw new IOException("store capacity reached");
        }
        Map<String, byte[]> next = copyAccessOrdered(entries);
        next.remove(hash);
        next.put(hash, record.clone());
        evictEldest(next);
        persist(next);
        entries = next;
    }

    @Override public synchronized void writeAll(Map<String, byte[]> records) throws IOException {
        ReceiptFiles.checkInterrupted();
        Objects.requireNonNull(records, "records");
        if (records.isEmpty()) return;
        Map<String, byte[]> staged = new LinkedHashMap<>(records.size());
        for (Map.Entry<String, byte[]> entry : records.entrySet()) {
            String hash = keyHashHex(entry.getKey());
            byte[] value = Objects.requireNonNull(entry.getValue(), "record");
            if (value.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
            staged.put(hash, value.clone());
        }
        Map<String, byte[]> next = copyAccessOrdered(entries);
        for (Map.Entry<String, byte[]> entry : staged.entrySet()) {
            next.remove(entry.getKey());
            next.put(entry.getKey(), entry.getValue());
        }
        if (!evictWhenFull && next.size() > capacity) {
            throw new IOException("store capacity reached");
        }
        evictEldest(next);
        persist(next);
        entries = next;
    }

    @Override public synchronized boolean delete(String key) throws IOException {
        ReceiptFiles.checkInterrupted();
        String hash = keyHashHex(key);
        if (!entries.containsKey(hash)) return false;
        Map<String, byte[]> next = copyAccessOrdered(entries);
        next.remove(hash);
        persist(next);
        entries = next;
        return true;
    }

    @Override public synchronized void clear() throws IOException {
        ReceiptFiles.checkInterrupted();
        boolean fileExists = ReceiptFiles.existsRegular(snapshotFile, LABEL);
        if (entries.isEmpty() && !fileExists) return;
        Map<String, byte[]> empty = new LinkedHashMap<>(16, 0.75f, true);
        persist(empty);
        entries = empty;
    }

    private static Map<String, byte[]> copyAccessOrdered(Map<String, byte[]> source) {
        Map<String, byte[]> copy = new LinkedHashMap<>(Math.max(16, source.size() * 2), 0.75f, true);
        copy.putAll(source);
        return copy;
    }

    private void evictEldest(Map<String, byte[]> map) {
        while (map.size() > capacity) map.remove(map.keySet().iterator().next());
        if (!evictWhenFull) return;
        long size = HEADER_BYTES + TRAILER_BYTES;
        for (byte[] value : map.values()) size += (long) ENTRY_HEADER_BYTES + value.length;
        for (Iterator<byte[]> eldest = map.values().iterator(); size > MAX_FILE_BYTES; ) {
            size -= (long) ENTRY_HEADER_BYTES + eldest.next().length;
            eldest.remove();
        }
    }

    private void loadSnapshot() throws IOException {
        ReceiptFiles.checkInterrupted();
        ByteBuffer content = ReceiptFiles.read(snapshotFile, MAX_FILE_BYTES, LABEL);
        if (content == null) return;
        byte[] raw = content.array();
        int rawLength = content.limit();
        if (rawLength < HEADER_BYTES + TRAILER_BYTES) throw new IOException("corrupt snapshot: truncated header");
        for (int i = 0; i < MAGIC.length; i++) {
            if (raw[i] != MAGIC[i]) throw new IOException("corrupt snapshot: invalid magic");
        }
        int payloadLen = rawLength - TRAILER_BYTES;
        byte[] expectedDigest = sha256(raw, payloadLen);
        for (int i = 0; i < TRAILER_BYTES; i++) {
            if (raw[payloadLen + i] != expectedDigest[i]) throw new IOException("corrupt snapshot: checksum mismatch");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw, 4, payloadLen - 4);
        short version = buf.getShort();
        if (version != FORMAT_VERSION) throw new IOException("unsupported snapshot format version: " + version);
        int count = buf.getInt();
        if (count < 0 || count > buf.remaining() / ENTRY_HEADER_BYTES || (!evictWhenFull && count > capacity)) {
            throw new IOException("snapshot entry count out of bounds: " + count);
        }
        Map<String, byte[]> loaded = new LinkedHashMap<>(Math.max(16, count * 2 + 1), 0.75f, true);
        byte[] keyBytes = new byte[KEY_HASH_BYTES];
        for (int i = 0; i < count; i++) {
            if (buf.remaining() < ENTRY_HEADER_BYTES) throw new IOException("corrupt snapshot: truncated entry");
            buf.get(keyBytes);
            int len = buf.getInt();
            if (len < 0 || len > BoundedJson.MAX_BYTES || buf.remaining() < len) {
                throw new IOException("corrupt snapshot: invalid record length");
            }
            byte[] value = new byte[len];
            buf.get(value);
            if (loaded.put(CodeIdentities.hex(keyBytes), value) != null) throw new IOException("corrupt snapshot: duplicate key");
        }
        if (buf.hasRemaining()) throw new IOException("corrupt snapshot: trailing data");
        // Snapshots are written eldest first, so this drops the least recently used entries.
        evictEldest(loaded);
        entries = loaded;
    }

    private void persist(Map<String, byte[]> snapshot) throws IOException {
        ReceiptFiles.checkInterrupted();
        ReceiptFiles.existsRegular(snapshotFile, LABEL);
        long payloadSize = HEADER_BYTES;
        for (byte[] value : snapshot.values()) payloadSize += (long) ENTRY_HEADER_BYTES + value.length;
        if (payloadSize + TRAILER_BYTES > MAX_FILE_BYTES) throw new IOException("snapshot too large");
        ByteBuffer out = ByteBuffer.allocate((int) (payloadSize + TRAILER_BYTES));
        out.put(MAGIC);
        out.putShort(FORMAT_VERSION);
        out.putInt(snapshot.size());
        for (Map.Entry<String, byte[]> entry : snapshot.entrySet()) {
            out.put(unhex(entry.getKey()));
            byte[] value = entry.getValue();
            out.putInt(value.length);
            out.put(value);
        }
        out.put(sha256(out.array(), (int) payloadSize));
        ReceiptFiles.replace(directory, snapshotFile, out.array(), TEMPORARY_PREFIX);
    }

    private static String keyHashHex(String key) {
        MemoryReceiptStore.validateKey(key);
        return CodeIdentities.sha256(key.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] sha256(byte[] data, int length) {
        MessageDigest digest = CodeIdentities.digest();
        digest.update(data, 0, length);
        return digest.digest();
    }

    private static byte[] unhex(String hex) {
        if (hex == null || hex.length() != KEY_HASH_BYTES * 2) throw new IllegalArgumentException("invalid key hash");
        byte[] out = new byte[KEY_HASH_BYTES];
        for (int i = 0; i < KEY_HASH_BYTES; i++) {
            int hi = hexDigit(hex.charAt(i * 2));
            int lo = hexDigit(hex.charAt(i * 2 + 1));
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("invalid key hash");
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static int hexDigit(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        return -1;
    }
}
