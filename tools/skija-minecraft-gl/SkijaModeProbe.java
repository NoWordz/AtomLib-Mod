// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.NativePreparation;
import com.atom.lib.natives.ClientNatives;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Properties;

/** Run in a fresh desktop JVM with an isolated game directory and a packaged AtomLib. */
public final class SkijaModeProbe {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected temporary game directory");
        // This probe only exercises Skija, so the host supplies Yoga.
        ClientNatives.start(Path.of(args[0]), () -> true, path -> {}, () -> {});
        long deadline = System.nanoTime() + 260_000_000_000L;
        while (NativePreparation.status().state() == NativePreparation.State.PREPARING) {
            if (System.nanoTime() - deadline >= 0) throw new AssertionError("Native preparation timed out");
            Thread.sleep(50);
        }
        ClientNatives.requireAvailable();
        Path lib = ClientNatives.skijaLibrary();
        if (lib == null || ClientNatives.usesHostSkija()) {
            throw new AssertionError("Unexpected host override");
        }
        Properties index = new Properties();
        try (InputStream input = SkijaModeProbe.class.getResourceAsStream("/META-INF/atomlib/native-artifacts.properties")) {
            index.load(input);
        }
        String platform = NativePreparation.status().platform();
        String key = platform.startsWith("windows-") ? "hostSkija" : "skija";
        var digest = MessageDigest.getInstance("SHA-256");
        String hash = HexFormat.of().formatHex(digest.digest(Files.readAllBytes(lib)));
        if (!hash.equals(index.getProperty(platform + "." + key + ".file.sha256"))) {
            throw new AssertionError("Wrong JNI binary: " + hash);
        }
        System.out.println(platform + " upstream " + hash);
        SkijaGlSmoke.main(new String[0]);
    }
}
