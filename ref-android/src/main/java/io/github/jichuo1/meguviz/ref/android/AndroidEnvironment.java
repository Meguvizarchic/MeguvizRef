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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** A copied value snapshot. It never owns a Context, ClassLoader, or APK handle. */
public final class AndroidEnvironment {
    private final int api;
    private final int targetSdk;
    private final List<String> codePaths;
    private final List<String> abis;
    private AndroidEnvironment(int api, int targetSdk, List<String> paths, List<String> abis) {
        this.api = api;
        this.targetSdk = targetSdk;
        this.codePaths = Collections.unmodifiableList(paths);
        this.abis = Collections.unmodifiableList(abis);
    }
    public static AndroidEnvironment capture(Context context) {
        Objects.requireNonNull(context, "context");
        ApplicationInfo info = Objects.requireNonNull(context.getApplicationInfo(), "applicationInfo");
        List<String> paths = new ArrayList<>();
        if (info.sourceDir != null && !info.sourceDir.isEmpty()) paths.add(info.sourceDir);
        if (info.splitSourceDirs != null) {
            for (String split : info.splitSourceDirs) {
                if (split != null && !split.isEmpty()) paths.add(split);
            }
        }
        List<String> abis = new ArrayList<>();
        String[] supportedAbis = Build.SUPPORTED_ABIS;
        if (supportedAbis != null) {
            for (String abi : supportedAbis) {
                if (abi != null && !abi.isEmpty()) abis.add(abi);
            }
        }
        return new AndroidEnvironment(Build.VERSION.SDK_INT, info.targetSdkVersion, paths, abis);
    }
    public int api() { return api; }
    public int targetSdk() { return targetSdk; }
    public List<String> codePaths() { return codePaths; }
    public List<String> abis() { return abis; }
    public String artImplementation() { return "unknown"; }
    public String codeIdentityStrength() { return "unverified-path-hints"; }
    /** Reports the runtime's {@code java.vm.version} property without inferring OEM ART fork internals. */
    public String vmVersion() { return System.getProperty("java.vm.version", "unknown"); }
}
