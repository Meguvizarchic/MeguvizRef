// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.diagnostics;

import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

public final class CodeIdentities {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private CodeIdentities() { }
    /** Hashes immutable artifacts; the owner must synchronize code-set changes and advance CodeScope epochs. */
    public static CodeIdentity hashFiles(Map<String, Path> files, String loadingConfiguration, String ruleVersion) throws IOException {
        Objects.requireNonNull(files, "files");
        if (files.isEmpty() || files.size() > 1024) throw new IllegalArgumentException("artifacts");
        bounded(loadingConfiguration, "loadingConfiguration");
        bounded(ruleVersion, "ruleVersion");
        Map<String, Path> ordered = new TreeMap<>();
        for (Map.Entry<String, Path> entry : files.entrySet()) {
            String key = bounded(entry.getKey(), "artifact name");
            Path path = Objects.requireNonNull(entry.getValue(), "artifact path");
            ordered.put(key, path);
            if (ordered.size() > 1024) throw new IllegalArgumentException("artifacts");
        }
        if (ordered.isEmpty()) throw new IllegalArgumentException("artifacts");
        Map<String, String> hashes = new TreeMap<>();
        MessageDigest digest = digest();
        byte[] buffer = new byte[65536];
        for (Map.Entry<String, Path> file : ordered.entrySet()) {
            checkInterrupted();
            try (InputStream input = Files.newInputStream(file.getValue())) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkInterrupted();
                    digest.update(buffer, 0, count);
                }
            }
            hashes.put(file.getKey(), hex(digest.digest()));
        }
        checkInterrupted();
        return CodeIdentity.strong(hashes, loadingConfiguration, ruleVersion);
    }
    static String sha256(byte[] input) { return hex(digest().digest(input)); }
    private static String bounded(String text, String name) {
        Objects.requireNonNull(text, name);
        if (text.isEmpty() || text.length() > 4096) throw new IllegalArgumentException(name + " size");
        return text;
    }
    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("identity hashing interrupted");
    }
    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) { result[i * 2] = HEX[(bytes[i] & 255) >>> 4]; result[i * 2 + 1] = HEX[bytes[i] & 15]; }
        return new String(result);
    }
}
