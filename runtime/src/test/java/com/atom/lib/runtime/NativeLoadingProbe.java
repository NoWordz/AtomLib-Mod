// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.runtime;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.NativePreparation;
import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.impl.Library;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Separate process, so JUnit order cannot conceal eager native loading. */
public final class NativeLoadingProbe {
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            prepareColdCache(Path.of(args[0]), args[1], args[2]);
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

    private static void prepareColdCache(Path gameDirectory, String osName, String osVersion) throws InterruptedException {
        System.setProperty("os.name", osName);
        System.setProperty("os.arch", "aarch64");
        System.setProperty("os.version", osVersion);
        System.setProperty("java.runtime.name", "OpenJDK");
        System.clearProperty("atomlib.natives.platform");
        System.clearProperty("skija.loadFromLibraryPath");
        System.setProperty("skija.library.path", gameDirectory.resolve("missing").toString());
        System.setProperty("atomlib.natives.source", "offline");
        ClientNatives.start(gameDirectory, () -> true, ignored -> {}, () -> {});
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (NativePreparation.status().state() == NativePreparation.State.PREPARING
                && System.nanoTime() < deadline) Thread.sleep(10);
        var status = NativePreparation.status();
        System.out.println("state=" + status.state());
        System.out.println("platform=" + status.platform());
        System.out.println("retryable=" + status.retryable());
        System.out.println("detail=" + status.detail());
        System.out.println("loaded=" + Library._loaded);
        System.out.println("skijaPath=" + System.getProperty("skija.library.path"));
    }
}
