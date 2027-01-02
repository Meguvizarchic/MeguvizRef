// Copyright (c) 2026 jichuo1
// SPDX-License-Identifier: LicenseRef-AGPLNC-3.0-Strict
//
// Licensed under the AGPL-3.0 + NO CLAUDE Strict License (AGPLNC-3.0-Strict).
// Access, use, training, evaluation, or feeding of this work by or into
// Anthropic, PBC or any Claude model/service is strictly prohibited under
// Part I of LICENSE. Part I controls absolutely over Part II.

package io.github.jichuo1.meguviz.ref.android;

import android.content.pm.ApplicationInfo;
import io.github.jichuo1.meguviz.ref.api.evidence.CodeIdentity;
import io.github.jichuo1.meguviz.ref.api.query.QuerySpec;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Contract tests for {@link AndroidCodeIdentities} covering empty APKs, multi-DEX, split APKs, duplicate ZIP
 * central-directory names, corrupt/missing archives, ZIP64 negative metadata, domain isolation, and runtime
 * loading configuration sanitization.
 */
public final class AndroidCodeIdentitiesContractTest {
    private static int tests, failures;

    public static void main(String[] args) throws Exception {
        test("empty-apk-and-multi-dex-domain-isolation",
                AndroidCodeIdentitiesContractTest::emptyApkAndMultiDexDomainIsolation);
        test("split-apks-and-empty-split",
                AndroidCodeIdentitiesContractTest::splitApksAndEmptySplit);
        test("duplicate-zip-dex-entries-retained-and-canonically-ordered",
                AndroidCodeIdentitiesContractTest::duplicateZipDexEntries);
        test("corrupt-missing-and-negative-metadata-rejected",
                AndroidCodeIdentitiesContractTest::corruptMissingAndNegativeMetadataRejected);
        test("runtime-loading-configuration-sanitizes-vm-version",
                AndroidCodeIdentitiesContractTest::runtimeLoadingConfigurationSanitizes);
        System.out.println("TESTS=" + tests + " FAILURES=" + failures);
        if (tests == 0 || failures != 0) throw new AssertionError("android identity contract failures=" + failures);
    }

    private static void emptyApkAndMultiDexDomainIsolation() throws Exception {
        Path root = Files.createTempDirectory("meguviz-android-id-");
        try {
            // 1. Empty APK (no .dex entries, only manifest + native lib).
            Path emptyApk = root.resolve("empty.apk");
            Map<String, byte[]> noDex = new LinkedHashMap<>();
            noDex.put("AndroidManifest.xml", "manifest".getBytes(StandardCharsets.UTF_8));
            noDex.put("lib/arm64-v8a/libnative.so", "so-bytes-v1".getBytes(StandardCharsets.UTF_8));
            writeZip(emptyApk, noDex);

            ApplicationInfo emptyInfo = appInfo(emptyApk, null, null);
            CodeIdentity emptyDexId = AndroidCodeIdentities.fromApkDexEntries(emptyInfo, "cfg-test", QuerySpec.RULE_VERSION);
            eq(CodeIdentity.Strength.STRONG, emptyDexId.strength());
            check(emptyDexId.artifacts().containsKey("base:dex-entries"), "domain-isolated key");
            check(!emptyDexId.artifacts().containsKey("base"), "must not collide with full-file key");

            // 2. Multi-DEX APK: changing .so changes fromApplicationInfo but NOT fromApkDexEntries;
            //    changing classes2.dex changes BOTH!
            Path apk1 = root.resolve("multi-v1.apk");
            Path apk2 = root.resolve("multi-v2-so-changed.apk");
            Path apk3 = root.resolve("multi-v3-dex-changed.apk");

            Map<String, byte[]> entries1 = new LinkedHashMap<>();
            entries1.put("classes.dex", "dex-one-payload".getBytes(StandardCharsets.UTF_8));
            entries1.put("classes2.dex", "dex-two-payload".getBytes(StandardCharsets.UTF_8));
            entries1.put("lib/arm64-v8a/libbig.so", "native-payload-alpha".getBytes(StandardCharsets.UTF_8));
            entries1.put("assets/bg.bin", "asset-payload-alpha".getBytes(StandardCharsets.UTF_8));
            writeZip(apk1, entries1);

            Map<String, byte[]> entries2 = new LinkedHashMap<>(entries1);
            entries2.put("lib/arm64-v8a/libbig.so", "native-payload-BETA-CHANGED".getBytes(StandardCharsets.UTF_8));
            entries2.put("assets/bg.bin", "asset-payload-BETA-CHANGED".getBytes(StandardCharsets.UTF_8));
            writeZip(apk2, entries2);

            Map<String, byte[]> entries3 = new LinkedHashMap<>(entries1);
            entries3.put("classes2.dex", "dex-two-payload-MODIFIED".getBytes(StandardCharsets.UTF_8));
            writeZip(apk3, entries3);

            CodeIdentity dex1 = AndroidCodeIdentities.fromApkDexEntries(appInfo(apk1, null, null), "cfg-test");
            CodeIdentity dex2 = AndroidCodeIdentities.fromApkDexEntries(appInfo(apk2, null, null), "cfg-test");
            CodeIdentity dex3 = AndroidCodeIdentities.fromApkDexEntries(appInfo(apk3, null, null), "cfg-test");
            CodeIdentity full1 = AndroidCodeIdentities.fromApplicationInfo(appInfo(apk1, null, null), "cfg-test", QuerySpec.RULE_VERSION);
            CodeIdentity full2 = AndroidCodeIdentities.fromApplicationInfo(appInfo(apk2, null, null), "cfg-test", QuerySpec.RULE_VERSION);

            eq(dex1.fingerprint(), dex2.fingerprint());
            check(!dex1.fingerprint().equals(dex3.fingerprint()), "DEX mutation must change dex-entries identity");
            check(!dex1.fingerprint().equals(emptyDexId.fingerprint()), "multi-dex differs from empty APK");
            check(!dex1.fingerprint().equals(full1.fingerprint()), "dex-entries identity is domain-isolated from full APK");
            check(!full1.fingerprint().equals(full2.fingerprint()), "full APK identity reflects native/asset mutation");

            // 1-arg fromApkDexEntries uses runtimeLoadingConfiguration.
            CodeIdentity auto = AndroidCodeIdentities.fromApkDexEntries(appInfo(apk1, null, null));
            eq(CodeIdentity.Strength.STRONG, auto.strength());
            check(auto.loadingConfiguration().contains(";vm:") && auto.loadingConfiguration().contains(";patch:"),
                    "1-arg fromApkDexEntries binds runtime loading configuration");
        } finally {
            deleteTree(root);
        }
    }

    private static void splitApksAndEmptySplit() throws Exception {
        Path root = Files.createTempDirectory("meguviz-android-splits-");
        try {
            Path base = root.resolve("base.apk");
            Path featureSplit = root.resolve("split_feature.apk");
            Path abiSplit = root.resolve("split_abi.apk");

            writeZip(base, Collections.singletonMap("classes.dex", "base-dex".getBytes(StandardCharsets.UTF_8)));
            writeZip(featureSplit, Collections.singletonMap("classes.dex", "feature-dex-v1".getBytes(StandardCharsets.UTF_8)));
            writeZip(abiSplit, Collections.singletonMap("lib/arm64-v8a/libx.so", "native-only".getBytes(StandardCharsets.UTF_8)));

            ApplicationInfo info = appInfo(base,
                    new String[]{featureSplit.toString(), abiSplit.toString()},
                    new String[]{"feature", "config.arm64_v8a"});
            CodeIdentity id1 = AndroidCodeIdentities.fromApkDexEntries(info, "cfg-splits");
            eq(3, id1.artifacts().size());
            check(id1.artifacts().containsKey("base:dex-entries"), "base artifact");
            check(id1.artifacts().containsKey("split:feature:dex-entries"), "feature split artifact");
            check(id1.artifacts().containsKey("split:config.arm64_v8a:dex-entries"), "abi split artifact");

            // Mutating feature split DEX changes fingerprint.
            writeZip(featureSplit, Collections.singletonMap("classes.dex", "feature-dex-v2".getBytes(StandardCharsets.UTF_8)));
            CodeIdentity id2 = AndroidCodeIdentities.fromApkDexEntries(info, "cfg-splits");
            check(!id1.fingerprint().equals(id2.fingerprint()), "split DEX change updates identity");
        } finally {
            deleteTree(root);
        }
    }

    private static void duplicateZipDexEntries() throws Exception {
        Path root = Files.createTempDirectory("meguviz-android-dupzip-");
        try {
            byte[] dexA = "duplicate-dex-entry-AAA".getBytes(StandardCharsets.UTF_8);
            byte[] dexB = "duplicate-dex-entry-BBBB".getBytes(StandardCharsets.UTF_8);
            byte[] dexC = "duplicate-dex-entry-CCCCC".getBytes(StandardCharsets.UTF_8);

            // Two entries with identical name "classes.dex" in different orders must yield identical canonical fingerprint!
            Path dupAB = root.resolve("dup-ab.apk");
            Path dupBA = root.resolve("dup-ba.apk");
            Path dupAC = root.resolve("dup-ac.apk");
            Path singleB = root.resolve("single-b.apk");

            writeRawZipWithDuplicates(dupAB, new RawEntry("classes.dex", dexA), new RawEntry("classes.dex", dexB));
            writeRawZipWithDuplicates(dupBA, new RawEntry("classes.dex", dexB), new RawEntry("classes.dex", dexA));
            writeRawZipWithDuplicates(dupAC, new RawEntry("classes.dex", dexA), new RawEntry("classes.dex", dexC));
            writeRawZipWithDuplicates(singleB, new RawEntry("classes.dex", dexB));

            CodeIdentity idAB = AndroidCodeIdentities.fromApkDexEntries(appInfo(dupAB, null, null), "cfg-dup");
            CodeIdentity idBA = AndroidCodeIdentities.fromApkDexEntries(appInfo(dupBA, null, null), "cfg-dup");
            CodeIdentity idAC = AndroidCodeIdentities.fromApkDexEntries(appInfo(dupAC, null, null), "cfg-dup");
            CodeIdentity idSingleB = AndroidCodeIdentities.fromApkDexEntries(appInfo(singleB, null, null), "cfg-dup");

            eq(idAB.fingerprint(), idBA.fingerprint());
            check(!idAB.fingerprint().equals(idSingleB.fingerprint()),
                    "duplicate classes.dex must NOT silently overwrite earlier entry");
            check(!idAB.fingerprint().equals(idAC.fingerprint()),
                    "changing either duplicate entry must change identity");
        } finally {
            deleteTree(root);
        }
    }

    private static void corruptMissingAndNegativeMetadataRejected() throws Exception {
        Path root = Files.createTempDirectory("meguviz-android-badzip-");
        try {
            // Missing APK file -> IOException.
            Path missing = root.resolve("does-not-exist.apk");
            expect(IOException.class, () -> AndroidCodeIdentities.fromApkDexEntries(appInfo(missing, null, null), "cfg"));

            // Null/empty sourceDir -> IOException.
            ApplicationInfo noSource = new ApplicationInfo();
            noSource.sourceDir = "";
            expect(IOException.class, () -> AndroidCodeIdentities.fromApkDexEntries(noSource, "cfg"));

            // Corrupt/truncated non-ZIP file -> IOException.
            Path corrupt = root.resolve("corrupt.apk");
            Files.write(corrupt, "not-a-valid-zip-file".getBytes(StandardCharsets.UTF_8));
            expect(IOException.class, () -> AndroidCodeIdentities.fromApkDexEntries(appInfo(corrupt, null, null), "cfg"));

            // Crafted ZIP64 archive carrying a negative signed 64-bit size (-1L / 0xFFFFFFFFFFFFFFFF) -> IOException.
            Path badZip64 = root.resolve("negative-zip64.apk");
            writeZip64NegativeSize(badZip64, "classes.dex");
            expect(IOException.class, () -> AndroidCodeIdentities.fromApkDexEntries(appInfo(badZip64, null, null), "cfg"));
        } finally {
            deleteTree(root);
        }
    }

    private static void runtimeLoadingConfigurationSanitizes() throws Exception {
        Path root = Files.createTempDirectory("meguviz-android-cfg-");
        String originalVm = System.getProperty("java.vm.version");
        try {
            Path apk = root.resolve("base.apk");
            writeZip(apk, Collections.singletonMap("classes.dex", "dex".getBytes(StandardCharsets.UTF_8)));
            ApplicationInfo info = appInfo(apk, null, null);

            // Oversized + unpaired UTF-16 surrogate java.vm.version must be sanitized & bounded so CodeIdentity never fails.
            System.setProperty("java.vm.version", "2.1.0-\ud800-bad-" + "x".repeat(5000));
            String cfg = AndroidCodeIdentities.runtimeLoadingConfiguration(info);
            check(cfg.length() <= 4096, "bounded loading configuration: " + cfg.length());
            check(cfg.contains(";vm:2.1.0-_-bad-"), "unpaired surrogate sanitized: " + cfg);
            CodeIdentity identity = AndroidCodeIdentities.fromApkDexEntries(info);
            eq(CodeIdentity.Strength.STRONG, identity.strength());
            eq(cfg, identity.loadingConfiguration());
        } finally {
            if (originalVm == null) System.clearProperty("java.vm.version");
            else System.setProperty("java.vm.version", originalVm);
            deleteTree(root);
        }
    }

    private static ApplicationInfo appInfo(Path base, String[] splits, String[] splitNames) {
        ApplicationInfo info = new ApplicationInfo();
        info.sourceDir = base.toString();
        info.splitSourceDirs = splits;
        info.splitNames = splitNames;
        info.targetSdkVersion = 37;
        return info;
    }

    private static void writeZip(Path path, Map<String, byte[]> entries) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(path))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
    }

    private static final class RawEntry {
        final String name;
        final byte[] data;
        RawEntry(String name, byte[] data) { this.name = name; this.data = data; }
    }

    /** Writes a valid STORED ZIP archive allowing duplicate central-directory entry names. */
    private static void writeRawZipWithDuplicates(Path path, RawEntry... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<byte[]> cdRecords = new ArrayList<>();
        for (RawEntry e : entries) {
            byte[] nameBytes = e.name.getBytes(StandardCharsets.UTF_8);
            CRC32 crc32 = new CRC32();
            crc32.update(e.data);
            int crc = (int) crc32.getValue();
            int offset = out.size();

            ByteBuffer lfh = ByteBuffer.allocate(30 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
            lfh.putInt(0x04034b50); // local file header signature
            lfh.putShort((short) 20); // version needed
            lfh.putShort((short) 0); // flags
            lfh.putShort((short) 0); // STORED
            lfh.putShort((short) 0); // mod time
            lfh.putShort((short) 0); // mod date
            lfh.putInt(crc);
            lfh.putInt(e.data.length);
            lfh.putInt(e.data.length);
            lfh.putShort((short) nameBytes.length);
            lfh.putShort((short) 0); // extra length
            lfh.put(nameBytes);
            out.write(lfh.array());
            out.write(e.data);

            ByteBuffer cdh = ByteBuffer.allocate(46 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
            cdh.putInt(0x02014b50); // central file header signature
            cdh.putShort((short) 20); // version made by
            cdh.putShort((short) 20); // version needed
            cdh.putShort((short) 0); // flags
            cdh.putShort((short) 0); // STORED
            cdh.putShort((short) 0); // mod time
            cdh.putShort((short) 0); // mod date
            cdh.putInt(crc);
            cdh.putInt(e.data.length);
            cdh.putInt(e.data.length);
            cdh.putShort((short) nameBytes.length);
            cdh.putShort((short) 0); // extra length
            cdh.putShort((short) 0); // comment length
            cdh.putShort((short) 0); // disk number
            cdh.putShort((short) 0); // internal attrs
            cdh.putInt(0); // external attrs
            cdh.putInt(offset);
            cdh.put(nameBytes);
            cdRecords.add(cdh.array());
        }
        int cdOffset = out.size();
        for (byte[] rec : cdRecords) out.write(rec);
        int cdSize = out.size() - cdOffset;

        ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        eocd.putInt(0x06054b50);
        eocd.putShort((short) 0);
        eocd.putShort((short) 0);
        eocd.putShort((short) cdRecords.size());
        eocd.putShort((short) cdRecords.size());
        eocd.putInt(cdSize);
        eocd.putInt(cdOffset);
        eocd.putShort((short) 0);
        out.write(eocd.array());
        Files.write(path, out.toByteArray());
    }

    /** Writes a ZIP with a ZIP64 extra field containing 0xFFFFFFFFFFFFFFFF (-1L) for uncompressed size. */
    private static void writeZip64NegativeSize(Path path, String name) throws IOException {
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        byte[] data = new byte[0];
        ByteBuffer extra = ByteBuffer.allocate(4 + 16).order(ByteOrder.LITTLE_ENDIAN);
        extra.putShort((short) 0x0001); // ZIP64 extended information extra field
        extra.putShort((short) 16);
        extra.putLong(-1L); // negative uncompressed size
        extra.putLong(0L); // compressed size
        byte[] extraBytes = extra.array();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer lfh = ByteBuffer.allocate(30 + nameBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        lfh.putInt(0x04034b50);
        lfh.putShort((short) 45);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putShort((short) 0);
        lfh.putInt(0);
        lfh.putInt(0);
        lfh.putInt(0);
        lfh.putShort((short) nameBytes.length);
        lfh.putShort((short) 0);
        lfh.put(nameBytes);
        out.write(lfh.array());
        out.write(data);

        int cdOffset = out.size();
        ByteBuffer cdh = ByteBuffer.allocate(46 + nameBytes.length + extraBytes.length).order(ByteOrder.LITTLE_ENDIAN);
        cdh.putInt(0x02014b50);
        cdh.putShort((short) 45);
        cdh.putShort((short) 45);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putInt(0);
        cdh.putInt(0xFFFFFFFF);
        cdh.putInt(0xFFFFFFFF);
        cdh.putShort((short) nameBytes.length);
        cdh.putShort((short) extraBytes.length);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putShort((short) 0);
        cdh.putInt(0);
        cdh.putInt(0);
        cdh.put(nameBytes);
        cdh.put(extraBytes);
        out.write(cdh.array());
        int cdSize = out.size() - cdOffset;

        ByteBuffer eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN);
        eocd.putInt(0x06054b50);
        eocd.putShort((short) 0);
        eocd.putShort((short) 0);
        eocd.putShort((short) 1);
        eocd.putShort((short) 1);
        eocd.putInt(cdSize);
        eocd.putInt(cdOffset);
        eocd.putShort((short) 0);
        out.write(eocd.array());
        Files.write(path, out.toByteArray());
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var stream = Files.walk(root)) {
            List<Path> paths = new ArrayList<>();
            stream.forEach(paths::add);
            Collections.reverse(paths);
            for (Path p : paths) Files.deleteIfExists(p);
        }
    }

    private interface Check { void run() throws Exception; }

    private static void test(String name, Check body) {
        tests++;
        try {
            body.run();
            System.out.println("PASS " + name);
        } catch (Throwable t) {
            failures++;
            System.out.println("FAIL " + name);
            t.printStackTrace(System.out);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected=" + expected + " actual=" + actual);
        }
    }

    private static <T extends Throwable> T expect(Class<T> type, Check action) {
        try { action.run(); }
        catch (Throwable t) {
            if (type.isInstance(t)) return type.cast(t);
            throw new AssertionError("expected " + type.getName() + " got " + t, t);
        }
        throw new AssertionError("expected " + type.getName());
    }
}
