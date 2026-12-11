// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.DirectContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.opengl.GL;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;

final class SkijaContextCreationTest extends HiddenGlFixture {
    /** One timed creation in a fresh process, after the normal client native preparation. */
    public static void main(String[] args) {
        boolean explicit = switch (args[0]) {
            case "explicit" -> true;
            case "default" -> false;
            default -> throw new IllegalArgumentException("Expected explicit or default");
        };
        var fixture = new SkijaContextCreationTest();
        initGlfwLibrary();
        try {
            fixture.openHiddenWindow();
            try (var runtime = AtomLibRuntime.open("cold-skija-context")) {
                long begin = System.nanoTime();
                try (var context = explicit
                        ? SkijaGlEntrypoints.makeContext(GL.getCapabilities(), null)
                        : DirectContext.makeGL()) {
                    long elapsed = System.nanoTime() - begin;
                    assertFalse(context.isClosed());
                    System.out.println("SKIJA_CONTEXT_CREATION_NS=" + elapsed);
                }
            }
        } finally {
            try {
                fixture.closeHiddenWindow();
            } finally {
                terminateGlfwLibrary();
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "atomlib.skija.measureContextCreation", matches = "true")
    void alternateContextCreationOnTheSameHostContext() throws IOException {
        StringBuilder csv = new StringBuilder("round,order,route,nanos\n");
        for (int round = -40; round < 240; round++) {
            for (int order = 0; order < 2; order++) {
                boolean explicit = (round + order) % 2 == 0;
                long begin = System.nanoTime();
                try (var context = explicit
                        ? SkijaGlEntrypoints.makeContext(GL.getCapabilities(), null)
                        : DirectContext.makeGL()) {
                    long elapsed = System.nanoTime() - begin;
                    assertFalse(context.isClosed());
                    if (round >= 0) {
                        csv.append(round).append(',').append(order).append(',')
                                .append(explicit ? "explicit" : "default").append(',').append(elapsed).append('\n');
                    }
                }
            }
        }
        Path evidence = Path.of(System.getProperty("atomlib.backdropEvidence"));
        Files.createDirectories(evidence);
        Files.writeString(evidence.resolve("skija-context-creation.csv"), csv);
    }
}
