// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.natives;

import com.atom.lib.NativePreparation;
import com.atom.lib.NativePreparation.State;
import com.atom.lib.NativePreparation.Status;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import static net.minecraft.network.chat.Component.translatableWithFallback;

/** Vanilla recovery UI that can be opened before either native library is loaded. */
public final class NativePreparationScreen extends Screen {
    private final Screen parent;
    private final Supplier<? extends Screen> next;
    private EditBox zip;
    private Button retry;
    private Button importZip;
    private Component inputError;

    private NativePreparationScreen(Screen parent, Supplier<? extends Screen> next) {
        super(titleText());
        this.parent = parent;
        this.next = next;
    }

    public static Screen whenReady(Screen parent, Supplier<? extends Screen> next) {
        return NativePreparation.status().state() == State.AVAILABLE ? next.get() : new NativePreparationScreen(parent, next);
    }

    public static Component titleText() {
        // Loader-only installations can open this screen before a mod resource pack is present.
        return translatableWithFallback("atomlib.natives.title", "AtomLib native libraries");
    }

    @Override protected void init() {
        int fieldWidth = Math.min(width - 24, 300);
        String previous = zip == null ? "" : zip.getValue();
        Component zipLabel = translatableWithFallback("atomlib.natives.zip", "Path to the AtomLib offline ZIP or JAR");
        zip = new EditBox(font, (width - fieldWidth) / 2, height / 2, fieldWidth, 20, zipLabel);
        zip.setHint(zipLabel);
        zip.setMaxLength(4096);
        zip.setValue(previous);
        addRenderableWidget(zip);
        int retryX = width / 2 - (NativePreparation.status().supportsOfflineImport() ? 103 : 50);
        retry = addRenderableWidget(Button.builder(translatableWithFallback("atomlib.natives.retry", "Retry"), button -> {
            inputError = null;
            NativePreparation.retry();
        }).bounds(retryX, height / 2 + 25, 100, 20).build());
        importZip = addRenderableWidget(Button.builder(translatableWithFallback("atomlib.natives.import", "Import package"), button -> importZip())
                .bounds(width / 2 + 3, height / 2 + 25, 100, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.back"), button -> onClose())
                .bounds(width / 2 - 50, height / 2 + 50, 100, 20).build());
        refresh();
    }

    private void importZip() {
        try {
            inputError = null;
            NativePreparation.importBundle(Path.of(zip.getValue().strip()));
        } catch (InvalidPathException invalid) {
            inputError = translatableWithFallback("atomlib.natives.bad_path", "Enter a valid local file path.");
        }
    }

    @Override public void tick() {
        if (NativePreparation.status().state() == State.AVAILABLE) {
            Screen replacement = next.get();
            if (minecraft.gui.screen() == this) minecraft.gui.setScreen(replacement);
            return;
        }
        refresh();
    }

    private void refresh() {
        var status = NativePreparation.status();
        boolean canImport = status.supportsOfflineImport();
        retry.active = status.retryable();
        importZip.visible = canImport;
        importZip.active = canImport && status.retryable() && !zip.getValue().isBlank();
        zip.setVisible(canImport);
        zip.setEditable(canImport && status.retryable());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xff20232a);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.centeredText(font, title, width / 2, 8, 0xffffffff);
        var status = NativePreparation.status();
        Component message = inputError != null ? inputError : statusMessage(status);
        graphics.centeredText(font, message, width / 2, 22, 0xffffffff);
        if (inputError == null && status.detail() != null && !status.detail().isBlank()) {
            var lines = font.split(Component.literal(status.detail()), width - 24);
            for (int i = 0; i < lines.size() && 36 + i * 10 < height / 2 - 9; i++) {
                graphics.text(font, lines.get(i), 12, 36 + i * 10, 0xffd0d0d0, false);
            }
        }
    }

    private static Component statusMessage(NativePreparation.Status status) {
        if (status.state() != State.FAILED) return translatableWithFallback("atomlib.natives.waiting",
                "Preparing native libraries for %s…", status.platform());
        if (status.retryable()) return translatableWithFallback("atomlib.natives.failed",
                "Could not prepare native libraries for %s", status.platform());
        return translatableWithFallback("atomlib.natives.restart", "Native initialization failed. Restart Minecraft after fixing the cause.");
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }
}
