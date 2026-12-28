// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.spi;

import java.util.*;

/** SPI metadata. Providers execute synchronously on the calling thread and are closed by their owning scope. */
public final class ProviderDescriptor {
    private static final List<String> EMPTY_DEPENDENCIES = Collections.unmodifiableList(Collections.emptyList());
    private final String id, implementationVersion, capability;
    private final int major, minor;
    private final List<String> dependencies;
    public ProviderDescriptor(String id, String implementationVersion, int major, int minor, String exclusiveCapability, List<String> dependencies) {
        if (id == null || !id.matches("[A-Za-z0-9_.-]{1,128}")) throw new IllegalArgumentException("provider ID");
        if (implementationVersion == null || implementationVersion.isEmpty() || implementationVersion.length() > 128) throw new IllegalArgumentException("provider version");
        if (major < 0 || minor < 0) throw new IllegalArgumentException("SPI version");
        this.id = id; this.implementationVersion = implementationVersion; this.major = major; this.minor = minor;
        this.capability = Objects.requireNonNull(exclusiveCapability);
        ArrayList<String> copy = new ArrayList<>(dependencies);
        for (String dependency : copy) Objects.requireNonNull(dependency, "dependency");
        this.dependencies = copy.isEmpty() ? EMPTY_DEPENDENCIES
                : copy.size() == 1 ? Collections.singletonList(copy.get(0))
                : Collections.unmodifiableList(copy);
    }
    public String id() { return id; }
    public String implementationVersion() { return implementationVersion; }
    public int spiMajor() { return major; }
    public int spiMinor() { return minor; }
    public String exclusiveCapability() { return capability; }
    public List<String> dependencies() { return dependencies; }
    public String threadConstraint() { return "CALLER_THREAD"; }
    public String closeOwner() { return "CODE_SCOPE"; }
}
