// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.runtime;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.impl.Library;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeLoadingTest {
    @Test void classLoadingDoesNotInitializeNativeAndCloseDoesNotUnload() throws Exception {
        Set<String> classpath = probeClasspath();
        addHostNative(classpath);
        String output = runProbe(classpath);
        for (String expected : List.of("before=false", "afterClasses=false", "opened=true", "afterClose=true"))
            assertTrue(output.contains(expected), output);
    }

    @Test void hostAlreadyLoadedWithoutPathNeedsNoOfflineDownload(@TempDir Path game) throws Exception {
        var classpath = preparationClasspath();
        addHostNative(classpath);
        String output = runProbe(classpath, game.toString(), "Linux", "6.8.0-desktop", "host-first");
        for (String expected : List.of("state=AVAILABLE", "loaded=true", "skijaPath=null"))
            assertTrue(output.contains(expected), output);
    }

    private static void addHostNative(Set<String> classpath) throws Exception {
        // Locate the native jar without changing production startup or relying on global library paths.
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        String arch = Set.of("aarch64", "arm64").contains(System.getProperty("os.arch")) ? "arm64" : "x64";
        String platform = windows ? "windows" : "linux";
        String binary = windows ? "skija.dll" : "libskija.so";
        var resource = Library.class.getClassLoader().getResource("io/github/humbleui/skija/" + platform + "/" + arch + "/" + binary);
        assertNotNull(resource, "Current-platform native test runtime must be configured");
        var nativeJar = (java.net.JarURLConnection) resource.openConnection();
        classpath.add(Path.of(nativeJar.getJarFileURL().toURI()).toString());
    }

    @Test void launcherOsVersionSelectsAndroidWithoutLauncherEnvironment(@TempDir Path game) throws Exception {
        String output = runProbe(preparationClasspath(), game.toString(), "Linux", "Android-17", "android-cold");
        var trace = java.nio.file.Files.readString(game.resolve("class-load.log"));
        assertTrue(trace.contains("com.atom.lib.natives.ClientNatives"));
        assertFalse(trace.contains("io.github.humbleui.skija.impl.Library source:"));
        assertTrue(output.contains("platform=android-arm64"), output);
    }

    @Test void missingSkijaOverrideLeavesDesktopPreparationRetryable(@TempDir Path game) throws Exception {
        String output = runProbe(preparationClasspath(), game.toString(), "Linux", "6.8.0-desktop");
        for (String expected : List.of("platform=linux-arm64", "state=FAILED", "retryable=true",
                "Native cache missing or damaged", "loaded=false")) assertTrue(output.contains(expected), output);
    }

    @Test void coldOfflineCacheFailsBeforeResolvingSkijaClasses(@TempDir Path game) throws Exception {
        Set<String> classpath = preparationClasspath();
        classpath.remove(Path.of(Library.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        String output = runProbe(classpath, game.toString(), "Linux", "6.8.0-desktop", "without-skija");
        for (String expected : List.of("state=FAILED", "retryable=true", "Native cache missing or damaged",
                "loadRejected=AtomLib native preparation is still running",
                "loadRejected=AtomLib native preparation failed")) assertTrue(output.contains(expected), output);
    }

    @Test void missingSkijaOverrideDoesNotSuppressTheBundledWindowsLibrary(@TempDir Path game) throws Exception {
        String output = runProbe(preparationClasspath(), game.toString(), "Windows 11", "10.0");
        for (String expected : List.of("platform=windows-arm64", "state=AVAILABLE", "skijaPath=null"))
            assertTrue(output.contains(expected), output);
    }

    private static Set<String> preparationClasspath() throws Exception {
        Set<String> classpath = probeClasspath();
        var manifest = AtomLibRuntime.class.getResource("/META-INF/atomlib/native-artifacts.properties");
        assertNotNull(manifest, "Native manifest must be generated for the test runtime");
        classpath.add(Path.of(manifest.toURI()).getParent().getParent().getParent().toString());
        return classpath;
    }

    private static Set<String> probeClasspath() throws Exception {
        Set<String> classpath = new LinkedHashSet<>();
        for (Class<?> type : List.of(NativeLoadingProbe.class, AtomLibRuntime.class, Rect.class, Library.class, io.github.humbleui.types.Rect.class))
            classpath.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        return classpath;
    }

    private static String runProbe(Set<String> classpath, String... args) throws Exception {
        boolean windows = File.separatorChar == '\\';
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString(),
                "-cp", String.join(File.pathSeparator, classpath), NativeLoadingProbe.class.getName()));
        if (args.length > 3 && args[3].equals("android-cold")) command.add(1, "-Xlog:class+load=info:file=class-load.log");
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        if (args.length > 3 && args[3].equals("android-cold")) builder.directory(new File(args[0]));
        for (String hint : List.of("POJAV_NATIVEDIR", "FCL_NATIVEDIR", "ZALITH_VERSION_CODE", "ANDROID_ROOT"))
            builder.environment().remove(hint);
        Process process = builder.start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Native probe timed out");
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, process.exitValue(), output);
            return output;
        } finally { process.destroyForcibly(); }
    }
}
