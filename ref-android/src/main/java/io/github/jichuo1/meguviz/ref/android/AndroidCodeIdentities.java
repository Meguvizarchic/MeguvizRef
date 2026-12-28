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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Computes strong {@link CodeIdentity} snapshots from Android APK files (base + split APKs) without retaining
 * any {@link Context}, {@link ApplicationInfo}, or {@link ClassLoader} reference.
 */
public final class AndroidCodeIdentities {
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private AndroidCodeIdentities() { }

    /** Deterministic loading configuration label binding Android API level, targetSdk, and primary ABI. */
    public static String defaultLoadingConfiguration(Context context) {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        String[] abis = Build.SUPPORTED_ABIS;
        String primaryAbi = (abis != null && abis.length > 0 && abis[0] != null && !abis[0].isEmpty()) ? abis[0] : "unknown";
        return "android-api:" + Build.VERSION.SDK_INT + ";target:" + info.targetSdkVersion + ";abi:" + primaryAbi;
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
