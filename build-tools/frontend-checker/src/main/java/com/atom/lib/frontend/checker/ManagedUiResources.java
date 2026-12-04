package com.atom.lib.frontend.checker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Inventories opted-in project UI directories, including resources added during packaging. */
final class ManagedUiResources {
    private static final String ROOTS = "managedUiRoots";
    private static final String PREFIX = "resource.";
    private static final long MAX_RESOURCE_BYTES = 32L * 1024 * 1024;

    private ManagedUiResources() {}

    static List<String> inspectSources(List<Path> resourceRoots, Properties current, Properties reviewed)
            throws IOException {
        Set<String> managed = new TreeSet<>(roots(reviewed));
        managed.addAll(roots(current));
        if (managed.isEmpty()) return List.of();

        Set<String> errors = new TreeSet<>();
        for (Path resourceRoot : resourceRoots) {
            Path root = resourceRoot.toAbsolutePath().normalize();
            if (Files.notExists(root)) continue;
            Path realRoot = root.toRealPath();
            for (String relative : managed) {
                Path directory = root.resolve(relative);
                if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        || !directory.toRealPath().startsWith(realRoot)) {
                    errors.add("INVALID_MANAGED_UI_ROOT " + relative + " expected a directory inside the resource root");
                    continue;
                }
                Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                        String entry = root.relativize(file).toString().replace('\\', '/');
                        if (!attributes.isRegularFile()) {
                            errors.add("INVALID_UI_RESOURCE " + entry + " expected a regular file");
                        } else if (!current.containsKey(PREFIX + entry)) {
                            errors.add("UNREVIEWED_UI_RESOURCE " + entry);
                        }
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
        }
        return List.copyOf(errors);
    }

    static List<String> inspectArchive(Path archive, Properties approved, List<Path> resourceRoots)
            throws IOException {
        Set<String> managed = roots(approved);
        if (managed.isEmpty()) return List.of();

        List<String> errors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (var zip = new ZipFile(archive.toFile())) {
            for (ZipEntry member : zip.stream().filter(entry -> !entry.isDirectory())
                    .filter(entry -> inside(entry.getName(), managed)).toList()) {
                String entry = member.getName();
                if (!seen.add(entry)) {
                    errors.add("RESOURCE_AMBIGUOUS " + entry + " duplicate archive entry");
                    continue;
                }
                String expected = approved.getProperty(PREFIX + entry);
                if (expected == null) {
                    errors.add("UNREVIEWED_UI_RESOURCE " + entry + " in " + archive.getFileName());
                } else {
                    try (var input = zip.getInputStream(member)) {
                        if (!expected.equals(digest(input, entry))) {
                            errors.add("RESOURCE_CHANGED " + entry + " in " + archive.getFileName());
                        }
                    }
                }
            }
        }
        approved.stringPropertyNames().stream().filter(key -> key.startsWith(PREFIX))
                .map(key -> key.substring(PREFIX.length())).filter(entry -> inside(entry, managed))
                .filter(entry -> !seen.contains(entry))
                .filter(entry -> resourceRoots.stream().anyMatch(root -> Files.isRegularFile(root.resolve(entry))))
                .sorted()
                .forEach(entry -> errors.add("RESOURCE_MISSING " + entry + " in " + archive.getFileName()));
        return List.copyOf(errors);
    }

    private static boolean inside(String entry, Set<String> managed) {
        return managed.stream().anyMatch(root -> entry.startsWith(root + "/"));
    }

    private static Set<String> roots(Properties properties) throws IOException {
        String input = properties.getProperty(ROOTS);
        if (input == null) return Set.of();
        Set<String> roots = new TreeSet<>();
        for (String value : input.split(";", -1)) {
            String root = value.strip();
            if (!root.matches("assets/[a-z0-9_.-]+/[a-zA-Z0-9_.-]+(?:/[a-zA-Z0-9_.-]+)*")
                    || root.contains("..") || List.of(root.split("/")).contains(".")) {
                throw new IOException("INVALID_MANAGED_UI_ROOT " + root + " expected a project assets subdirectory");
            }
            roots.add(root);
        }
        return roots;
    }

    private static String digest(InputStream input, String entry) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long size = 0;
            for (int count; (count = input.read(buffer)) != -1;) {
                size += count;
                if (size > MAX_RESOURCE_BYTES) throw new IOException("RESOURCE_SIZE_LIMIT " + entry);
                digest.update(buffer, 0, count);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
