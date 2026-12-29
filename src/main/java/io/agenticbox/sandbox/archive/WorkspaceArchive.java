package io.agenticbox.sandbox.archive;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxArchiveError;
import io.agenticbox.sandbox.fs.SnapshotFilesystem;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Portable JSON/base64 workspace archive with strict path-traversal prevention.
 * Mirrors {@code packages/agentic/src/sandbox/sandboxes/shared/workspaceArchive.ts}.
 *
 * <p>Restore rejects absolute paths, NUL bytes, parent segments, trailing
 * separators on files, and any member that escapes the destination root.
 * Input size, extracted size, and member-count limits are enforced before any
 * filesystem writes. The host-side PATH_MAX probe is intentionally simplified:
 * this port enforces per-component and total member path length against a
 * conservative bound instead of a live scratch-directory probe.
 */
public final class WorkspaceArchive {
    private static final int VERSION = 1;
    private static final int MAX_ARCHIVE_PATH_COMPONENT = 255;
    private static final int MAX_ARCHIVE_PATH_TOTAL = 4096;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private WorkspaceArchive() {}

    /** A decoded archive file member: destination path plus base64 payload. */
    private record ArchiveFile(Path destination, String base64) {}

    private record ParsedArchive(List<Path> directories, List<ArchiveFile> files) {}

    /**
     * Builds a version-1 JSON/base64 archive from a directory tree. Mirrors
     * {@code createWorkspaceArchive}.
     */
    public static byte[] create(Path sourceRoot, Set<String> excludedLogicalPaths) throws IOException {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("version", VERSION);
        ArrayNode directories = root.putArray("directories");
        ArrayNode files = root.putArray("files");
        appendEntries(sourceRoot, excludedLogicalPaths, "", directories, files);
        return MAPPER.writeValueAsBytes(root);
    }

    /**
     * Restores an archive into {@code destinationRoot}, clearing it first.
     * Mirrors {@code restoreWorkspaceArchive}.
     */
    public static void restore(byte[] data, Path destinationRoot, ResolvedSandboxArchiveLimits limits) throws IOException {
        ParsedArchive archive = prepare(data, destinationRoot, limits);
        SnapshotFilesystem.clearDirectory(destinationRoot);
        for (Path directory : archive.directories()) {
            writeSafeArchiveDirectory(destinationRoot, directory);
        }
        for (ArchiveFile file : archive.files()) {
            writeSafeArchiveFile(destinationRoot, file.destination(), file.base64());
        }
    }

    private static ParsedArchive prepare(byte[] data, Path destinationRoot, ResolvedSandboxArchiveLimits limits) throws IOException {
        if (limits != null && data.length > limits.maxInputBytes()) {
            throw new SandboxArchiveError("Workspace archive input size exceeds limit.", Map.of(
                    "reason", "archive input size exceeds limit",
                    "limit", limits.maxInputBytes(),
                    "actual", data.length));
        }
        JsonNode node;
        try {
            node = MAPPER.readTree(data);
        } catch (IOException ex) {
            throw new UserError("Invalid remote snapshot archive JSON.");
        }
        if (node == null || !node.isObject() || !node.has("version") || node.get("version").asInt() != VERSION) {
            throw new UserError("Unsupported remote snapshot archive version.");
        }
        JsonNode directoriesNode = node.get("directories");
        JsonNode filesNode = node.get("files");
        if (directoriesNode == null || !directoriesNode.isArray()
                || filesNode == null || !filesNode.isArray()) {
            throw new UserError("Invalid remote snapshot archive members.");
        }

        Path normalizedRoot = destinationRoot.toAbsolutePath().normalize();
        Files.createDirectories(normalizedRoot);
        Counter counter = new Counter();
        List<Path> directories = new ArrayList<>();
        for (JsonNode member : directoriesNode) {
            if (!member.isTextual()) {
                throw new UserError("Invalid remote snapshot archive member path.");
            }
            directories.add(memberPath(member.asText(), false, normalizedRoot, counter, limits));
        }

        List<ArchiveFile> files = new ArrayList<>();
        long extractedBytes = 0;
        for (JsonNode fileNode : filesNode) {
            if (!fileNode.isObject() || !fileNode.has("path") || !fileNode.get("path").isTextual()
                    || !fileNode.has("data") || !fileNode.get("data").isTextual()) {
                throw new UserError("Invalid remote snapshot archive file.");
            }
            String path = fileNode.get("path").asText();
            String dataStr = fileNode.get("data").asText();
            Path destination = memberPath(path, true, normalizedRoot, counter, limits);
            if (limits != null) {
                long size;
                try {
                    size = Base64.getDecoder().decode(dataStr).length;
                } catch (IllegalArgumentException ex) {
                    throw new UserError("Invalid remote snapshot archive file data.");
                }
                extractedBytes += size;
                if (extractedBytes > limits.maxExtractedBytes()) {
                    throw new SandboxArchiveError("Workspace archive extracted size exceeds limit.", Map.of(
                            "reason", "archive extracted size exceeds limit",
                            "limit", limits.maxExtractedBytes(),
                            "actual", extractedBytes,
                            "member", path));
                }
            }
            files.add(new ArchiveFile(destination, dataStr));
        }
        return new ParsedArchive(directories, files);
    }

    private static Path memberPath(String path, boolean file, Path destinationRoot, Counter counter,
                                   ResolvedSandboxArchiveLimits limits) {
        counter.members += 1;
        if (limits != null && counter.members > limits.maxMembers()) {
            throw new SandboxArchiveError("Workspace archive member count exceeds limit.", Map.of(
                    "reason", "archive member count exceeds limit",
                    "limit", limits.maxMembers(),
                    "actual", counter.members,
                    "member", path));
        }
        checkArchivePathShape(path, file);
        Path destination = destinationRoot.resolve(path).normalize();
        Path relative = destinationRoot.relativize(destination);
        if (relative.toString().isEmpty()
                || !isStrictlyWithin(destinationRoot, destination)) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        return destination;
    }

    /** Rejects traversal, NUL, absolute, trailing separators, and over-length paths. */
    private static void checkArchivePathShape(String path, boolean file) {
        if (path.isEmpty()) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        if (path.startsWith("/") || path.startsWith("\\\\") || hasDrivePrefix(path)) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        if (path.indexOf('\0') >= 0) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        if (hasParentSegment(path)) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        if (file && (path.endsWith("/") || path.endsWith("\\"))) {
            throw new UserError("Invalid remote snapshot archive path: " + path);
        }
        for (String segment : path.split("[\\\\/]")) {
            if (segment.length() > MAX_ARCHIVE_PATH_COMPONENT) {
                throw new UserError("Workspace archive path component exceeds the pathname limit.");
            }
        }
        if (path.length() > MAX_ARCHIVE_PATH_TOTAL) {
            throw new UserError("Workspace archive destination exceeds the pathname limit.");
        }
    }

    private static boolean hasDrivePrefix(String path) {
        return path.length() >= 2 && Character.isLetter(path.charAt(0)) && path.charAt(1) == ':';
    }

    private static boolean hasParentSegment(String path) {
        for (String segment : path.split("[\\\\/]")) {
            if ("..".equals(segment)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isStrictlyWithin(Path root, Path candidate) {
        return candidate.startsWith(root) && !candidate.equals(root);
    }

    private static void writeSafeArchiveDirectory(Path destinationRoot, Path destinationPath) {
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, destinationPath);
        try {
            Files.createDirectories(destinationPath);
        } catch (IOException ex) {
            throw new SandboxArchiveError("Failed to create workspace archive directory.", Map.of("path", destinationPath.toString()));
        }
        SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, destinationPath);
    }

    private static void writeSafeArchiveFile(Path destinationRoot, Path destinationPath, String base64Data) {
        Path parent = destinationPath.getParent();
        if (parent != null) {
            SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, parent);
            try {
                Files.createDirectories(parent);
            } catch (IOException ex) {
                throw new SandboxArchiveError("Failed to create workspace archive parent directory.", Map.of("path", parent.toString()));
            }
            SnapshotFilesystem.assertSafeSnapshotDestinationPath(destinationRoot, parent);
        }
        byte[] content;
        try {
            content = Base64.getDecoder().decode(base64Data);
        } catch (IllegalArgumentException ex) {
            throw new UserError("Invalid remote snapshot archive file data.");
        }
        SnapshotFilesystem.writeStableSnapshotFile(destinationRoot, destinationPath, content, null);
    }

    private static void appendEntries(Path sourceRoot, Set<String> excludedLogicalPaths, String currentRelativePath,
                                      ArrayNode directories, ArrayNode files) throws IOException {
        List<String> names = SnapshotFilesystem.readStableSnapshotDirectoryEntries(sourceRoot, null);
        names.sort(Comparator.naturalOrder());
        for (String name : names) {
            String relativePath = currentRelativePath.isEmpty() ? name : currentRelativePath + "/" + name;
            if (SnapshotFilesystem.shouldSkipSnapshotPath(relativePath, excludedLogicalPaths)) {
                continue;
            }
            Path sourcePath = sourceRoot.resolve(name);
            if (Files.isDirectory(sourcePath, LinkOption.NOFOLLOW_LINKS)) {
                directories.add(relativePath);
                appendEntries(sourcePath, excludedLogicalPaths, relativePath, directories, files);
            } else if (Files.isRegularFile(sourcePath, LinkOption.NOFOLLOW_LINKS)) {
                byte[] content = Files.readAllBytes(sourcePath);
                ObjectNode file = MAPPER.createObjectNode();
                file.put("path", relativePath);
                file.put("data", Base64.getEncoder().encodeToString(content));
                files.add(file);
            }
        }
    }

    private static final class Counter {
        private long members;
    }
}
