// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.api.evidence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;

/** Portable content identity. Callers must cover the entire effective code set and loading configuration. */
public final class CodeIdentity {
    public enum Strength { STRONG, WEAK, UNVERIFIED }
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private final Strength strength;
    private final SortedMap<String, String> artifacts;
    private final String loadingConfiguration;
    private final String ruleVersion;
    private final String fingerprint;

    private CodeIdentity(Strength strength, Map<String, String> artifacts,
                         String loadingConfiguration, String ruleVersion) {
        this.strength = Objects.requireNonNull(strength);
        this.loadingConfiguration = bounded(loadingConfiguration, "loadingConfiguration");
        this.ruleVersion = bounded(ruleVersion, "ruleVersion");
        if (artifacts.size() > 1024 || (strength == Strength.STRONG && artifacts.isEmpty()))
            throw new IllegalArgumentException("Invalid artifact count");
        TreeMap<String, String> copy = new TreeMap<>();
        for (Map.Entry<String, String> entry : artifacts.entrySet()) {
            String key = bounded(entry.getKey(), "artifact name");
            String value = bounded(entry.getValue(), "artifact identity");
            if (strength == Strength.STRONG && !isSha256Hex(value))
                throw new IllegalArgumentException("Strong artifact identities require lowercase SHA-256");
            copy.put(key, value);
        }
        this.artifacts = Collections.unmodifiableSortedMap(copy);
        StringBuilder canonical = new StringBuilder();
        append(canonical, strength.name());
        append(canonical, loadingConfiguration);
        append(canonical, ruleVersion);
        for (Map.Entry<String, String> entry : copy.entrySet()) {
            append(canonical, entry.getKey());
            append(canonical, entry.getValue());
        }
        this.fingerprint = sha256(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** Digests are supplied by a trusted content hasher; this factory does not read any file. */
    public static CodeIdentity strong(Map<String, String> artifacts, String loadingConfiguration, String ruleVersion) {
        return new CodeIdentity(Strength.STRONG, artifacts, loadingConfiguration, ruleVersion);
    }
    public static CodeIdentity weak(Map<String, String> hints, String loadingConfiguration, String ruleVersion) {
        return new CodeIdentity(Strength.WEAK, hints, loadingConfiguration, ruleVersion);
    }
    public static CodeIdentity unverified(String loadingConfiguration, String ruleVersion) {
        return new CodeIdentity(Strength.UNVERIFIED, Collections.emptyMap(), loadingConfiguration, ruleVersion);
    }
    public Strength strength() { return strength; }
    public SortedMap<String, String> artifacts() { return artifacts; }
    public String loadingConfiguration() { return loadingConfiguration; }
    public String ruleVersion() { return ruleVersion; }
    public String fingerprint() { return fingerprint; }
    public boolean matchesStrong(CodeIdentity current) {
        return current != null && strength == Strength.STRONG && current.strength == Strength.STRONG
                && fingerprint.equals(current.fingerprint);
    }
    private static String bounded(String text, String name) {
        Objects.requireNonNull(text, name);
        if (text.isEmpty() || text.length() > 4096) throw new IllegalArgumentException(name + " size");
        // UTF-8 encodes every unpaired surrogate as '?', so distinct texts would share a fingerprint.
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isSurrogate(c)) continue;
            if (Character.isLowSurrogate(c) || i + 1 == text.length() || !Character.isLowSurrogate(text.charAt(++i)))
                throw new IllegalArgumentException(name + " surrogate");
        }
        return text;
    }
    private static void append(StringBuilder builder, String value) {
        builder.append(value.length()).append(':').append(value);
    }
    private static boolean isSha256Hex(String value) {
        if (value.length() != 64) return false;
        for (int i = 0; i < 64; i++) {
            char c = value.charAt(i);
            if ((c < '0' || c > '9') && (c < 'a' || c > 'f')) return false;
        }
        return true;
    }
    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            char[] hex = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int value = digest[i] & 0xff;
                hex[i * 2] = HEX[value >>> 4];
                hex[i * 2 + 1] = HEX[value & 0x0f];
            }
            return new String(hex);
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
