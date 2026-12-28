// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.spi.ReceiptStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Single-file atomic snapshot ReceiptStore optimized for batched persistence (one temp file, one fsync, and one
 * atomic move per {@link #writeAll}). Rejects symlinks, non-regular files, oversized files, and corrupted snapshots.
 */
public final class CompactFileReceiptStore implements ReceiptStore {
    private static final byte[] MAGIC = {'M', 'V', 'X', 'R'};
    private static final short FORMAT_VERSION = 1;
    private static final int KEY_HASH_BYTES = 32;
    private static final int HEADER_BYTES = 4 + 2 + 4;
    private static final int TRAILER_BYTES = 32;
    private static final int MAX_FILE_BYTES = 32 * 1024 * 1024;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final Path directory;
    private final Path snapshotFile;
    private final int capacity;
    private final boolean evictWhenFull;
    private Map<String, byte[]> entries = new LinkedHashMap<>(16, 0.75f, true);

    /** Creates a compact store with LRU eviction when full (recommended for long-lived app caches). */
    public CompactFileReceiptStore(Path directory, int capacity) throws IOException {
        this(directory, capacity, true);
    }

    /** Creates a compact store with explicit capacity policy (LRU eviction vs fail-closed rejection). */
    public CompactFileReceiptStore(Path directory, int capacity, boolean evictWhenFull) throws IOException {
        Objects.requireNonNull(directory, "directory");
        MemoryReceiptStore.validateCapacity(capacity);
        Path normalized = directory.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) throw new IOException("Store directory is a symbolic link");
        Files.createDirectories(normalized);
        this.directory = normalized.toRealPath();
        this.snapshotFile = this.directory.resolve("receipts.mvxr");
        this.capacity = capacity;
        this.evictWhenFull = evictWhenFull;
        loadSnapshot();
    }

    public synchronized int size() { return entries.size(); }

    @Override public synchronized Optional<byte[]> read(String key) throws IOException {
        checkInterrupted();
        byte[] value = entries.get(keyHashHex(key));
        return value == null ? Optional.empty() : Optional.of(value.clone());
    }

    @Override public synchronized void write(String key, byte[] record) throws IOException {
        checkInterrupted();
        Objects.requireNonNull(record, "record");
        if (record.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
        String hash = keyHashHex(key);
        if (!entries.containsKey(hash) && !evictWhenFull && entries.size() >= capacity) {
            throw new IOException("store capacity reached");
        }
        Map<String, byte[]> next = copyAccessOrdered(entries);
        next.remove(hash);
        next.put(hash, record.clone());
        while (next.size() > capacity) next.remove(next.keySet().iterator().next());
        persist(next);
        entries = next;
    }

    @Override public synchronized void writeAll(Map<String, byte[]> records) throws IOException {
        checkInterrupted();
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
        while (next.size() > capacity) next.remove(next.keySet().iterator().next());
        persist(next);
        entries = next;
    }

    @Override public synchronized boolean delete(String key) throws IOException {
        checkInterrupted();
        String hash = keyHashHex(key);
        if (!entries.containsKey(hash)) return false;
        Map<String, byte[]> next = copyAccessOrdered(entries);
        next.remove(hash);
        persist(next);
        entries = next;
        return true;
    }

    @Override public synchronized void clear() throws IOException {
        checkInterrupted();
        boolean fileExists;
        try {
            BasicFileAttributes attrs = Files.readAttributes(snapshotFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) throw new IOException("Symbolic link snapshot rejected");
            if (!attrs.isRegularFile()) throw new IOException("Non-regular snapshot rejected");
            fileExists = true;
        } catch (NoSuchFileException missing) {
            fileExists = false;
        }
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

    private void loadSnapshot() throws IOException {
        checkInterrupted();
        try {
            BasicFileAttributes attrs = Files.readAttributes(snapshotFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) throw new IOException("Symbolic link snapshot rejected");
            if (!attrs.isRegularFile()) throw new IOException("Non-regular snapshot rejected");
        } catch (NoSuchFileException missing) {
            return;
        }
        final byte[] raw;
        final int rawLength;
        try (FileChannel channel = FileChannel.open(snapshotFile, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long fileSize = channel.size();
            if (fileSize < 0 || fileSize > MAX_FILE_BYTES) throw new IOException("snapshot too large");
            int initial = (int) Math.min(MAX_FILE_BYTES + 1L, fileSize + 1L);
            ByteBuffer buffer = ByteBuffer.allocate(Math.max(initial, 64));
            ByteArrayOutputStream overflow = null;
            while (true) {
                checkInterrupted();
                int n = channel.read(buffer);
                if (n == -1) break;
                if (n == 0) continue;
                if (overflow != null) {
                    if (overflow.size() + buffer.position() > MAX_FILE_BYTES) throw new IOException("snapshot too large");
                    overflow.write(buffer.array(), 0, buffer.position());
                    buffer.clear();
                } else if (!buffer.hasRemaining()) {
                    if (buffer.position() > MAX_FILE_BYTES) throw new IOException("snapshot too large");
                    overflow = new ByteArrayOutputStream(Math.min(MAX_FILE_BYTES, Math.max(buffer.position() * 2, 4096)));
                    overflow.write(buffer.array(), 0, buffer.position());
                    int nextChunk = Math.min(MAX_FILE_BYTES - overflow.size() + 1, Math.max(buffer.capacity(), 4096));
                    if (buffer.capacity() < nextChunk) buffer = ByteBuffer.allocate(nextChunk);
                    else buffer.clear();
                }
            }
            if (overflow != null) {
                raw = overflow.toByteArray();
                rawLength = raw.length;
            } else {
                if (buffer.position() > MAX_FILE_BYTES) throw new IOException("snapshot too large");
                raw = buffer.array();
                rawLength = buffer.position();
            }
        } catch (NoSuchFileException missing) {
            return;
        }
        if (rawLength < HEADER_BYTES + TRAILER_BYTES) throw new IOException("corrupt snapshot: truncated header");
        for (int i = 0; i < MAGIC.length; i++) {
            if (raw[i] != MAGIC[i]) throw new IOException("corrupt snapshot: invalid magic");
        }
        int payloadLen = rawLength - TRAILER_BYTES;
        byte[] expectedDigest = sha256(raw, 0, payloadLen);
        for (int i = 0; i < TRAILER_BYTES; i++) {
            if (raw[payloadLen + i] != expectedDigest[i]) throw new IOException("corrupt snapshot: checksum mismatch");
        }
        ByteBuffer buf = ByteBuffer.wrap(raw, 4, payloadLen - 4);
        short version = buf.getShort();
        if (version != FORMAT_VERSION) throw new IOException("unsupported snapshot format version: " + version);
        int count = buf.getInt();
        if (count < 0 || count > capacity) throw new IOException("snapshot entry count out of bounds: " + count);
        Map<String, byte[]> loaded = new LinkedHashMap<>(Math.max(16, count * 2 + 1), 0.75f, true);
        byte[] keyBytes = new byte[KEY_HASH_BYTES];
        for (int i = 0; i < count; i++) {
            if (buf.remaining() < KEY_HASH_BYTES + 4) throw new IOException("corrupt snapshot: truncated entry");
            buf.get(keyBytes);
            int len = buf.getInt();
            if (len < 0 || len > BoundedJson.MAX_BYTES || buf.remaining() < len) {
                throw new IOException("corrupt snapshot: invalid record length");
            }
            byte[] value = new byte[len];
            buf.get(value);
            String keyHex = hex(keyBytes);
            if (loaded.put(keyHex, value) != null) throw new IOException("corrupt snapshot: duplicate key");
        }
        if (buf.hasRemaining()) throw new IOException("corrupt snapshot: trailing data");
        entries = loaded;
    }

    private void persist(Map<String, byte[]> snapshot) throws IOException {
        checkInterrupted();
        try {
            BasicFileAttributes attrs = Files.readAttributes(snapshotFile, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) throw new IOException("Symbolic link snapshot rejected");
            if (!attrs.isRegularFile()) throw new IOException("Non-regular snapshot rejected");
        } catch (NoSuchFileException ignored) {
            // new snapshot file
        }
        long payloadSize = HEADER_BYTES;
        for (byte[] value : snapshot.values()) payloadSize += KEY_HASH_BYTES + 4L + value.length;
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
        byte[] digest = sha256(out.array(), 0, (int) payloadSize);
        out.put(digest);
        out.flip();

        Path temporary = Files.createTempFile(directory, ".receipts-", ".tmp");
        boolean moved = false;
        Throwable primary = null;
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                while (out.hasRemaining()) {
                    checkInterrupted();
                    channel.write(out);
                }
                channel.force(true);
            }
            checkInterrupted();
            Files.move(temporary, snapshotFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
        } catch (Throwable failure) {
            primary = failure;
            throw failure;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (Throwable cleanup) {
                    if (primary != null && primary != cleanup) primary.addSuppressed(cleanup);
                    else if (primary == null) throw cleanup;
                }
            }
        }
    }

    private static String keyHashHex(String key) {
        MemoryReceiptStore.validateKey(key);
        return CodeIdentities.sha256(key.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] sha256(byte[] data, int offset, int length) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(data, offset, length);
            return md.digest();
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String hex(byte[] bytes) {
        char[] chars = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xff;
            chars[i * 2] = HEX[b >>> 4];
            chars[i * 2 + 1] = HEX[b & 0x0f];
        }
        return new String(chars);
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

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("receipt IO interrupted");
    }
}
