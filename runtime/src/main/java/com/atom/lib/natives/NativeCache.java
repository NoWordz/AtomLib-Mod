// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.natives;

import com.atom.lib.NativePreparation;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

import static com.atom.lib.natives.NativeManifest.*;

final class NativeCache {
    private static final ReentrantLock LOCAL_LOCK = new ReentrantLock();
    private final Path root;

    NativeCache(Path cache, String platform) {
        root = cache.toAbsolutePath().normalize().resolve(platform);
    }

    Map<Entry, Path> prepare(List<Archive> artifacts, Archive bundle, Path offlineZip, NativePreparation.Source mode,
                             Duration timeout, Consumer<String> progress) throws IOException {
        long deadline = System.nanoTime() + timeout.toNanos();
        try {
            return prepareLocked(artifacts, bundle, offlineZip, mode, progress, deadline);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Native preparation interrupted", interrupted);
        }
    }

    Path installBundled(Entry entry, Duration timeout) throws IOException {
        return installBundled(entry, entry.cachePath(root), timeout);
    }

    static Path installWindowsSkija(NativeManifest.WindowsSkija skija, Path offlineJar, Duration timeout) throws IOException {
        // Skija's Windows loader uses the temporary directory to stay within
        // Windows DLL path limits even when the game is installed deeply.
        Path directory = Path.of(System.getProperty("java.io.tmpdir"), "atomlib-skija-" + skija.library().blob().sha256())
                .toAbsolutePath();
        if (offlineJar != null) {
            // Installation JARs differ by loader. Verify both payloads against the running mod's manifest.
            extract(offlineJar, List.of(skija.icu(), skija.library()), false,
                    entry -> directory.resolve(entry.library()), System.nanoTime() + timeout.toNanos());
            return directory.resolve(skija.library().library());
        }
        installBundled(skija.icu(), directory.resolve(skija.icu().library()), timeout);
        return installBundled(skija.library(), directory.resolve(skija.library().library()), timeout);
    }

    private static Path installBundled(Entry entry, Path target, Duration timeout) throws IOException {
        long deadline = System.nanoTime() + timeout.toNanos();
        if (verified(target, entry.blob(), deadline)) return target;
        Files.createDirectories(target.getParent());
        Path staged = Files.createTempFile(target.getParent(), ".bundled-", ".part");
        try (InputStream input = NativeCache.class.getResourceAsStream("/" + entry.jarPath())) {
            if (input == null) throw new IOException("Bundled AtomLib native is missing: " + entry.jarPath());
            verifyStream(input, staged, entry.blob(), deadline);
            try {
                Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveFailure) {
                // Another JVM can finish installing and map the same Windows DLL first.
                if (!verified(target, entry.blob(), deadline)) throw moveFailure;
            }
            return target;
        } finally {
            Files.deleteIfExists(staged);
        }
    }

    private Map<Entry, Path> prepareLocked(List<Archive> artifacts, Archive bundle, Path offlineZip,
                                            NativePreparation.Source mode, Consumer<String> progress, long deadline)
            throws IOException, InterruptedException {
        if (!LOCAL_LOCK.tryLock(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
            throw new IOException("Timed out waiting for AtomLib native cache");
        }
        try {
            Files.createDirectories(root);
            try (FileChannel channel = FileChannel.open(root.resolve(".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = lockCache(channel, deadline)) {
                if (offlineZip != null) importBundle(bundle, offlineZip, deadline, progress);
                List<Archive> missing = new ArrayList<>();
                Map<Entry, Path> result = new LinkedHashMap<>();
                for (Archive artifact : artifacts) {
                    boolean complete = true;
                    for (Entry entry : artifact.entries()) {
                        Path target = entry.cachePath(root);
                        result.put(entry, target);
                        complete &= verified(target, entry.blob(), deadline);
                    }
                    if (!complete) missing.add(artifact);
                }
                if (missing.isEmpty()) return result;
                if (mode == NativePreparation.Source.OFFLINE) {
                    throw new IOException("Native cache missing or damaged. Import the matching offline native package.");
                }
                var download = new NativeDownload();
                for (int i = 0; i < missing.size(); i++) {
                    remaining(deadline);
                    long remaining = deadline - System.nanoTime();
                    long reserve = Math.min(TimeUnit.SECONDS.toNanos(40), remaining / (missing.size() - i));
                    long archiveDeadline = deadline - (missing.size() - i - 1) * reserve;
                    // Skija already ends at GitHub. Yoga is small and published on Maven;
                    // reserve time for the larger signed-off release ZIP only for Yoga.
                    boolean fallback = mode == NativePreparation.Source.AUTO && bundle != null
                            && !bundle.sources().isEmpty() && !missing.get(i).entries().get(0).isSkija();
                    if (!fallback) {
                        download(missing.get(i), false, mode, archiveDeadline, download, progress);
                        continue;
                    }
                    long now = System.nanoTime();
                    long primaryDeadline = now + Math.min(TimeUnit.SECONDS.toNanos(40), (archiveDeadline - now) / 2);
                    try {
                        download(missing.get(i), false, mode, primaryDeadline, download, progress);
                    } catch (IOException primary) {
                        if (Thread.currentThread().isInterrupted()) throw primary;
                        try {
                            download(bundle, true, mode, deadline, download,
                                    detail -> progress.accept(primary.getMessage() + " | " + detail));
                            break; // The verified bundle contains all desktop libraries.
                        } catch (IOException failure) {
                            failure.addSuppressed(primary);
                            throw failure;
                        }
                    }
                }
                return result;
            }
        } finally {
            LOCAL_LOCK.unlock();
        }
    }

    private static FileLock lockCache(FileChannel channel, long deadline) throws IOException, InterruptedException {
        while (true) {
            remaining(deadline);
            FileLock lock = channel.tryLock();
            if (lock != null) return lock;
            Thread.sleep(50);
        }
    }

    private void importBundle(Archive bundle, Path zip, long deadline, Consumer<String> progress) throws IOException {
        if (bundle == null) throw new IOException("No matching offline native package");
        if (!Files.isRegularFile(zip)) throw new IOException("Offline native package does not exist: " + zip);
        progress.accept("Verifying offline native package");
        Path copy = Files.createTempFile(root, ".import-", ".part");
        try {
            try (InputStream input = Files.newInputStream(zip)) {
                verifyStream(input, copy, bundle.blob(), deadline);
            }
            extract(copy, bundle, bundle.offlineBundleLayout(), deadline);
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    private void download(Archive archive, boolean bundle, NativePreparation.Source mode, long deadline,
                          NativeDownload download, Consumer<String> progress) throws IOException, InterruptedException {
        var urls = archive.sources();
        List<Integer> order = sourceOrder(mode, urls, bundle);
        if (order.isEmpty()) throw new IOException("No configured native download for " + mode
                + " (" + archive.entries().get(0).library() + "). Use AUTO or import the matching offline native package.");
        List<String> failures = new ArrayList<>();
        for (int source = 0; source < order.size(); source++) {
            int index = order.get(source);
            URI uri = urls.get(index);
            progress.accept((failures.isEmpty() ? "" : String.join("; ", failures) + " | ")
                    + "Fetching " + (bundle ? "native bundle" : archive.entries().get(0).library())
                    + " from " + uri.getHost());
            Path staged = Files.createTempFile(root, ".download-", ".part");
            long now = System.nanoTime();
            long budget = (deadline - now) / (order.size() - source);
            try {
                // Keep time for the fallbacks even when a slow transfer still reports progress.
                long attemptDeadline = now + budget;
                download.fetch(uri, staged, archive.blob().size(), attemptDeadline);
                if (!verified(staged, archive.blob(), attemptDeadline)) throw new IOException("Archive checksum mismatch");
                extract(staged, archive, bundle, attemptDeadline);
                return;
            } catch (IOException failure) {
                failures.add(uri.getHost() + " (expected " + archive.blob().size()
                        + " bytes, " + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - now) + "/"
                        + TimeUnit.NANOSECONDS.toMillis(budget) + " ms): " + failure.getMessage());
            } finally {
                Files.deleteIfExists(staged);
            }
        }
        throw new IOException("Native download failed. " + String.join("; ", failures));
    }

    private List<Integer> sourceOrder(NativePreparation.Source mode, List<URI> urls, boolean bundle) {
        if (bundle && mode != NativePreparation.Source.AUTO) return List.of();
        // Use the manifest order for each artifact. A successful GitHub fallback
        // must not promote GitHub ahead of a mirror on the next transfer.
        var order = new ArrayList<Integer>();
        for (int index = 0; index < urls.size(); index++) {
            String host = urls.get(index).getHost();
            boolean central = "repo.maven.apache.org".equalsIgnoreCase(host);
            boolean mirror = !central && !"github.com".equalsIgnoreCase(host);
            if (mode == NativePreparation.Source.AUTO
                    || mode == NativePreparation.Source.MIRROR && mirror
                    || mode == NativePreparation.Source.CENTRAL && central) order.add(index);
        }
        return order;
    }

    private void extract(Path archive, Archive manifest, boolean bundle, long deadline) throws IOException {
        extract(archive, manifest.entries(), bundle, entry -> entry.cachePath(root), deadline);
    }

    private static void extract(Path archive, List<Entry> required, boolean bundle,
                                java.util.function.Function<Entry, Path> destination, long deadline) throws IOException {
        Map<Path, Path> stagedFiles = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Set<String> allowed = new HashSet<>();
            var names = new HashSet<String>();
            for (Entry entry : required) allowed.add(bundle ? entry.packPath() : entry.jarPath());
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String name = entry.getName();
                String checked = entry.isDirectory() ? name.substring(0, name.length() - 1) : name;
                boolean notice = name.equals("SOURCES.txt") || name.startsWith("licenses/") && name.endsWith(".txt");
                if (!safeName(checked) || !names.add(checked) || bundle && !notice && !allowed.contains(name)) {
                    throw new IOException("Unexpected or duplicate native archive entry: " + name);
                }
            }
            for (Entry entry : required) {
                Path target = destination.apply(entry);
                String path = bundle ? entry.packPath() : entry.jarPath();
                var member = zip.getEntry(path);
                if (member == null || member.isDirectory() || member.getSize() != entry.blob().size()) {
                    throw new IOException("Missing or invalid native archive entry: " + path);
                }
                if (verified(target, entry.blob(), deadline)) continue;
                Files.createDirectories(target.getParent());
                Path staged = Files.createTempFile(target.getParent(), ".native-", ".part");
                stagedFiles.put(target, staged);
                try (InputStream input = zip.getInputStream(member)) {
                    verifyStream(input, staged, entry.blob(), deadline);
                }
            }
            for (var staged : stagedFiles.entrySet()) {
                Files.move(staged.getValue(), staged.getKey(), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            for (Path staged : stagedFiles.values()) Files.deleteIfExists(staged);
        }
    }

    private static boolean verified(Path file, Blob blob, long deadline) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != blob.size()) return false;
        try (InputStream input = Files.newInputStream(file)) {
            return matches(input, null, blob, deadline);
        }
    }

    private static void verifyStream(InputStream input, Path target, Blob blob, long deadline) throws IOException {
        if (!matches(input, target, blob, deadline)) throw new IOException("Native file length or checksum mismatch");
    }

    private static boolean matches(InputStream input, Path target, Blob blob, long deadline) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        long count = 0;
        byte[] buffer = new byte[65536];
        try (var output = target == null ? java.io.OutputStream.nullOutputStream() : Files.newOutputStream(target)) {
            for (int read; (read = input.read(buffer)) != -1;) {
                remaining(deadline);
                count += read;
                if (count > blob.size()) return false;
                digest.update(buffer, 0, read);
                output.write(buffer, 0, read);
            }
        }
        return count == blob.size() && HexFormat.of().formatHex(digest.digest()).equals(blob.sha256());
    }

    private static void remaining(long deadline) throws IOException {
        if (deadline - System.nanoTime() <= 0) throw new IOException("Native preparation timed out");
    }
}
