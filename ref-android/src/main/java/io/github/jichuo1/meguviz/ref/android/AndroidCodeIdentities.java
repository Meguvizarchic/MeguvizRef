// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.android;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Computes strong {@link CodeIdentity} snapshots from Android APK files (base + split APKs) without retaining
 * any {@link Context}, {@link ApplicationInfo}, or {@link ClassLoader} reference.
 */
public final class AndroidCodeIdentities {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final int MAX_DEX_ENTRIES = 65536;
    private static final int MAX_CONFIG_TOKEN = 256;

    private AndroidCodeIdentities() { }

    /** Deterministic loading configuration label binding Android API level, targetSdk, and primary ABI. */
    public static String defaultLoadingConfiguration(Context context) {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        return baseLoadingConfiguration(info);
    }

    /**
     * Deterministic loading configuration label extending {@link #defaultLoadingConfiguration(Context)} with
     * {@code java.vm.version} (Mainline ART updates) and {@link Build.VERSION#SECURITY_PATCH}.
     */
    public static String runtimeLoadingConfiguration(Context context) {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        return runtimeLoadingConfiguration(info);
    }

    /**
     * Deterministic loading configuration label for {@code info} binding API level, targetSdk, primary ABI,
     * {@code java.vm.version} (Mainline ART updates), and {@link Build.VERSION#SECURITY_PATCH}.
     */
    public static String runtimeLoadingConfiguration(ApplicationInfo info) {
        Objects.requireNonNull(info, "applicationInfo");
        String vm;
        try { vm = System.getProperty("java.vm.version", ""); }
        catch (SecurityException denied) { vm = ""; }
        vm = sanitizeConfigToken(vm, MAX_CONFIG_TOKEN);
        String patch = sanitizeConfigToken(Build.VERSION.SECURITY_PATCH, MAX_CONFIG_TOKEN);
        return baseLoadingConfiguration(info) + ";vm:" + vm + ";patch:" + patch;
    }

    private static String baseLoadingConfiguration(ApplicationInfo info) {
        String[] abis = Build.SUPPORTED_ABIS;
        String primaryAbi = (abis != null && abis.length > 0 && abis[0] != null && !abis[0].isEmpty())
                ? sanitizeConfigToken(abis[0], MAX_CONFIG_TOKEN) : "unknown";
        return "android-api:" + Build.VERSION.SDK_INT + ";target:" + info.targetSdkVersion + ";abi:" + primaryAbi;
    }

    /** Clamps length and replaces unpaired UTF-16 surrogates so CodeIdentity.bounded never rejects runtime properties. */
    private static String sanitizeConfigToken(String raw, int maxChars) {
        if (raw == null || raw.isEmpty()) return "unknown";
        int limit = Math.min(raw.length(), maxChars);
        StringBuilder clean = null;
        for (int i = 0; i < limit; i++) {
            char c = raw.charAt(i);
            if (Character.isSurrogate(c)) {
                if (Character.isHighSurrogate(c) && i + 1 < limit && Character.isLowSurrogate(raw.charAt(i + 1))) {
                    if (clean != null) clean.append(c).append(raw.charAt(i + 1));
                    i++;
                    continue;
                }
                if (clean == null) {
                    clean = new StringBuilder(limit);
                    clean.append(raw, 0, i);
                }
                clean.append('_');
                continue;
            }
            if (clean != null) clean.append(c);
        }
        String result = clean != null ? clean.toString() : (limit == raw.length() ? raw : raw.substring(0, limit));
        return result.isEmpty() ? "unknown" : result;
    }

    /** Hashes base and split APKs for {@code context} using {@link QuerySpec#RULE_VERSION}. */
    public static CodeIdentity fromContext(Context context, String loadingConfiguration) throws IOException {
        return fromContext(context, loadingConfiguration, QuerySpec.RULE_VERSION);
    }

    /** Hashes base and split APKs for {@code context} with explicit {@code loadingConfiguration} and {@code ruleVersion}. */
    public static CodeIdentity fromContext(Context context, String loadingConfiguration, String ruleVersion) throws IOException {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        return fromApplicationInfo(info, loadingConfiguration, ruleVersion);
    }

    /** Hashes base APK ({@code sourceDir}) and all split APKs ({@code splitSourceDirs}) into a strong {@link CodeIdentity}. */
    public static CodeIdentity fromApplicationInfo(ApplicationInfo info, String loadingConfiguration, String ruleVersion) throws IOException {
        Objects.requireNonNull(info, "applicationInfo");
        bounded(loadingConfiguration, "loadingConfiguration");
        bounded(ruleVersion, "ruleVersion");
        Map<String, String> paths = collectApkPaths(info);
        Map<String, String> digests = new TreeMap<>();
        MessageDigest digest = sha256();
        byte[] buffer = new byte[65536];
        for (Map.Entry<String, String> entry : paths.entrySet()) {
            checkInterrupted();
            try (InputStream input = new FileInputStream(entry.getValue())) {
                int read;
                while ((read = input.read(buffer)) != -1) {
                    checkInterrupted();
                    digest.update(buffer, 0, read);
                }
            }
            digests.put(entry.getKey(), hex(digest.digest()));
        }
        checkInterrupted();
        return CodeIdentity.strong(digests, loadingConfiguration, ruleVersion);
    }

    /**
     * Fast DEX-entries {@link CodeIdentity} for OS-verified, read-only installed APKs of {@code context},
     * hashing ZIP central-directory {@code *.dex} entry metadata under {@code :dex-entries} domain-isolated
     * keys (without streaming native libraries or assets) using {@link QuerySpec#RULE_VERSION}.
     *
     * <p>Trust boundary: this method hashes ZIP central-directory metadata rather than full file bytes. Use it
     * only for installed APKs already verified by the OS package manager; do not substitute it for full-file
     * hashing ({@link #fromContext(Context, String)}) on untrusted external archives.
     */
    public static CodeIdentity fromContextDexEntries(Context context, String loadingConfiguration) throws IOException {
        return fromContextDexEntries(context, loadingConfiguration, QuerySpec.RULE_VERSION);
    }

    /**
     * Fast DEX-entries {@link CodeIdentity} for OS-verified, read-only installed APKs of {@code context},
     * hashing ZIP central-directory {@code *.dex} entry metadata with explicit {@code loadingConfiguration}
     * and {@code ruleVersion}. Not a substitute for full-file hashing on untrusted external archives.
     */
    public static CodeIdentity fromContextDexEntries(Context context, String loadingConfiguration, String ruleVersion) throws IOException {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        return fromApkDexEntries(info, loadingConfiguration, ruleVersion);
    }

    /**
     * Fast DEX-entries {@link CodeIdentity} for OS-verified, read-only installed APKs of {@code info} using
     * {@link #runtimeLoadingConfiguration(ApplicationInfo)} and {@link QuerySpec#RULE_VERSION}.
     * Not a substitute for full-file hashing on untrusted external archives.
     */
    public static CodeIdentity fromApkDexEntries(ApplicationInfo info) throws IOException {
        Objects.requireNonNull(info, "applicationInfo");
        return fromApkDexEntries(info, runtimeLoadingConfiguration(info), QuerySpec.RULE_VERSION);
    }

    /**
     * Fast DEX-entries {@link CodeIdentity} for OS-verified, read-only installed APKs of {@code info},
     * hashing ZIP central-directory {@code *.dex} entry metadata using {@link QuerySpec#RULE_VERSION}.
     * Not a substitute for full-file hashing on untrusted external archives.
     */
    public static CodeIdentity fromApkDexEntries(ApplicationInfo info, String loadingConfiguration) throws IOException {
        return fromApkDexEntries(info, loadingConfiguration, QuerySpec.RULE_VERSION);
    }

    /**
     * Fast DEX-entries {@link CodeIdentity} for OS-verified, read-only installed base and split APKs, hashing
     * ZIP central-directory {@code *.dex} entry metadata ({@code name}, uncompressed size, compressed size,
     * CRC-32, compression method) under {@code :dex-entries} domain-isolated artifact keys without streaming
     * {@code .so} libraries or assets.
     *
     * <p>Trust boundary: intended strictly for OS-verified, read-only installed APKs; duplicate central-directory
     * names are retained and canonically sorted, incomplete negative metadata is rejected, and entries are bounded
     * to {@value #MAX_DEX_ENTRIES} per APK. Do not use as a substitute for full-file cryptographic verification
     * ({@link #fromApplicationInfo(ApplicationInfo, String, String)}) on untrusted external ZIPs.
     */
    public static CodeIdentity fromApkDexEntries(ApplicationInfo info, String loadingConfiguration, String ruleVersion) throws IOException {
        Objects.requireNonNull(info, "applicationInfo");
        bounded(loadingConfiguration, "loadingConfiguration");
        bounded(ruleVersion, "ruleVersion");
        Map<String, String> paths = collectApkPaths(info);
        Map<String, String> digests = new TreeMap<>();
        MessageDigest digest = sha256();
        byte[] header = "dex-entries-v1\n".getBytes(StandardCharsets.UTF_8);
        for (Map.Entry<String, String> entry : paths.entrySet()) {
            checkInterrupted();
            digest.reset();
            digest.update(header);
            TreeMap<String, List<String>> dexEntries = new TreeMap<>();
            int dexCount = 0;
            try (ZipFile zip = new ZipFile(entry.getValue())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    checkInterrupted();
                    ZipEntry zipEntry = entries.nextElement();
                    String name = zipEntry.getName();
                    if (name != null && !zipEntry.isDirectory() && name.endsWith(".dex")) {
                        if (++dexCount > MAX_DEX_ENTRIES) {
                            throw new IOException("too many DEX entries in APK");
                        }
                        long size = zipEntry.getSize();
                        long compressedSize = zipEntry.getCompressedSize();
                        long crc = zipEntry.getCrc();
                        if (size < 0L || compressedSize < 0L || crc < 0L) {
                            throw new IOException("incomplete DEX entry metadata: " + name);
                        }
                        List<String> records = dexEntries.get(name);
                        if (records == null) {
                            records = new ArrayList<>(1);
                            dexEntries.put(name, records);
                        }
                        records.add(size + ":" + compressedSize + ":" + crc + ":" + zipEntry.getMethod());
                    }
                }
            }
            for (Map.Entry<String, List<String>> dex : dexEntries.entrySet()) {
                List<String> records = dex.getValue();
                if (records.size() > 1) Collections.sort(records);
                byte[] nameBytes = dex.getKey().getBytes(StandardCharsets.UTF_8);
                byte[] namePrefix = (nameBytes.length + ":").getBytes(StandardCharsets.UTF_8);
                for (int i = 0, n = records.size(); i < n; i++) {
                    checkInterrupted();
                    byte[] lineBytes = (records.get(i) + "\n").getBytes(StandardCharsets.UTF_8);
                    byte[] linePrefix = (lineBytes.length + ":").getBytes(StandardCharsets.UTF_8);
                    digest.update(namePrefix);
                    digest.update(nameBytes);
                    digest.update((byte) '=');
                    digest.update(linePrefix);
                    digest.update(lineBytes);
                }
            }
            digests.put(entry.getKey() + ":dex-entries", hex(digest.digest()));
        }
        checkInterrupted();
        return CodeIdentity.strong(digests, loadingConfiguration, ruleVersion);
    }

    private static Map<String, String> collectApkPaths(ApplicationInfo info) throws IOException {
        if (info.sourceDir == null || info.sourceDir.isEmpty()) {
            throw new IOException("ApplicationInfo.sourceDir is unavailable");
        }
        Map<String, String> paths = new TreeMap<>();
        paths.put("base", info.sourceDir);
        String[] splits = info.splitSourceDirs;
        String[] splitNames = info.splitNames;
        if (splits != null) {
            if (splits.length > 1023) throw new IllegalArgumentException("too many split APKs");
            for (int i = 0; i < splits.length; i++) {
                String splitPath = splits[i];
                if (splitPath == null || splitPath.isEmpty()) continue;
                String name = (splitNames != null && i < splitNames.length && splitNames[i] != null && !splitNames[i].isEmpty())
                        ? "split:" + splitNames[i]
                        : "split:" + i;
                String candidate = name;
                int suffix = 0;
                while (paths.containsKey(candidate)) candidate = name + ":" + (suffix++);
                paths.put(candidate, splitPath);
            }
        }
        return paths;
    }

    private static void bounded(String text, String name) {
        Objects.requireNonNull(text, name);
        if (text.isEmpty() || text.length() > 4096) throw new IllegalArgumentException(name + " size");
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("android identity hashing interrupted");
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String hex(byte[] bytes) {
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            result[i * 2] = HEX[value >>> 4];
            result[i * 2 + 1] = HEX[value & 0x0f];
        }
        return new String(result);
    }
}
