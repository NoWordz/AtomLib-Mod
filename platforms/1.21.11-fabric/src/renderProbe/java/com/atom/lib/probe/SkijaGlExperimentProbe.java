package com.atom.lib.probe;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.lwjgl.opengl.GL30C.*;

/** Measures frame presentation intervals and saves screenshots outside measured windows. */
public final class SkijaGlExperimentProbe {
    public static final boolean ENABLED = Boolean.getBoolean("atomlib.skija.glExperimentProbe");
    private static final int WARMUP = 240;
    private static final int SAMPLES = 480;
    private static final int OPENING_SAMPLES = 60;
    private static final String WORLD = "skija-gl-world";
    private static final Path EVIDENCE = Path.of("evidence");
    private static final long[] hud = new long[SAMPLES];
    private static final long[] panel = new long[SAMPLES];
    private static final long[] opening = new long[OPENING_SAMPLES];
    private static Stage stage = Stage.TITLE;
    private static int frame;
    private static long prior;
    private static int width;
    private static int height;
    private static long window;

    private enum Stage {
        TITLE, JOINING, POSITIONING, HUD_WARMUP, HUD, FIRST_OPEN, PANEL_WARMUP, PANEL, RESIZE,
        CLOSED, DISCONNECTING, REJOIN, REOPEN, DONE
    }

    private SkijaGlExperimentProbe() {}

    public static void beforePresent(Minecraft game) {
        long now = System.nanoTime();
        long interval = now - prior;
        prior = now;
        frame++;
        if (frame > 7500 && stage != Stage.DONE) throw new IllegalStateException("Timed out in probe stage " + stage);
        switch (stage) {
            case TITLE -> {
                if (game.getOverlay() != null) return;
                var localServer = game.getSingleplayerServer();
                boolean alreadyJoined = localServer != null && game.player != null && game.level != null
                        && WORLD.equals(localServer.getWorldData().getLevelName());
                if (!(game.screen instanceof TitleScreen) && !alreadyJoined) return;
                if (alreadyJoined) {
                    System.out.println("SKIJA_GL_PROBE fixture already joined; use this run for steady-state samples");
                    game.setScreen(null);
                }
                if (game.getWindow().isFullscreen()) {
                    game.getWindow().setWindowed(1280, 720);
                }
                game.options.enableVsync().set(false);
                game.options.framerateLimit().set(260);
                game.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
                game.options.pauseOnLostFocus = false;
                game.options.renderDistance().set(8);
                game.options.simulationDistance().set(5);
                game.options.guiScale().set(2);
                game.getTutorial().setStep(TutorialSteps.NONE);
                game.options.save();
                for (String id : List.of("atomlib", "atomchat", "fabric-api", "atomlib_render_probe")) {
                    var origin = FabricLoader.getInstance().getModContainer(id).orElseThrow().getOrigin();
                    System.out.printf("SKIJA_GL_PROBE mod=%s origin=%s%n", id, origin.getPaths().getFirst());
                }
                System.out.printf("SKIJA_GL_PROBE renderer=%s vendor=%s GL=%s vsync=%s fps_limit=%d%n",
                        glGetString(GL_RENDERER), glGetString(GL_VENDOR), glGetString(GL_VERSION),
                        game.options.enableVsync().get(), game.options.framerateLimit().get());
                var data = WorldDataConfiguration.DEFAULT;
                var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.PEACEFUL, false,
                        new GameRules(data.enabledFeatures()), data);
                next(Stage.JOINING);
                if (alreadyJoined) return;
                if (Files.isRegularFile(Path.of("saves", WORLD, "level.dat"))) {
                    openWorld(game);
                } else {
                    game.createWorldOpenFlows().createFreshLevel(WORLD, settings,
                            new WorldOptions(14687, false, false), WorldPresets::createFlatWorldDimensions, game.screen);
                }
            }
            case JOINING -> {
                if (!inWorld(game)) return;
                game.mouseHandler.releaseMouse();
                var server = game.getSingleplayerServer();
                var player = game.player.getUUID();
                next(Stage.POSITIONING);
                server.execute(() -> {
                    var world = server.overworld();
                    world.getGameRules().set(GameRules.ADVANCE_TIME, false, server);
                    world.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
                    world.setDayTime(6000);
                    world.setWeatherParameters(6000, 0, false, false);
                    server.getPlayerList().getPlayer(player).connection.teleport(0.5, -60, 0.5, 45, 12);
                });
            }
            case POSITIONING -> {
                if (!inWorld(game)) return;
                if (Math.abs(game.player.getX() - 0.5) > 0.001 || Math.abs(game.player.getZ() - 0.5) > 0.001) {
                    if (frame % WARMUP == 0) {
                        System.out.println("SKIJA_GL_PROBE waiting for fixed camera from " + game.player.position());
                    }
                    return;
                }
                game.player.setYRot(45);
                game.player.setXRot(12);
                window = game.getWindow().handle();
                width = game.getWindow().getWidth();
                height = game.getWindow().getHeight();
                System.out.printf("SKIJA_GL_PROBE world_size=%dx%d camera=%s yaw=45 pitch=12 window=%d%n",
                        width, height, game.player.position(), window);
                next(Stage.HUD_WARMUP);
            }
            case HUD_WARMUP -> {
                if (frame < WARMUP) return;
                game.gui.getChat().addMessage(Component.literal("AtomLib GL experiment  ·  Chat sample 123"));
                next(Stage.HUD);
            }
            case HUD -> {
                if (!inWorld(game)) {
                    if (game.level != null && game.screen instanceof PauseScreen) {
                        System.out.println("SKIJA_GL_PROBE HUD sample restarted after the pause screen");
                        game.setScreen(null);
                        next(Stage.HUD);
                        return;
                    }
                    throw new IllegalStateException("Lost world during HUD sample (screen=" + game.screen
                            + ", overlay=" + game.getOverlay() + ")");
                }
                if (frame <= WARMUP) return;
                hud[frame - WARMUP - 1] = interval;
                if (frame != WARMUP + SAMPLES) return;
                capture(game, "hud");
                openPanel(game, Stage.FIRST_OPEN);
            }
            case FIRST_OPEN -> {
                requirePanel(game);
                opening[frame - 1] = interval;
                if (frame == OPENING_SAMPLES) {
                    System.out.println("SKIJA_GL_PROBE first_open_ns=" + opening[0]);
                    next(Stage.PANEL_WARMUP);
                }
            }
            case PANEL_WARMUP -> {
                if (frame >= WARMUP) next(Stage.PANEL);
            }
            case PANEL -> {
                requirePanel(game);
                panel[frame - 1] = interval;
                if (frame != SAMPLES) return;
                capture(game, "panel");
                saveSamples();
                GLFW.glfwSetWindowSize(window, width + 96, height + 64);
                next(Stage.RESIZE);
            }
            case RESIZE -> {
                if (frame < 40 || game.getWindow().getWidth() == width) return;
                requirePanel(game);
                capture(game, "resized");
                game.screen.onClose();
                next(Stage.CLOSED);
            }
            case CLOSED -> {
                if (frame < 40 || !inWorld(game)) return;
                capture(game, "closed");
                next(Stage.DISCONNECTING);
                // Leave through the same entry as the pause menu, outside the presentation callback.
                game.schedule(() -> {
                    game.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
                    next(Stage.REJOIN);
                    openWorld(game);
                });
            }
            case REJOIN -> {
                if (!inWorld(game)) return;
                openPanel(game, Stage.REOPEN);
            }
            case REOPEN -> {
                if (frame < 60) return;
                requirePanel(game);
                capture(game, "reopened");
                System.out.printf("SKIJA_GL_PROBE PASS resize=%dx%d same_window=%s%n",
                        game.getWindow().getWidth(), game.getWindow().getHeight(), window == game.getWindow().handle());
                next(Stage.DONE);
                game.stop();
            }
            case DISCONNECTING, DONE -> { }
        }
    }

    private static boolean inWorld(Minecraft game) {
        return game.player != null && game.level != null && game.screen == null && game.getOverlay() == null;
    }

    private static void openPanel(Minecraft game, Stage target) {
        next(target);
        prior = System.nanoTime();
        game.openChatScreen(ChatComponent.ChatMethod.MESSAGE);
    }

    private static void openWorld(Minecraft game) {
        game.createWorldOpenFlows().openWorld(WORLD, () -> game.setScreen(new TitleScreen()));
    }

    private static void requirePanel(Minecraft game) {
        if (game.screen == null || !game.screen.getClass().getSimpleName().equals("AtomChatScreen")) {
            throw new IllegalStateException("Expected the real AtomChat panel in " + stage + ", got " + game.screen);
        }
    }

    private static void next(Stage next) {
        stage = next;
        frame = 0;
    }

    private static void saveSamples() {
        StringBuilder csv = new StringBuilder("frame,hud_ns,panel_ns\n");
        for (int i = 0; i < SAMPLES; i++) {
            csv.append(i + 1).append(',').append(hud[i]).append(',').append(panel[i]).append('\n');
        }
        try {
            Files.writeString(EVIDENCE.resolve("frames.csv"), csv);
            StringBuilder openingCsv = new StringBuilder("frame,interval_ns\n");
            for (int i = 0; i < OPENING_SAMPLES; i++) {
                openingCsv.append(i + 1).append(',').append(opening[i]).append('\n');
            }
            Files.writeString(EVIDENCE.resolve("first-open.csv"), openingCsv);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void capture(Minecraft game, String label) {
        if (game.screen != null && game.screen.getClass().getSimpleName().equals("AtomChatScreen")) {
            try {
                var blur = game.screen.getClass().getDeclaredField("blurDrawnThisFrame");
                blur.setAccessible(true);
                System.out.printf("SKIJA_GL_PROBE screenshot=%s blur_drawn=%s%n", label, blur.getBoolean(game.screen));
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Cannot read the AtomChat 1.1.0 blur outcome", failure);
            }
        }
        int w = game.getWindow().getWidth(), h = game.getWindow().getHeight();
        int readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        int readBuffer = glGetInteger(GL_READ_BUFFER);
        int packBuffer = glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING);
        int packAlignment = glGetInteger(GL_PACK_ALIGNMENT);
        int packLength = glGetInteger(GL_PACK_ROW_LENGTH);
        int packSkipPixels = glGetInteger(GL_PACK_SKIP_PIXELS);
        int packSkipRows = glGetInteger(GL_PACK_SKIP_ROWS);
        var pixels = MemoryUtil.memAlloc(w * h * 4);
        try (var image = new NativeImage(w, h, false)) {
            glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
            glReadBuffer(GL_BACK);
            glPixelStorei(GL_PACK_ALIGNMENT, 1);
            glPixelStorei(GL_PACK_ROW_LENGTH, 0);
            glPixelStorei(GL_PACK_SKIP_PIXELS, 0);
            glPixelStorei(GL_PACK_SKIP_ROWS, 0);
            glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
            int error = GL11C.glGetError();
            if (error != GL_NO_ERROR) throw new IllegalStateException("OpenGL error " + error + " during " + label);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int offset = ((h - 1 - y) * w + x) * 4;
                    int rgb = Byte.toUnsignedInt(pixels.get(offset)) | Byte.toUnsignedInt(pixels.get(offset + 1)) << 8
                            | Byte.toUnsignedInt(pixels.get(offset + 2)) << 16;
                    image.setPixelABGR(x, y, 0xff000000 | rgb);
                }
            }
            Files.createDirectories(EVIDENCE);
            image.writeToFile(EVIDENCE.resolve(label + ".png"));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        } finally {
            glPixelStorei(GL_PACK_ALIGNMENT, packAlignment);
            glPixelStorei(GL_PACK_ROW_LENGTH, packLength);
            glPixelStorei(GL_PACK_SKIP_PIXELS, packSkipPixels);
            glPixelStorei(GL_PACK_SKIP_ROWS, packSkipRows);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, packBuffer);
            glReadBuffer(readBuffer);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
            MemoryUtil.memFree(pixels);
        }
    }
}
