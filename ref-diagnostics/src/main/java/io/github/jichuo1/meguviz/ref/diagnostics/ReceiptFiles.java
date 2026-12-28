// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;

/** File primitives shared by the receipt stores. {@code label} names the file kind in rejection messages. */
final class ReceiptFiles {
    private ReceiptFiles() { }

    /** Creates the exclusively-owned store directory and drops temporary files left there by a killed process. */
    static Path openDirectory(Path directory, String temporaryPrefix) throws IOException {
        Path normalized = directory.toAbsolutePath().normalize();
        if (Files.isSymbolicLink(normalized)) throw new IOException("Store directory is a symbolic link");
        Files.createDirectories(normalized);
        Path real = normalized.toRealPath();
        deleteLeftovers(real, temporaryPrefix);
        return real;
    }

    /** Best effort: a leftover that cannot be removed costs disk space but never makes the store unusable. */
    private static void deleteLeftovers(Path directory, String temporaryPrefix) {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, temporaryPrefix + "*.tmp")) {
            for (Path file : files) {
                try {
                    if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // retried on the next open
                }
            }
        } catch (IOException | DirectoryIteratorException ignored) {
            // retried on the next open
        }
    }

    /** Returns whether the file exists, rejecting symbolic links and anything that is not a regular file. */
    static boolean existsRegular(Path file, String label) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException missing) {
            return false;
        }
        if (attributes.isSymbolicLink()) throw new IOException("Symbolic link " + label + " rejected");
        if (!attributes.isRegularFile()) throw new IOException("Non-regular " + label + " rejected");
        return true;
    }

    /** Reads the whole file into an array-backed buffer starting at index 0, or returns null when it is missing. */
    static ByteBuffer read(Path file, int maxBytes, String label) throws IOException {
        if (!existsRegular(file, label)) return null;
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long size = channel.size();
            if (size > maxBytes) throw new IOException(label + " too large");
            // One spare byte detects end of file without growing, and growth past the limit without reading further.
            ByteBuffer buffer = ByteBuffer.wrap(new byte[(int) size + 1]);
            while (true) {
                checkInterrupted();
                if (channel.read(buffer) == -1) break;
                if (buffer.hasRemaining()) continue;
                int length = buffer.position();
                if (length > maxBytes) throw new IOException(label + " too large");
                byte[] grown = Arrays.copyOf(buffer.array(), (int) Math.min(maxBytes + 1L, Math.max(length * 2L, 4096L)));
                buffer = ByteBuffer.wrap(grown, length, grown.length - length);
            }
            return ByteBuffer.wrap(buffer.array(), 0, buffer.position());
        } catch (NoSuchFileException missing) {
            return null;
        }
    }

    /** Temporary file, force, interruption check, then atomic replacement. The old target survives any failure. */
    static void replace(Path directory, Path target, byte[] content, String temporaryPrefix) throws IOException {
        Path temporary = Files.createTempFile(directory, temporaryPrefix, ".tmp");
        boolean moved = false;
        Throwable primary = null;
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                ByteBuffer bytes = ByteBuffer.wrap(content);
                while (bytes.hasRemaining()) { checkInterrupted(); channel.write(bytes); }
                channel.force(true);
            }
            checkInterrupted();
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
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

    static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("receipt IO interrupted");
    }
}
