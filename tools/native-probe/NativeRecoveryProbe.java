// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import com.atom.lib.NativePreparation;
import java.nio.file.Path;
import java.time.Duration;

/** Verify foreign archives with the shipping download/cache classes, without loading foreign JNI. */
public final class NativeRecoveryProbe {
    private static NativePreparation.Status await() throws InterruptedException {
        while (NativePreparation.status().state() == NativePreparation.State.PREPARING) Thread.sleep(20);
        return NativePreparation.status();
    }

    // A Linux JVM can exercise the Android client path, but not execute Bionic JNI.
    // Preload the real host Skija after a cold miss, then require the imported Android bytes.
    private static void androidClient(NativePlatform platform, Path temp, Path file) throws Exception {
        System.setProperty("atomlib.natives.platform", "android");
        System.setProperty("atomlib.natives.source", "offline");
        System.setProperty("java.io.tmpdir", temp.toString());
        ClientNatives.start(temp, () -> false, path -> {}, () -> {});
        var miss = await();
        if (!platform.id().equals(miss.platform()) || !miss.retryable() || !miss.supportsOfflineImport()
                || !miss.detail().startsWith("Native cache missing") || !NativePreparation.retry()
                || !await().retryable()) throw new AssertionError(miss);
        io.github.humbleui.skija.impl.Library.load();
        if (!NativePreparation.importBundle(file) || await().state() != NativePreparation.State.AVAILABLE
                || !ClientNatives.usesHostSkija()) throw new AssertionError(NativePreparation.status());
        var cache = new NativeCache(platform.cacheDirectory(temp), platform.id());
        var plan = NativeManifest.load(platform, false, false);
        cache.prepare(plan.artifacts(), plan.bundle(), null, NativePreparation.Source.OFFLINE,
                Duration.ofSeconds(10), System.out::println);
        System.out.println("PASS Android client cold miss, retry, public import and verified cache (Linux host JNI)");
    }

    public static void main(String[] args) throws Exception {
        var platform = new NativePlatform(args[0], args[1]);
        if (args[3].equals("android-client")) {
            androidClient(platform, Path.of(args[2]), Path.of(args[4]));
            return;
        }
        boolean yogaOnly = args[3].equals("yoga");
        var plan = NativeManifest.load(platform, yogaOnly, false);
        var status = new NativePreparation.Status(NativePreparation.State.FAILED, platform.id(), "", null);
        if (!status.supportsOfflineImport()) throw new AssertionError(platform.id());
        var cache = new NativeCache(Path.of(args[2]), platform.id());
        var timeout = Duration.ofMinutes(4);
        var offline = NativePreparation.Source.OFFLINE;
        Path file = args.length == 5 ? Path.of(args[4]) : null;
        var mode = switch (args[3]) {
            case "import" -> offline;
            case "auto" -> NativePreparation.Source.AUTO;
            case "mirror", "yoga" -> NativePreparation.Source.MIRROR;
            default -> throw new IllegalArgumentException(args[3]);
        };
        var paths = cache.prepare(plan.artifacts(), plan.bundle(), file, mode, timeout, System.out::println);
        if (plan.bundledYoga() != null) cache.installBundled(plan.bundledYoga(), timeout);
        if (paths.size() != (yogaOnly || platform.os().equals("android") ? 1 : 2) ||
                !paths.equals(cache.prepare(plan.artifacts(), plan.bundle(), null, offline, timeout, System.out::println))) {
            throw new AssertionError("Incomplete offline cache: " + platform.id());
        }
        System.out.println("PASS " + platform.id() + " " + mode + " and offline reuse");
    }
}
