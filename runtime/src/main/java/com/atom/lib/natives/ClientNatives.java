// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import com.atom.lib.NativePreparation.Source;
import com.atom.lib.NativePreparation.State;
import com.atom.lib.NativePreparation.Status;
import io.github.humbleui.skija.impl.Library;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Loader and runtime integration for the process-wide client native paths. */
public final class ClientNatives {
    private static final System.Logger LOGGER = System.getLogger("AtomLib");
    private static final String SKIJA_DIRECTORY_PROPERTY = "skija.library.path";
    private static Client client;
    private static volatile boolean hostSkija;
    private static volatile Path skijaLibrary;
    private static volatile Status status = new Status(State.NOT_STARTED, "", "", null);

    private ClientNatives() {}

    private record Client(Path gameDirectory, BooleanSupplier hostYoga, Consumer<Path> configureYoga, Runnable loadYoga) {}

    public static synchronized void start(Path gameDirectory, BooleanSupplier hostYoga, Consumer<Path> configureYoga,
                                          Runnable loadYoga) {
        if (client != null) return;
        client = new Client(gameDirectory, hostYoga, configureYoga, loadYoga);
        status = new Status(State.PREPARING, "", "", null);
        try {
            NativePlatform platform = NativePlatform.detect();
            if (platform.os().equals("windows")) {
                prepareWindows(platform, null);
                return;
            }
            schedule(platform, null, null);
        } catch (IOException | RuntimeException | LinkageError failure) {
            failed("", failure, false);
        }
    }

    public static Status status() { return status; }

    /** Whether native preparation left Skija loading to a launcher or another host. */
    public static boolean usesHostSkija() { return hostSkija; }

    /** Exact JNI library loaded by the client, when it was selected from an explicit path. */
    public static Path skijaLibrary() { return skijaLibrary; }

    public static synchronized void reportLoadFailure(LinkageError failure) {
        if (status.state() == State.AVAILABLE) failed(status.platform(), failure, false);
    }

    public static void requireAvailable() {
        Status current = status;
        // Standalone hosts choose their own classpath and explicitly open the runtime.
        if (current.state() == State.NOT_STARTED || current.state() == State.AVAILABLE) return;
        throw new IllegalStateException(current.state() == State.PREPARING
                ? "AtomLib native preparation is still running"
                : "AtomLib native preparation failed: " + current.detail(), current.failure());
    }

    public static synchronized boolean retry(Source source) {
        return restart(Objects.requireNonNull(source), null);
    }

    public static synchronized boolean retryConfiguredSource() {
        return restart(null, null);
    }

    public static synchronized boolean importBundle(Path zip) {
        Objects.requireNonNull(zip);
        return status.supportsOfflineImport() && restart(Source.OFFLINE, zip);
    }

    private static boolean restart(Source source, Path zip) {
        if (client == null || !status.retryable()) return false;
        try {
            schedule(NativePlatform.detect(), source, zip);
            return true;
        } catch (IOException | RuntimeException failure) {
            failed("", failure, true);
            return false;
        }
    }

    private static void prepareWindows(NativePlatform platform, Path zip) {
        try {
            prepareWindowsSkija(platform, zip);
            status = new Status(State.AVAILABLE, platform.id(), "", null);
        } catch (IOException failure) {
            failed(platform.id(), failure, true);
        } catch (RuntimeException | LinkageError failure) {
            failed(platform.id(), failure, false);
        }
    }

    private static void prepareWindowsSkija(NativePlatform platform, Path zip) throws IOException {
        if (alreadyLoaded()) {
            initializeSkija(null);
            return;
        }
        String previous = System.getProperty(SKIJA_DIRECTORY_PROPERTY);
        boolean configured = hasConfiguredSkija(previous);
        var bundled = NativeManifest.bundledWindowsSkija(platform);
        if (bundled == null && !configured) {
            // Development classpath: allow upstream resource discovery without clearing a new override.
            if (previous != null) System.getProperties().remove(SKIJA_DIRECTORY_PROPERTY, previous);
            return;
        }
        Path prepared = configured ? null : NativeCache.installWindowsSkija(bundled, zip, Duration.ofSeconds(10));
        initializeSkija(prepared);
    }

    private static void schedule(NativePlatform platform, Source source, Path zip) {
        Client configuration = client;
        status = new Status(State.PREPARING, platform.id(), "", null);
        LOGGER.log(System.Logger.Level.INFO, "Preparing AtomLib native libraries for {0}", platform.id());
        Thread worker = new Thread(() -> prepare(configuration, platform, source, zip), "AtomLib native preparation");
        worker.setDaemon(true);
        worker.start();
    }

    private static void prepare(Client configuration, NativePlatform platform, Source selection, Path zip) {
        if (platform.os().equals("windows")) {
            prepareWindows(platform, zip);
            return;
        }
        boolean initializing = false;
        try {
            Source source = selection == null ? Source.valueOf(
                    System.getProperty("atomlib.natives.source", "auto").strip().toUpperCase(Locale.ROOT)) : selection;
            // Android launchers may not expose Skija until their native files are ready.
            boolean android = platform.os().equals("android");
            boolean skijaProvided = hasConfiguredSkija() || (!android && alreadyLoaded());
            Path preparedSkija = null;
            boolean yogaProvided = configuration.hostYoga().getAsBoolean();
            if (!skijaProvided || !yogaProvided || zip != null) {
                var plan = NativeManifest.load(platform, skijaProvided, yogaProvided);
                var cache = new NativeCache(platform.cacheDirectory(configuration.gameDirectory()), platform.id());
                Duration timeout = Duration.ofMinutes(4);
                if (plan.bundledYoga() != null) {
                    Path yoga = cache.installBundled(plan.bundledYoga(), Duration.ofSeconds(10));
                    configuration.configureYoga().accept(yoga.getParent());
                }
                Map<NativeManifest.Entry, Path> libraries;
                try {
                    libraries = cache.prepare(plan.artifacts(), plan.bundle(), zip, source, timeout,
                            detail -> status = new Status(State.PREPARING, platform.id(), detail, null));
                } catch (IOException failure) {
                    // Another mod can finish loading Skija while a download is in flight.
                    // Never conceal a rejected import, missing Yoga or interrupted preparation.
                    if (zip != null || Thread.currentThread().isInterrupted() || plan.artifacts().size() != 1
                            || !plan.artifacts().get(0).entries().get(0).isSkija() || !alreadyLoaded()) throw failure;
                    LOGGER.log(System.Logger.Level.INFO, "Using already loaded Skija after native transfer failed", failure);
                    libraries = Map.of();
                }
                for (var library : libraries.entrySet()) {
                    Path directory = library.getValue().getParent();
                    if (library.getKey().isSkija()) {
                        preparedSkija = library.getValue();
                    } else {
                        configuration.configureYoga().accept(directory);
                    }
                }
            }
            status = new Status(State.PREPARING, platform.id(), "Loading Skija and Yoga", null);
            initializing = true;
            // Library.load() uses this monitor too. Keep JNI loading and routing together.
            synchronized (Library.class) {
                initializeSkija(preparedSkija);
                if (android && !System.getProperty("org.lwjgl.opengl.libname", "").isBlank()) {
                    if (preparedSkija != null && preparedSkija.toRealPath().equals(skijaLibrary) && !hostSkija) {
                        SkijaGlRedirector.afterLibraryLoad(skijaLibrary);
                    } else {
                        LOGGER.log(System.Logger.Level.WARNING, "Host owns Skija; leaving its GL routing unchanged");
                    }
                }
            }
            configuration.loadYoga().run();
            status = new Status(State.AVAILABLE, platform.id(), "", null);
            LOGGER.log(System.Logger.Level.INFO, "AtomLib native libraries ready for {0}", platform.id());
        } catch (IOException | RuntimeException | LinkageError failure) {
            failed(platform.id(), failure, !initializing);
        }
    }

    /** Load Skija and remember the selected file without guessing about a preloaded host library. */
    public static void loadSkija() {
        requireAvailable();
        initializeSkija(null);
    }

    private static void initializeSkija(Path prepared) {
        synchronized (Library.class) {
            if (Library._loaded) {
                if (skijaLibrary == null && !hostSkija) {
                    hostSkija = true;
                    LOGGER.log(System.Logger.Level.WARNING,
                            "Reusing preloaded Skija; host JNI path and version unknown, binding: {0}",
                            Library.class.getResource("Library.class"));
                }
                return;
            }
            String directory = System.getProperty(SKIJA_DIRECTORY_PROPERTY);
            // Recheck overrides after the download, under the official loader lock.
            if (prepared != null && !hasConfiguredSkija(directory)) {
                checkManagedBinding();
                loadSkijaFile(prepared);
                LOGGER.log(System.Logger.Level.INFO, "Managed Skija 0.143.18 JNI: {0}, binding: {1}",
                        skijaLibrary, Library.class.getResource("Library.class"));
            } else if ("true".equals(System.getProperty("skija.loadFromLibraryPath"))) {
                LOGGER.log(System.Logger.Level.INFO, "Using host Skija from java.library.path (version unverified)");
                Library._loadFromLibraryPath();
                hostSkija = true;
            } else if (directory != null) {
                Path configured = Path.of(directory, System.mapLibraryName("skija"));
                LOGGER.log(System.Logger.Level.INFO, "Using host Skija JNI {0} (version unverified)", configured);
                loadSkijaFile(configured);
                hostSkija = true;
            } else {
                Library.load();
                hostSkija = true;
            }
        }
    }

    // 0.143.17 passes four floats; the packaged 0.143.18 JNI expects a Rect.
    // Inspect the resolved class without triggering its static native loader.
    static void checkManagedBinding() {
        try {
            io.github.humbleui.skija.Path.class.getDeclaredMethod("_nFillWithPaint",
                    long.class, long.class, long.class, io.github.humbleui.types.Rect.class, float[].class);
        } catch (NoSuchMethodException incompatible) {
            throw new LinkageError("Incompatible Skija Java binding for AtomLib JNI (requires 0.143.18 Path ABI): "
                    + io.github.humbleui.skija.Path.class.getResource("Path.class"), incompatible);
        }
    }

    private static void loadSkijaFile(Path library) {
        try {
            // Use the same real file for loading and symbol binding.
            Path selected = library.toRealPath();
            Library._loadFromFile(selected.toFile());
            skijaLibrary = selected;
        } catch (IOException failure) {
            var linkage = new UnsatisfiedLinkError("Cannot resolve Skija native: " + library);
            linkage.initCause(failure);
            throw linkage;
        }
    }

    private static boolean alreadyLoaded() {
        // Forge puts Skija in a separate module. A resource lookup on AtomLib's
        // module cannot see it, even when the loader can resolve the binding.
        try {
            Class.forName("io.github.humbleui.skija.impl.Library", false, ClientNatives.class.getClassLoader());
        } catch (ClassNotFoundException absent) {
            return false;
        }
        return Library._loaded;
    }

    private static boolean hasConfiguredSkija() {
        return hasConfiguredSkija(System.getProperty(SKIJA_DIRECTORY_PROPERTY));
    }

    private static boolean hasConfiguredSkija(String directory) {
        if ("true".equals(System.getProperty("skija.loadFromLibraryPath"))) return true;
        if (directory == null) return false;
        // Skija tries an explicit directory before its bundled resources and does not recover from a missing file there.
        try {
            return Files.isRegularFile(new File(directory, System.mapLibraryName("skija")).toPath());
        } catch (InvalidPathException ignored) {
            return false;
        }
    }

    private static void failed(String platform, Throwable failure, boolean retryable) {
        status = new Status(State.FAILED, platform, failure.getMessage(), failure, retryable);
        LOGGER.log(System.Logger.Level.WARNING, "AtomLib native preparation failed for " + platform, failure);
    }
}
