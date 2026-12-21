// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import com.atom.lib.NativePreparation;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class NativeCacheTest {
    private static final byte[] LIBRARY = {10, 20, 30};
    private static final String ENTRY = "linux/x64/libskija.so";
    private static final String PACK_ENTRY = "skija/0.143.18/libskija.so";
    @TempDir Path temp;

    @Test void fallsBackRepairsCorruptionAndReusesTheVerifiedFileOffline() throws Exception {
        byte[] jar = archive(ENTRY, LIBRARY);
        var mirrorCalls = new AtomicInteger();
        var centralCalls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mirror", exchange -> {
            mirrorCalls.incrementAndGet();
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        server.createContext("/central", exchange -> {
            centralCalls.incrementAndGet();
            exchange.sendResponseHeaders(200, jar.length);
            try (var response = exchange.getResponseBody()) { response.write(jar); }
        });
        server.start();
        try {
            var entry = new NativeManifest.Entry(ENTRY, PACK_ENTRY, blob(LIBRARY));
            var artifact = new NativeManifest.Archive(blob(jar),
                    List.of(url(server, "/mirror"), url(server, "/central")), List.of(entry));
            NativeCache cache = new NativeCache(temp, "linux-x64");
            Path file = cache.prepare(List.of(artifact), null, null, NativePreparation.Source.AUTO,
                    Duration.ofSeconds(8), ignored -> {}).get(entry);
            assertArrayEquals(LIBRARY, Files.readAllBytes(file));
            assertEquals(1, mirrorCalls.get());
            assertEquals(1, centralCalls.get());
            assertEquals(file, cache.prepare(List.of(artifact), null, null, NativePreparation.Source.OFFLINE,
                    Duration.ofSeconds(8), ignored -> {}).get(entry));
            Files.write(file, new byte[]{30, 20, 10});
            assertThrows(IOException.class, () -> cache.prepare(List.of(artifact), null, null,
                    NativePreparation.Source.OFFLINE, Duration.ofSeconds(8), ignored -> {}));
            cache.prepare(List.of(artifact), null, null, NativePreparation.Source.AUTO,
                    Duration.ofSeconds(8), ignored -> {});
            assertArrayEquals(LIBRARY, Files.readAllBytes(file));
            assertEquals(2, mirrorCalls.get());
            assertEquals(2, centralCalls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test void autoUsesDesktopBundleOnlyAfterIndividualYogaSourcesFail() throws Exception {
        var entry = new NativeManifest.Entry("libyoga.so", "yoga/1/libyoga.so", blob(LIBRARY));
        byte[] jar = archive(entry.jarPath(), LIBRARY);
        byte[] zip = archive(entry.packPath(), LIBRARY);
        var calls = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            calls.add(path);
            if (path.equals("/bundle") || path.equals("/good")) {
                byte[] payload = path.equals("/bundle") ? zip : jar;
                exchange.sendResponseHeaders(200, payload.length);
                try (var output = exchange.getResponseBody()) { output.write(payload); }
            } else {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
            }
        });
        server.start();
        try {
            var bundle = new NativeManifest.Archive(blob(zip), List.of(url(server, "/bundle")), List.of(entry));
            var cache = new NativeCache(temp, "linux-x64");
            var unavailable = new NativeManifest.Archive(blob(jar),
                    List.of(url(server, "/mirror"), url(server, "/origin")), List.of(entry));
            var timeout = Duration.ofSeconds(8);
            assertThrows(IOException.class, () -> cache.prepare(List.of(unavailable), bundle, null,
                    NativePreparation.Source.MIRROR, timeout, ignored -> {}));
            assertFalse(calls.contains("/bundle"));
            calls.clear();
            var installed = cache.prepare(List.of(unavailable), bundle, null, NativePreparation.Source.AUTO, timeout, ignored -> {});
            assertEquals(List.of("/mirror", "/origin", "/bundle"), calls);
            assertArrayEquals(LIBRARY, Files.readAllBytes(installed.get(entry)));
            calls.clear();
            var good = new NativeManifest.Archive(blob(jar), List.of(url(server, "/good")), List.of(entry));
            new NativeCache(temp, "macos-x64").prepare(List.of(good), bundle, null,
                    NativePreparation.Source.AUTO, timeout, ignored -> {});
            assertEquals(List.of("/good"), calls);
        } finally {
            server.stop(0);
        }
    }

    @Test void importsTheSameCacheEntryAndRejectsArchiveTraversal() throws Exception {
        var entry = new NativeManifest.Entry(ENTRY, PACK_ENTRY, blob(LIBRARY));
        byte[] zip = archive(PACK_ENTRY, LIBRARY);
        var requested = new NativeManifest.Archive(blob(archive(ENTRY, LIBRARY)),
                List.of(), List.of(entry));
        var bundle = new NativeManifest.Archive(blob(zip), List.of(), List.of(entry));
        NativeCache cache = new NativeCache(temp.resolve("cache"), "linux-x64");
        Path imported = temp.resolve("offline.zip");
        Files.write(imported, archive("../libskija.so", LIBRARY));
        var badBundle = new NativeManifest.Archive(blob(Files.readAllBytes(imported)), List.of(), List.of(entry));
        assertThrows(IOException.class, () -> cache.prepare(List.of(requested), badBundle, imported,
                NativePreparation.Source.OFFLINE, Duration.ofSeconds(8), ignored -> {}));
        Files.write(imported, zip);
        var installed = cache.prepare(List.of(requested), bundle, imported, NativePreparation.Source.OFFLINE,
                Duration.ofSeconds(8), ignored -> {});
        assertArrayEquals(LIBRARY, Files.readAllBytes(installed.get(entry)));
        assertEquals(installed, cache.prepare(List.of(requested), bundle, null, NativePreparation.Source.OFFLINE,
                Duration.ofSeconds(8), ignored -> {}));
    }

    @Test void importsThePublishedAndroidSkijaArchiveWithoutNetworkAccess() throws Exception {
        var entry = new NativeManifest.Entry(ENTRY, PACK_ENTRY, blob(LIBRARY));
        byte[] jar = archive(ENTRY, LIBRARY);
        var artifact = new NativeManifest.Archive(blob(jar), List.of(), List.of(entry));
        var offline = new NativeManifest.Archive(blob(jar), List.of(), List.of(entry), false);
        var cache = new NativeCache(temp.resolve("cache"), "android-arm64");
        Path imported = temp.resolve("skija.jar");
        Files.write(imported, archive(ENTRY, new byte[]{4, 3, 2}));
        assertThrows(IOException.class, () -> cache.prepare(List.of(artifact), offline, imported,
                NativePreparation.Source.OFFLINE, Duration.ofSeconds(8), ignored -> {}));
        Files.write(imported, jar);
        var installed = cache.prepare(List.of(artifact), offline, imported, NativePreparation.Source.OFFLINE,
                Duration.ofSeconds(8), ignored -> {});
        assertArrayEquals(LIBRARY, Files.readAllBytes(installed.get(entry)));
        assertEquals(installed, cache.prepare(List.of(artifact), offline, null, NativePreparation.Source.OFFLINE,
                Duration.ofSeconds(8), ignored -> {}));
    }

    @Test void releaseAssetRedirectIsLimitedToTrustedRepositoriesAndTheGithubAssetHost() {
        var release = URI.create("https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.10.0/skija.jar");
        var asset = URI.create("https://release-assets.githubusercontent.com/example?signature=1");
        assertEquals(asset, NativeDownload.releaseAssetRedirect(release, asset.toString()));
        var upstream = URI.create("https://github.com/HumbleUI/Skija/releases/download/0.143.18/skija-linux-x64-0.143.18.jar");
        assertEquals(asset, NativeDownload.releaseAssetRedirect(upstream, asset.toString()));
        assertNull(NativeDownload.releaseAssetRedirect(upstream, "https://example.org/skija.jar"));
        assertNull(NativeDownload.releaseAssetRedirect(release, "http://release-assets.githubusercontent.com/example"));
        assertNull(NativeDownload.releaseAssetRedirect(release, "https://release-assets.githubusercontent.com.evil.test/example"));
        assertNull(NativeDownload.releaseAssetRedirect(release, "/relative"));
        assertNull(NativeDownload.releaseAssetRedirect(URI.create("https://github.com/another/repo/releases/download/v1/skija.jar"), asset.toString()));
    }

    @Test void concurrentPreparationsShareOneDownloadAndRedirectsAreNotFollowed() throws Exception {
        byte[] jar = archive(ENTRY, LIBRARY);
        var redirectedCalls = new AtomicInteger();
        var downloads = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/redirected");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.createContext("/redirected", exchange -> {
            redirectedCalls.incrementAndGet();
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.createContext("/good", exchange -> {
            downloads.incrementAndGet();
            exchange.sendResponseHeaders(200, jar.length);
            try (var response = exchange.getResponseBody()) { response.write(jar); }
        });
        server.start();
        try {
            var entry = new NativeManifest.Entry(ENTRY, PACK_ENTRY, blob(LIBRARY));
            var artifact = new NativeManifest.Archive(blob(jar),
                    List.of(url(server, "/redirect"), url(server, "/good")), List.of(entry));
            var first = prepareInBackground(artifact);
            var second = prepareInBackground(artifact);
            assertEquals(first.get(), second.get());
            assertEquals(0, redirectedCalls.get());
            assertEquals(1, downloads.get());
        } finally {
            server.stop(0);
        }
    }

    @Test void stalledTruncatedAndCorruptResponsesLeaveNoPartialNative() throws Exception {
        byte[] jar = archive(ENTRY, LIBRARY);
        var unblock = new CountDownLatch(1);
        var executor = Executors.newCachedThreadPool();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/stalled", exchange -> {
            exchange.sendResponseHeaders(200, jar.length);
            try (var response = exchange.getResponseBody()) {
                response.write(jar, 0, 1);
                response.flush();
                unblock.await(30, TimeUnit.SECONDS);
            } catch (IOException ignored) {
                // The stalled response must be abandoned before the next source.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        server.createContext("/short", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (var response = exchange.getResponseBody()) { response.write(jar, 0, jar.length / 2); }
        });
        byte[] corrupt = jar.clone();
        corrupt[20] ^= 1;
        server.createContext("/wrong", exchange -> {
            exchange.sendResponseHeaders(200, corrupt.length);
            try (var response = exchange.getResponseBody()) { response.write(corrupt); }
        });
        server.createContext("/missing", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            var entry = new NativeManifest.Entry(ENTRY, PACK_ENTRY, blob(LIBRARY));
            var artifact = new NativeManifest.Archive(blob(jar),
                    List.of(url(server, "/stalled"), url(server, "/short"), url(server, "/wrong"), url(server, "/missing")),
                    List.of(entry));
            // Leave room for connection setup before the body idle timer fires.
            var error = assertThrows(IOException.class, () -> new NativeCache(temp, "linux-x64")
                    .prepare(List.of(artifact), null, null, NativePreparation.Source.AUTO, Duration.ofSeconds(80), ignored -> {}));
            assertTrue(error.getMessage().contains("stalled"), error.getMessage());
            assertTrue(error.getMessage().contains("ended early"), error.getMessage());
            assertTrue(error.getMessage().contains("checksum mismatch"), error.getMessage());
            assertTrue(error.getMessage().contains("404"), error.getMessage());
            assertTrue(error.getMessage().contains("expected " + jar.length + " bytes"), error.getMessage());
            assertTrue(error.getMessage().contains(" ms): HTTP 404"), error.getMessage());
            assertFalse(Files.exists(entry.cachePath(temp.resolve("linux-x64"))));
            try (var paths = Files.walk(temp)) {
                assertTrue(paths.noneMatch(path -> path.getFileName().toString().endsWith(".part")));
            }
        } finally {
            unblock.countDown();
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @Test void windowsImportsOnlyMatchingDllAndIcuTogether() throws Exception {
        byte[] dll = temp.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var library = new NativeManifest.Entry("win/skija.dll", "skija/win/skija.dll", blob(dll));
        var icu = new NativeManifest.Entry("win/icudtl.dat", "skija/win/icudtl.dat", blob(LIBRARY));
        var plan = new NativeManifest.WindowsSkija(library, icu);
        Path jar = temp.resolve("AtomLib.jar");
        Path directory = Path.of(System.getProperty("java.io.tmpdir"), "atomlib-skija-" + library.blob().sha256());
        try {
            for (boolean damaged : List.of(true, false)) {
                try (var out = new ZipOutputStream(Files.newOutputStream(jar))) {
                    out.putNextEntry(new ZipEntry(icu.jarPath()));
                    out.write(LIBRARY);
                    out.putNextEntry(new ZipEntry(library.jarPath()));
                    out.write(damaged ? new byte[dll.length] : dll);
                }
                if (damaged) {
                    assertThrows(IOException.class, () -> NativeCache.installWindowsSkija(plan, jar, Duration.ofSeconds(5)));
                    assertFalse(Files.exists(directory.resolve("icudtl.dat")));
                } else {
                    Path installed = NativeCache.installWindowsSkija(plan, jar, Duration.ofSeconds(5));
                    assertArrayEquals(dll, Files.readAllBytes(installed));
                    assertArrayEquals(LIBRARY, Files.readAllBytes(installed.resolveSibling("icudtl.dat")));
                }
            }
        } finally {
            Files.deleteIfExists(directory.resolve("skija.dll"));
            Files.deleteIfExists(directory.resolve("icudtl.dat"));
            Files.deleteIfExists(directory);
        }
    }

    @Test void detectsAndroidBeforeLinuxAndSelectsTheJvmArchitecture() throws Exception {
        assertEquals("android-arm64", NativePlatform.detect("Linux", "aarch64", "OpenJDK", "", true).id());
        assertEquals("android-x64", NativePlatform.detect("Linux", "amd64", "OpenJDK", "android", false).id());
        assertEquals("macos-x64", NativePlatform.detect("Mac OS X", "x86_64", "OpenJDK", "", false).id());
        assertThrows(IOException.class, () -> NativePlatform.detect("Linux", "armv7", "OpenJDK", "", false));
        assertThrows(IOException.class, () -> NativePlatform.detect("FreeBSD", "amd64", "OpenJDK", "", false));
    }

    @Test void androidManifestDownloadsSkijaForTheDetectedJvm() throws Exception {
        for (String architecture : List.of("aarch64", "amd64")) {
            String abi = architecture.equals("aarch64") ? "arm64" : "x64";
            var platform = NativePlatform.detect("Linux", architecture, "OpenJDK", "", true);
            var plan = NativeManifest.load(platform, false, false);
            assertEquals(1, plan.artifacts().size());
            assertFalse(plan.bundle().offlineBundleLayout());
            var skija = plan.artifacts().get(0);
            assertEquals(List.of("maven.aliyun.com", "repo.maven.apache.org"),
                    skija.sources().stream().map(URI::getHost).toList());
            for (URI source : skija.sources()) {
                assertTrue(source.getPath().endsWith("/skija-android-" + abi + "-0.143.18.jar"), source.toString());
            }
            assertEquals("io/github/humbleui/skija/android/" + abi + "/libskija.so",
                    skija.entries().get(0).jarPath());
            assertTrue(NativeManifest.load(platform, true, true).artifacts().isEmpty());
        }
    }

    @Test void androidLauncherHintsDoNotOverrideADesktopOs() throws Exception {
        assertEquals("windows-x64", NativePlatform.detect("Windows 11", "amd64", "OpenJDK", "", true).id());
        assertEquals("macos-arm64", NativePlatform.detect("Mac OS X", "aarch64", "OpenJDK", "", true).id());
        assertEquals("android-x64", NativePlatform.detect("Windows 11", "amd64", "OpenJDK", "android", false).id());
    }

    @Test void installsAndRepairsTheBundledYogaForEachAndroidArchitecture() throws Exception {
        for (String abi : List.of("arm64", "x64")) {
            var platform = new NativePlatform("android", abi);
            var plan = NativeManifest.load(platform, true, false);
            assertTrue(plan.artifacts().isEmpty());
            assertNull(NativeManifest.load(platform, false, true).bundledYoga());
            var cache = new NativeCache(temp, platform.id());
            var yoga = plan.bundledYoga();
            Path installed = cache.installBundled(yoga, Duration.ofSeconds(2));
            var binary = ByteBuffer.wrap(Files.readAllBytes(installed)).order(ByteOrder.LITTLE_ENDIAN);
            assertEquals(0x464c457f, binary.getInt(0));
            assertEquals(abi.equals("arm64") ? 183 : 62, binary.getShort(18));
            Files.write(installed, new byte[]{1, 2, 3});
            assertEquals(installed, cache.installBundled(yoga, Duration.ofSeconds(2)));
            assertEquals(yoga.blob(), blob(Files.readAllBytes(installed)));
        }
    }

    @Test void androidNativesStayInsideTheLaunchersPrivateStorage() throws Exception {
        Path data = Files.createDirectory(temp.resolve("data")).toRealPath();
        Path runtime = Files.createDirectory(data.resolve("jre"));
        Path appCache = Files.createDirectory(data.resolve("cache"));
        Path shared = Files.createDirectory(temp.resolve("shared"));
        var internal = Path.of("atomlib", "natives");
        assertEquals(runtime.resolve(internal), NativePlatform.androidCacheDirectory(data, runtime.toString(), appCache.toString()));
        assertEquals(appCache.resolve(internal), NativePlatform.androidCacheDirectory(data, shared.toString(), appCache.toString()));
        Path blockedRuntime = Files.createDirectory(data.resolve("blocked-runtime"));
        Files.createFile(blockedRuntime.resolve("atomlib"));
        assertEquals(appCache.resolve(internal), NativePlatform.androidCacheDirectory(data, blockedRuntime.toString(), appCache.toString()));
        assertThrows(IOException.class, () -> NativePlatform.androidCacheDirectory(data, shared.toString(), ""));
        assertEquals(shared.resolve("atomlib/natives"), new NativePlatform("linux", "x64").cacheDirectory(shared));
    }

    private CompletableFuture<Path> prepareInBackground(NativeManifest.Archive artifact) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return new NativeCache(temp, "linux-x64").prepare(List.of(artifact), null, null,
                        NativePreparation.Source.AUTO, Duration.ofSeconds(8), ignored -> {}).values().iterator().next();
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        });
    }

    private static URI url(HttpServer server, String path) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path);
    }

    private static NativeManifest.Blob blob(byte[] contents) throws Exception {
        return new NativeManifest.Blob(contents.length,
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents)));
    }

    private static byte[] archive(String entry, byte[] contents) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(contents);
        }
        return bytes.toByteArray();
    }
}
