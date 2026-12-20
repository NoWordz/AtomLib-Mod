// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.runtime;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.NativePreparation;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.impl.Library;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Separate process, so JUnit order cannot conceal eager native loading. */
public final class NativeLoadingProbe {
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            String mode = args.length > 3 ? args[3] : "cold";
            if (mode.equals("host-first")) Library.load();
            prepareColdCache(Path.of(args[0]), args[1], args[2], mode);
            return;
        }
        System.out.println("before=" + Library._loaded);
        for (String name : new String[]{"com.atom.lib.AtomLibRuntime", "com.atom.lib.RuntimeHandle",
                "com.atom.lib.font.FontRegistry", "com.atom.lib.text.TextService", "com.atom.lib.image.ImageStore",
                "com.atom.lib.image.SvgStore", "com.atom.lib.render.RenderSession"}) Class.forName(name);
        System.out.println("afterClasses=" + Library._loaded);
        var handle = AtomLibRuntime.open("probe");
        System.out.println("opened=" + Library._loaded);
        handle.close(); handle.close();
        System.out.println("afterClose=" + Library._loaded);
    }

    private static void prepareColdCache(Path gameDirectory, String osName, String osVersion, String mode) throws InterruptedException {
        boolean withoutSkija = mode.equals("without-skija");
        System.setProperty("os.name", osName);
        System.setProperty("os.arch", "aarch64");
        System.setProperty("os.version", osVersion);
        System.setProperty("java.runtime.name", "OpenJDK");
        System.clearProperty("atomlib.natives.platform");
        System.clearProperty("skija.loadFromLibraryPath");
        if (mode.equals("host-first")) System.clearProperty("skija.library.path");
        else System.setProperty("skija.library.path", gameDirectory.resolve("missing").toString());
        System.setProperty("atomlib.natives.source", "offline");
        var enteredPreparation = new CountDownLatch(1);
        var continuePreparation = new CountDownLatch(1);
        ClientNatives.start(gameDirectory, () -> {
            if (withoutSkija) {
                enteredPreparation.countDown();
                try {
                    if (!continuePreparation.await(5, TimeUnit.SECONDS)) throw new AssertionError("Probe was not released");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
            }
            return true;
        }, ignored -> {}, () -> {});
        if (withoutSkija) {
            try {
                if (!enteredPreparation.await(5, TimeUnit.SECONDS)) throw new AssertionError(NativePreparation.status());
                probeRejectedLoad();
            } finally {
                continuePreparation.countDown();
            }
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (NativePreparation.status().state() == NativePreparation.State.PREPARING
                && System.nanoTime() < deadline) Thread.sleep(10);
        var status = NativePreparation.status();
        System.out.println("state=" + status.state());
        System.out.println("platform=" + status.platform());
        System.out.println("retryable=" + status.retryable());
        System.out.println("detail=" + status.detail());
        if (withoutSkija) {
            probeRejectedLoad();
        } else if (!mode.equals("android-cold")) {
            System.out.println("loaded=" + Library._loaded);
        }
        System.out.println("skijaPath=" + System.getProperty("skija.library.path"));
    }

    private static void probeRejectedLoad() {
        try {
            ClientNatives.loadSkija();
            throw new AssertionError("Skija load was allowed before native preparation succeeded");
        } catch (IllegalStateException expected) {
            System.out.println("loadRejected=" + expected.getMessage());
        }
    }
}
