// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import com.atom.lib.NativePreparation;
import io.github.humbleui.skija.impl.Library;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Run each case in a fresh JVM with the packaged mod, without a game instance. */
public final class SkijaCoexistenceProbe {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        Path game = Path.of(args[1]);
        Runnable start = () -> ClientNatives.start(game, () -> true, path -> {}, () -> {});
        if (mode.equals("host")) {
            Library.load();
            start.run();
        } else if (mode.equals("race")) {
            // Hold the official loader lock while AtomLib starts preparing its own copy.
            Thread worker = new Thread(start);
            synchronized (Library.class) {
                worker.start();
                awaitChange(NativePreparation.State.NOT_STARTED);
                Library.load();
            }
            worker.join(30000);
            if (worker.isAlive()) throw new AssertionError("Loader deadlock");
        } else if (mode.equals("old")) {
            // Put skija-shared 0.143.17 before the candidate on the class path.
            start.run();
        } else throw new IllegalArgumentException(mode);
        awaitChange(NativePreparation.State.PREPARING);
        var status = NativePreparation.status();
        if (mode.equals("old")) {
            if (status.state() != NativePreparation.State.FAILED || Library._loaded || status.retryable()
                    || !status.detail().contains("Incompatible Skija Java binding")) throw new AssertionError(status);
        } else {
            ClientNatives.requireAvailable();
            if (!Library._loaded || !ClientNatives.usesHostSkija() || ClientNatives.skijaLibrary() != null)
                throw new AssertionError(status);
        }
        System.out.println("PASS Skija coexistence " + mode);
    }

    private static void awaitChange(NativePreparation.State state) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        while (NativePreparation.status().state() == state) {
            if (System.nanoTime() >= deadline) throw new AssertionError(NativePreparation.status());
            Thread.sleep(10);
        }
    }
}
