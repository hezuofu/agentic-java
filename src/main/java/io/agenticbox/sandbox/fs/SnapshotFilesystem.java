package io.agenticbox.sandbox.fs;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxSnapshotError;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Stable, symlink-safe snapshot filesystem primitives. Mirrors
 * {@code packages/agentic/src/sandbox/sandboxes/shared/snapshotFilesystem.ts}.
 *
 * <p>All operations refuse to follow symbolic links: reads and writes open the
 * file with {@link LinkOption#NOFOLLOW_LINKS} and every destination path is
 * checked segment-by-segment to stay inside the destination root.
 */
public final class SnapshotFilesystem {
    private SnapshotFilesystem() {}

    /** Deletes every entry directly under {@code root} without following links. */
    public static void clearDirectory(Path root) {
        assertSafeSnapshotDestinationPath(root, root);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw snapshotPathChanged(root);
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path entry : stream) {
                deleteRecursively(entry);
            }
        } catch (IOException ex) {
            throw new SandboxSnapshotError("Failed to clear directory: " + root, null, ex);
        }
    }

    /**
     * Returns true when a logical relative path is under an excluded prefix.
     * Mirrors {@code shouldSkipSnapshotPath}.
     */
    public static boolean shouldSkipSnapshotPath(String relativePath, Set<String> excludedLogicalPaths) {
        if (excludedLogicalPaths == null || relativePath == null) {
            return false;
        }
        for (String excluded : excludedLogicalPaths) {
            if (excluded == null || excluded.isEmpty()) {
                continue;
            }
            if (relativePath.equals(excluded) || relativePath.startsWith(excluded + "/")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Lists directory entry names under {@code sourceRoot}, verifying that the
     * directory is still the same filesystem entry as expected.
     */
    public static List<String> readStableSnapshotDirectoryEntries(Path sourceRoot, Object expectedFileKey) {
        BasicFileAttributes attrs = readNoFollow(sourceRoot);
        if (attrs == null || !attrs.isDirectory() || (expectedFileKey != null && !sameEntry(attrs.fileKey(), expectedFileKey))) {
            throw snapshotPathChanged(sourceRoot);
        }
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sourceRoot)) {
            for (Path entry : stream) {
                names.add(entry.getFileName().toString());
            }
        } catch (IOException ex) {
            throw new SandboxSnapshotError("Failed to read directory: " + sourceRoot, null, ex);
        }
        // Re-check the directory did not change while listing.
        BasicFileAttributes after = readNoFollow(sourceRoot);
        if (after == null || !after.isDirectory() || !sameFileIdentity(attrs, after)) {
            throw snapshotPathChanged(sourceRoot);
        }
        return names;
    }

    /**
     * Reads a regular file without following symlinks, verifying the file is
     * still the same filesystem entry as expected.
     */
    public static byte[] readStableSnapshotFile(Path source, Object expectedFileKey) {
        BasicFileAttributes attrs = readNoFollow(source);
        if (attrs == null || !attrs.isRegularFile() || (expectedFileKey != null && !sameEntry(attrs.fileKey(), expectedFileKey))) {
            throw snapshotPathChanged(source);
        }
        try (FileChannel channel = FileChannel.open(source, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            BasicFileAttributes opened = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!opened.isRegularFile() || !sameFileIdentity(attrs, opened)) {
                throw snapshotPathChanged(source);
            }
            long size = channel.size();
            if (size > Integer.MAX_VALUE) {
                throw new SandboxSnapshotError("Snapshot file too large to read into memory: " + source);
            }
            ByteBuffer buffer = ByteBuffer.allocate((int) size);
            while (buffer.hasRemaining()) {
                if (channel.read(buffer) < 0) {
                    break;
                }
            }
            buffer.flip();
            byte[] result = new byte[buffer.remaining()];
            buffer.get(result);
            return result;
        } catch (IOException ex) {
            throw new SandboxSnapshotError("Failed to read snapshot file: " + source, null, ex);
        }
    }

    /**
     * Writes a regular file without following symlinks, creating parent
     * directories only after verifying each is safe. An optional Unix mode
     * (0..0777) is applied via POSIX permissions when supported.
     */
    public static void writeStableSnapshotFile(Path root, Path destination, byte[] content, Integer mode) {
        assertSafeSnapshotDestinationPath(root, destination);
        Path parent = destination.getParent();
        if (parent != null && !parent.equals(root)) {
            assertSafeSnapshotDestinationPath(root, parent);
            try {
                Files.createDirectories(parent);
            } catch (IOException ex) {
                throw new SandboxSnapshotError("Failed to create snapshot directory: " + parent, null, ex);
            }
            assertSafeSnapshotDestinationPath(root, parent);
        }
        try (FileChannel channel = FileChannel.open(
                destination,
                StandardOpenOption.WRITE,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                LinkOption.NOFOLLOW_LINKS)) {
            channel.write(ByteBuffer.wrap(content));
        } catch (IOException ex) {
            throw new SandboxSnapshotError("Failed to write snapshot file: " + destination, null, ex);
        }
        if (mode != null) {
            applyPosixMode(destination, mode);
        }
        assertSafeSnapshotDestinationPath(root, destination);
    }

    /**
     * Verifies that {@code destination} stays strictly inside {@code root} and
     * that no existing segment is a symbolic link that would escape the root.
     */
    public static void assertSafeSnapshotDestinationPath(Path root, Path destination) {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedDestination = destination.toAbsolutePath().normalize();

        BasicFileAttributes rootAttrs = readNoFollow(normalizedRoot);
        if (rootAttrs == null || !rootAttrs.isDirectory()) {
            throw snapshotPathChanged(normalizedRoot);
        }
        Path rootReal = realPath(normalizedRoot);
        if (rootReal == null) {
            throw snapshotPathChanged(normalizedRoot);
        }

        Path relative = normalizedRoot.relativize(normalizedDestination);
        if (relative.isAbsolute() || startsWithParent(relative)) {
            throw snapshotPathChanged(normalizedDestination);
        }
        if (relative.toString().isEmpty()) {
            return;
        }

        Path current = normalizedRoot;
        for (Path segment : relative) {
            if (segment.toString().isEmpty()) {
                continue;
            }
            current = current.resolve(segment);
            BasicFileAttributes attrs = readNoFollow(current);
            if (attrs == null) {
                return; // does not exist yet; parents were created safely
            }
            if (attrs.isSymbolicLink()) {
                throw snapshotPathChanged(current);
            }
            Path currentReal = realPath(current);
            if (currentReal == null || !currentReal.startsWith(rootReal)) {
                throw snapshotPathChanged(current);
            }
        }
    }

    private static boolean startsWithParent(Path relative) {
        Path p = relative;
        while (p != null) {
            String name = p.getFileName() == null ? "" : p.getFileName().toString();
            if ("..".equals(name)) {
                return true;
            }
            p = p.getParent();
        }
        return false;
    }

    private static void deleteRecursively(Path start) {
        if (!Files.exists(start, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.walkFileTree(start, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException ex) {
            throw new SandboxSnapshotError("Failed to delete: " + start, null, ex);
        }
    }

    private static void applyPosixMode(Path path, int mode) {
        try {
            Set<PosixFilePermission> permissions = posixPermissions(mode);
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException | IOException ex) {
            // Non-POSIX filesystem: mode is best-effort only.
        }
    }

    private static Set<PosixFilePermission> posixPermissions(int mode) {
        Set<PosixFilePermission> permissions = new java.util.HashSet<>();
        if ((mode & 0400) != 0) {
            permissions.add(PosixFilePermission.OWNER_READ);
        }
        if ((mode & 0200) != 0) {
            permissions.add(PosixFilePermission.OWNER_WRITE);
        }
        if ((mode & 0100) != 0) {
            permissions.add(PosixFilePermission.OWNER_EXECUTE);
        }
        if ((mode & 0040) != 0) {
            permissions.add(PosixFilePermission.GROUP_READ);
        }
        if ((mode & 0020) != 0) {
            permissions.add(PosixFilePermission.GROUP_WRITE);
        }
        if ((mode & 0010) != 0) {
            permissions.add(PosixFilePermission.GROUP_EXECUTE);
        }
        if ((mode & 0004) != 0) {
            permissions.add(PosixFilePermission.OTHERS_READ);
        }
        if ((mode & 0002) != 0) {
            permissions.add(PosixFilePermission.OTHERS_WRITE);
        }
        if ((mode & 0001) != 0) {
            permissions.add(PosixFilePermission.OTHERS_EXECUTE);
        }
        return permissions;
    }

    private static BasicFileAttributes readNoFollow(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException ex) {
            return null;
        }
    }

    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException ex) {
            return null;
        }
    }

    private static boolean sameEntry(Object left, Object right) {
        if (left == null || right == null) {
            return false;
        }
        return left.equals(right);
    }

    /**
     * File keys are not available on every JVM filesystem provider (notably
     * some Windows temporary directories). In that case use the stable POSIX
     * metadata exposed by the provider rather than treating two null keys as
     * evidence of replacement.
     */
    private static boolean sameFileIdentity(BasicFileAttributes left, BasicFileAttributes right) {
        Object leftKey = left.fileKey();
        Object rightKey = right.fileKey();
        if (leftKey != null && rightKey != null) {
            return leftKey.equals(rightKey);
        }
        if (leftKey != null || rightKey != null) {
            return false;
        }
        return left.isDirectory() == right.isDirectory()
                && left.isRegularFile() == right.isRegularFile()
                && left.creationTime().equals(right.creationTime())
                && left.lastModifiedTime().equals(right.lastModifiedTime())
                && left.size() == right.size();
    }

    private static UserError snapshotPathChanged(Path path) {
        return new SandboxSnapshotError("Sandbox snapshot path changed while copying: " + path);
    }
}
