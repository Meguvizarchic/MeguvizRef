package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.spi.ReceiptStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/** An exclusively-owned store directory. Atomic replacement is required, never silently downgraded. */
public final class FileReceiptStore implements ReceiptStore {
    private final Path directory;
    private final int capacity;
    private int knownCount = -1;
    public FileReceiptStore(Path directory, int capacity) throws IOException {
        MemoryReceiptStore.validateCapacity(capacity);
        Path normalized = directory.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) throw new IOException("Store directory is a symbolic link");
        Files.createDirectories(normalized);
        this.directory = normalized.toRealPath();
        this.capacity = capacity;
    }
    @Override public synchronized Optional<byte[]> read(String key) throws IOException {
        Path file = path(key);
        checkInterrupted();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = channel.size();
            if (size > BoundedJson.MAX_BYTES) throw new IOException("record too large");
            int initial = (int) Math.min(BoundedJson.MAX_BYTES + 1L, size + 1L);
            ByteBuffer buffer = ByteBuffer.allocate(initial);
            ByteArrayOutputStream overflow = null;
            while (true) {
                checkInterrupted();
                int read = channel.read(buffer);
                if (read == -1) break;
                if (read == 0) continue;
                if (overflow != null) {
                    if (overflow.size() + buffer.position() > BoundedJson.MAX_BYTES) {
                        throw new IOException("record too large");
                    }
                    overflow.write(buffer.array(), 0, buffer.position());
                    buffer.clear();
                } else if (!buffer.hasRemaining()) {
                    if (buffer.position() > BoundedJson.MAX_BYTES) throw new IOException("record too large");
                    overflow = new ByteArrayOutputStream(Math.min(BoundedJson.MAX_BYTES, Math.max(buffer.position() * 2, 4096)));
                    overflow.write(buffer.array(), 0, buffer.position());
                    int nextChunk = Math.min(BoundedJson.MAX_BYTES - overflow.size() + 1, Math.max(buffer.capacity(), 4096));
                    if (buffer.capacity() < nextChunk) {
                        buffer = ByteBuffer.allocate(nextChunk);
                    } else {
                        buffer.clear();
                    }
                }
            }
            if (overflow != null) return Optional.of(overflow.toByteArray());
            if (buffer.position() > BoundedJson.MAX_BYTES) throw new IOException("record too large");
            return Optional.of(Arrays.copyOf(buffer.array(), buffer.position()));
        } catch (NoSuchFileException missing) {
            return Optional.empty();
        }
    }
    @Override public synchronized void write(String key, byte[] record) throws IOException {
        Path target = path(key);
        Objects.requireNonNull(record, "record");
        if (record.length > BoundedJson.MAX_BYTES) throw new IOException("record too large");
        checkInterrupted();
        boolean exists;
        try {
            BasicFileAttributes attrs = Files.readAttributes(target, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isSymbolicLink()) throw new IOException("Symbolic link record rejected");
            if (!attrs.isRegularFile()) throw new IOException("Non-regular record rejected");
            exists = true;
        } catch (NoSuchFileException missing) {
            exists = false;
        }
        if (!exists && (knownCount < 0 || knownCount >= capacity)) {
            int count = 0;
            try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.json")) {
                for (Path ignored : files) {
                    if (++count >= capacity) {
                        knownCount = count;
                        throw new IOException("store capacity reached");
                    }
                }
            }
            knownCount = count;
        }
        Path temporary = Files.createTempFile(directory, ".receipt-", ".tmp");
        boolean moved = false;
        Throwable primary = null;
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(record.clone());
                while (bytes.hasRemaining()) { checkInterrupted(); channel.write(bytes); }
                channel.force(true);
            }
            checkInterrupted();
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            moved = true;
            if (!exists && knownCount >= 0) knownCount++;
        } catch (Throwable t) {
            primary = t;
            throw t;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (Throwable cleanup) {
                    if (primary != null) primary.addSuppressed(cleanup);
                    else throw cleanup;
                }
            }
        }
    }
    private Path path(String key) {
        MemoryReceiptStore.validateKey(key);
        return directory.resolve(CodeIdentities.sha256(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".json");
    }
    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("receipt IO interrupted");
    }
}
