package io.agenticbox.sandbox.local;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxConcurrencyLimits;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.GitRepoEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.LocalFileEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.TypedMount;
import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestEntries;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.permissions.Permissions;
import io.agenticbox.sandbox.shared.HostPaths;
import io.agenticbox.sandbox.workspace.ResolvedSandboxPath;
import io.agenticbox.sandbox.workspace.WorkspacePathPolicy;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Materializes a manifest into a host directory. Mirrors
 * {@code sandbox/sandboxes/shared/localWorkspace.ts}.
 *
 * <p>The TypeScript module is ~1600 lines of promise-based filesystem work. This port keeps the same
 * structure and the same safety properties (no symlinked path may redirect a write outside the
 * workspace, {@code local_dir} never follows symlinks, {@code local_file}/{@code local_dir} sources
 * must stay inside the base directory or a declared grant, permissions are applied last) while using
 * blocking JVM IO. Three deliberate differences are marked below:</p>
 * <ul>
 *   <li>Stable-entry checks compare {@code fileKey()} instead of {@code dev}/{@code ino}; both
 *       identify the same filesystem entry on every Unix JDK.</li>
 *   <li>Modes are applied with the {@code unix:mode} attribute when the platform exposes it, so the
 *       sticky bit survives; the POSIX nine-bit view is the fallback.</li>
 *   <li>{@code git_repo} shells out to {@code git} with the same commands and timeouts, because the
 *       JVM has no sandbox process helper.</li>
 * </ul>
 */
public final class LocalWorkspaceMaterializer {

    private static final Pattern COMMIT_REF = Pattern.compile("^[0-9a-fA-F]{7,40}$");
    private static final long GIT_VERSION_TIMEOUT_MS = 10_000;
    private static final long GIT_CLONE_TIMEOUT_MS = 5 * 60_000;
    private static final int DEFAULT_MANIFEST_ENTRY_CONCURRENCY = 4;
    private static final int DEFAULT_LOCAL_DIR_CONCURRENCY = 4;

    private LocalWorkspaceMaterializer() {
    }

    /** Options for materialization. Mirrors {@code MaterializeLocalWorkspaceOptions}. */
    public static final class Options {
        private SandboxConcurrencyLimits concurrencyLimits;
        private String manifestRoot = "/workspace";
        private Path localSourceBaseDir;
        private List<SandboxPathGrant> localSourceGrants = List.of();
        private boolean allowLocalBindMounts = true;
        private boolean allowIdentityMetadata;
        private java.util.function.Predicate<Entry> supportsMount;
        private Consumer<Entry> materializeMountHandler;
        private String mountLogicalPath;

        public Options concurrencyLimits(SandboxConcurrencyLimits value) {
            this.concurrencyLimits = value;
            return this;
        }

        public Options manifestRoot(String value) {
            this.manifestRoot = value;
            return this;
        }

        public Options localSourceBaseDir(Path value) {
            this.localSourceBaseDir = value;
            return this;
        }

        public Options localSourceGrants(List<SandboxPathGrant> value) {
            this.localSourceGrants = value == null ? List.of() : value;
            return this;
        }

        public Options allowLocalBindMounts(boolean value) {
            this.allowLocalBindMounts = value;
            return this;
        }

        public Options allowIdentityMetadata(boolean value) {
            this.allowIdentityMetadata = value;
            return this;
        }

        public Options supportsMount(java.util.function.Predicate<Entry> value) {
            this.supportsMount = value;
            return this;
        }

        /** Called for a mount entry instead of the local bind-mount fallback. */
        public Options materializeMount(Consumer<Entry> handler) {
            this.materializeMountHandler = handler;
            return this;
        }
    }

    // ------------------------------------------------------------------
    // public entry points
    // ------------------------------------------------------------------

    /** Materializes every non-mount entry, then every mount. Mirrors {@code materializeLocalWorkspaceManifest}. */
    public static void materializeManifest(Manifest manifest, Path workspaceRoot, Options options) {
        Options effective = options == null ? new Options() : options;
        MountSecurity.validateMountCredentialBoundaries(manifest);
        assertMetadataSupported("Local sandbox materialization", manifest, effective);
        createDirectories(workspaceRoot);
        materializeEntries(workspaceRoot, manifest.entries(), "", withManifestSettings(manifest, effective), true);
        materializeManifestMounts(manifest, workspaceRoot, effective);
    }

    /** Materializes only the manifest's mount entries. Mirrors {@code materializeLocalWorkspaceManifestMounts}. */
    public static void materializeManifestMounts(Manifest manifest, Path workspaceRoot, Options options) {
        Options effective = options == null ? new Options() : options;
        MountSecurity.validateMountCredentialBoundaries(manifest);
        assertMetadataSupported("Local sandbox materialization", manifest, effective);
        Options withManifest = withManifestSettings(manifest, effective);
        for (ManifestMountTarget target : manifest.mountTargetsForMaterialization()) {
            materializeEntry(workspaceRoot, target.logicalPath(), target.entry(), withManifest);
        }
    }

    /** Materializes a single entry at a workspace-relative logical path. */
    public static void materializeEntry(Path workspaceRoot, String logicalPath, Entry entry, Options options) {
        Options effective = options == null ? new Options() : options;
        assertEntryMetadataSupported("Local sandbox materialization", logicalPath, entry, effective);
        if (entry instanceof MountEntry || entry instanceof TypedMount) {
            if (effective.materializeMountHandler != null) {
                effective.materializeMountHandler.accept(entry);
                return;
            }
            materializeBindMount(workspaceRoot, logicalPath, entry, effective);
            return;
        }
        Path destination = logicalPath == null || logicalPath.isEmpty()
                ? workspaceRoot
                : resolveLogical(workspaceRoot, logicalPath);
        if (entry instanceof DirEntry dir) {
            materializeDir(workspaceRoot, destination, dir, logicalPath, effective);
        } else if (entry instanceof FileEntry file) {
            materializeFile(workspaceRoot, destination, file, logicalPath);
        } else if (entry instanceof LocalFileEntry localFile) {
            materializeLocalFile(workspaceRoot, destination, localFile, logicalPath, effective);
        } else if (entry instanceof LocalDirEntry localDir) {
            copyLocalDirectory(resolveLocalSourcePath("local_dir", localDir.src(), effective),
                    destination, effective, workspaceRoot, logicalPath, null);
        } else if (entry instanceof GitRepoEntry gitRepo) {
            materializeGitRepo(workspaceRoot, destination, gitRepo, logicalPath);
        } else {
            throw new UserError("Unsupported sandbox entry type: " + entry.type());
        }
        applyEntryPermissions(workspaceRoot, destination, entry, logicalPath);
    }

    /** Re-applies sticky manifest intent without touching snapshot contents. */
    public static void restoreStickyPermissions(Manifest manifest, Path workspaceRoot) {
        for (Map.Entry<String, Entry> entry : flattenEntries(manifest.entries(), "").entrySet()) {
            Entry value = entry.getValue();
            if (value instanceof MountEntry || value instanceof TypedMount) {
                continue;
            }
            if (!permissionsFor(value).sticky()) {
                continue;
            }
            String logicalPath = entry.getKey();
            Path destination = resolveLogical(workspaceRoot, logicalPath);
            BasicFileAttributes info;
            try {
                info = Files.readAttributes(destination, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (java.nio.file.FileSystemException notFound) {
                continue;
            } catch (IOException error) {
                throw new UserError("Sandbox sticky permission target is unreadable: "
                        + displayPath(logicalPath) + ": " + error.getMessage());
            }
            if (!info.isDirectory()) {
                continue;
            }
            assertSafePath(workspaceRoot, destination, logicalPath);
            int mode = modeOf(destination);
            chmod(destination, (mode & 0x0FFF) | 0x0400);
        }
    }

    /** Chowns a tree, skipping symlinks. Mirrors {@code applyOwnershipRecursive}. */
    public static void applyOwnershipRecursive(Path target, int uid, int gid) {
        BasicFileAttributes info = readAttributesIfPresent(target);
        if (info == null || info.isSymbolicLink()) {
            return;
        }
        chown(target, uid, gid);
        if (!info.isDirectory()) {
            return;
        }
        try (DirectoryStream<Path> children = Files.newDirectoryStream(target)) {
            for (Path child : children) {
                applyOwnershipRecursive(child, uid, gid);
            }
        } catch (IOException error) {
            throw new UserError("Failed to read directory for ownership: " + target + ": " + error.getMessage());
        }
    }

    /** True when the path exists, following symlinks like {@code stat}. */
    public static boolean pathExists(Path path) {
        return Files.exists(path);
    }

    /** Joins a sandbox root and a relative path. Mirrors {@code joinSandboxLogicalPath}. */
    public static String joinSandboxLogicalPath(String root, String logicalPath) {
        if (logicalPath == null || logicalPath.isEmpty()) {
            return root;
        }
        return "/".equals(root) ? "/" + logicalPath : root + "/" + logicalPath;
    }

    /** Validates identity metadata and mount support for a manifest. */
    public static void assertMetadataSupported(String providerName, Manifest manifest, Options options) {
        Options effective = options == null ? new Options() : options;
        if (!effective.allowIdentityMetadata && manifest.users() != null && !manifest.users().isEmpty()) {
            throw new SandboxUnsupportedFeatureError(
                    providerName + " does not support manifest users yet.");
        }
        if (!effective.allowIdentityMetadata && manifest.groups() != null && !manifest.groups().isEmpty()) {
            throw new SandboxUnsupportedFeatureError(
                    providerName + " does not support manifest groups yet.");
        }
        for (Map.Entry<String, Entry> entry : manifest.entries().entrySet()) {
            assertEntryMetadataSupported(providerName, entry.getKey(), entry.getValue(), effective);
        }
    }

    // ------------------------------------------------------------------
    // entry metadata
    // ------------------------------------------------------------------

    private static void assertEntryMetadataSupported(String providerName, String logicalPath,
                                                     Entry entry, Options options) {
        String displayPath = displayPath(logicalPath);
        if (entry instanceof MountEntry || entry instanceof TypedMount) {
            if ((options.supportsMount != null && options.supportsMount.test(entry))
                    || (options.allowLocalBindMounts && isSupportedLocalBindMount(entry))) {
                return;
            }
            throw new SandboxUnsupportedFeatureError(
                    providerName + " does not support this mount entry: " + displayPath);
        }
        if (entry.group() != null) {
            throw new SandboxUnsupportedFeatureError(
                    providerName + " does not support sandbox entry group ownership yet: " + displayPath);
        }
        if (entry instanceof DirEntry dir && dir.children() != null) {
            for (Map.Entry<String, Entry> child : dir.children().entrySet()) {
                assertEntryMetadataSupported(providerName, joinLogicalPath(logicalPath, child.getKey()),
                        child.getValue(), options);
            }
        }
    }

    // ------------------------------------------------------------------
    // entries
    // ------------------------------------------------------------------

    private static void materializeEntries(Path workspaceRoot, Map<String, Entry> entries, String prefix,
                                           Options options, boolean skipMountEntries) {
        List<Map.Entry<String, Entry>> items = new ArrayList<>(entries.entrySet());
        List<String> logicalPaths = new ArrayList<>(items.size());
        for (Map.Entry<String, Entry> item : items) {
            logicalPaths.add(prefix.isEmpty()
                    ? ManifestEntries.normalize(item.getKey())
                    : prefix + "/" + ManifestEntries.normalize(item.getKey()));
        }
        runLimited(items.size(), resolveManifestEntryConcurrency(options.concurrencyLimits), index -> {
            Entry entry = items.get(index).getValue();
            if (skipMountEntries && (entry instanceof MountEntry || entry instanceof TypedMount)) {
                return;
            }
            materializeEntry(workspaceRoot, logicalPaths.get(index), entry, options);
        });
    }

    private static void materializeDir(Path workspaceRoot, Path destination, DirEntry entry,
                                       String logicalPath, Options options) {
        createMaterializationDirectory(workspaceRoot, destination, logicalPath);
        if (entry.children() != null && !entry.children().isEmpty()) {
            materializeEntries(workspaceRoot, entry.children(), logicalPath, options, false);
        }
    }

    private static void materializeFile(Path workspaceRoot, Path destination, FileEntry entry,
                                        String logicalPath) {
        createMaterializationParentDirectory(workspaceRoot, destination, logicalPath);
        writeFile(workspaceRoot, destination, logicalPath, entry.contentAsBytes());
    }

    private static void materializeLocalFile(Path workspaceRoot, Path destination, LocalFileEntry entry,
                                             String logicalPath, Options options) {
        createMaterializationParentDirectory(workspaceRoot, destination, logicalPath);
        Path source = resolveLocalSourcePath("local_file", entry.src(), options);
        writeFile(workspaceRoot, destination, logicalPath, readStable(source, "local_file"));
    }

    private static void materializeBindMount(Path workspaceRoot, String logicalPath, Entry entry,
                                             Options options) {
        if (!isSupportedLocalBindMount(entry)) {
            throw new SandboxUnsupportedFeatureError(
                    "Local sandbox materialization only supports mount entries with an absolute source and "
                            + "localBindMountStrategy(): " + displayPath(logicalPath));
        }
        Boolean readOnly = readOnlyFlag(entry);
        if (readOnly == null || readOnly) {
            throw new SandboxUnsupportedFeatureError(
                    "Local sandbox materialization cannot enforce read-only local bind mounts: "
                            + displayPath(logicalPath));
        }
        Path source;
        try {
            source = Path.of(sourcePath(entry)).toRealPath();
        } catch (IOException error) {
            throw new UserError("Local bind mount source does not exist: " + sourcePath(entry));
        }
        if (!Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new UserError("Local bind mount source must be a directory: " + sourcePath(entry));
        }
        String mountLogicalPath = resolveMountLogicalPath(options.manifestRoot, logicalPath,
                mountPath(entry));
        if (mountLogicalPath == null) {
            throw new SandboxUnsupportedFeatureError(
                    "Local sandbox materialization does not support mounting over the workspace root.");
        }
        Path destination = resolveLogical(workspaceRoot, mountLogicalPath);
        createMaterializationParentDirectory(workspaceRoot, destination, mountLogicalPath);
        deleteRecursively(destination);
        try {
            Files.createSymbolicLink(destination, source);
        } catch (IOException error) {
            throw new UserError("Failed to create local bind mount link: " + mountLogicalPath + ": "
                    + error.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // git
    // ------------------------------------------------------------------

    private static void materializeGitRepo(Path workspaceRoot, Path destination, GitRepoEntry entry,
                                           String logicalPath) {
        assertGitAvailable();
        String repository = normalizeGitRepository(entry);
        boolean cloneIntoTemporaryDirectory = (entry.subpath() != null && !entry.subpath().isEmpty())
                || (entry.ref() != null && looksLikeCommitRef(entry.ref()));
        Path cloneDestination = destination;
        Path temporary = null;
        try {
            if (cloneIntoTemporaryDirectory) {
                temporary = Files.createTempDirectory("openai-agents-git-repo-");
                cloneDestination = temporary;
                createDirectories(cloneDestination.getParent());
            } else {
                createMaterializationParentDirectory(workspaceRoot, cloneDestination, logicalPath);
            }
            ProcessResult result = cloneGitRepo(repository, cloneDestination, entry.ref());
            if (result.status != 0) {
                throw new UserError("Failed to materialize git_repo entry " + entry.repo() + ": "
                        + formatProcessError(result));
            }
            if (!cloneIntoTemporaryDirectory) {
                assertSafePath(workspaceRoot, destination, logicalPath);
                return;
            }
            Path source = resolveGitRepoSource(cloneDestination, entry);
            BasicFileAttributes info = Files.readAttributes(source, BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (info.isDirectory()) {
                copyLocalDirectory(source, destination, new Options(), workspaceRoot, logicalPath, null);
                return;
            }
            if (info.isRegularFile()) {
                createMaterializationParentDirectory(workspaceRoot, destination, logicalPath);
                writeFile(workspaceRoot, destination, logicalPath, Files.readAllBytes(source));
                return;
            }
            throw new UserError("git_repo subpath must resolve to a file or directory: " + entry.subpath());
        } catch (IOException error) {
            throw new UserError("Failed to materialize git_repo entry " + entry.repo() + ": "
                    + error.getMessage());
        } finally {
            if (temporary != null) {
                deleteRecursively(temporary);
            }
        }
    }

    private static Path resolveGitRepoSource(Path cloneRoot, GitRepoEntry entry) {
        if (entry.subpath() == null || entry.subpath().isEmpty()) {
            return cloneRoot;
        }
        Path source = cloneRoot.resolve(entry.subpath()).normalize();
        try {
            if (!HostPaths.isHostPathStrictlyWithinRoot(cloneRoot.toRealPath(), source.toRealPath())) {
                throw new UserError("git_repo subpath escapes the cloned repository: " + entry.subpath());
            }
        } catch (IOException error) {
            throw new UserError("git_repo subpath is unreadable: " + entry.subpath() + ": "
                    + error.getMessage());
        }
        return source;
    }

    private static void assertGitAvailable() {
        ProcessResult result = runProcess(List.of("git", "--version"), GIT_VERSION_TIMEOUT_MS);
        if (result.status != 0) {
            throw new UserError(
                    "git_repo entries require a local `git` executable, but `git` was not found.");
        }
    }

    private static ProcessResult cloneGitRepo(String repository, Path destination, String ref) {
        if (ref == null || !looksLikeCommitRef(ref)) {
            return cloneNamedRef(repository, destination, ref);
        }
        ProcessResult result = fetchCommitRef(repository, destination, ref);
        if (result.status == 0) {
            return result;
        }
        deleteRecursively(destination);
        return cloneNamedRef(repository, destination, ref);
    }

    private static ProcessResult cloneNamedRef(String repository, Path destination, String ref) {
        List<String> args = new ArrayList<>(List.of("git", "clone", "--depth", "1"));
        if (ref != null && !ref.isEmpty()) {
            args.add("--branch");
            args.add(ref);
        }
        args.add("--");
        args.add(repository);
        args.add(destination.toString());
        return runProcess(args, GIT_CLONE_TIMEOUT_MS);
    }

    private static ProcessResult fetchCommitRef(String repository, Path destination, String ref) {
        List<List<String>> steps = List.of(
                List.of("git", "init", destination.toString()),
                List.of("git", "-C", destination.toString(), "remote", "add", "origin", repository),
                List.of("git", "-C", destination.toString(), "fetch", "--depth", "1", "--no-tags",
                        "origin", ref),
                List.of("git", "-C", destination.toString(), "checkout", "--detach", "FETCH_HEAD"));
        for (List<String> step : steps) {
            ProcessResult result = runProcess(step, GIT_CLONE_TIMEOUT_MS);
            if (result.status != 0) {
                return result;
            }
        }
        return new ProcessResult(0, "", "");
    }

    private static boolean looksLikeCommitRef(String ref) {
        return COMMIT_REF.matcher(ref).matches();
    }

    private static String normalizeGitRepository(GitRepoEntry entry) {
        String repository = entry.repo();
        if (repository == null || repository.isEmpty()) {
            throw new UserError("git_repo entries require a repo.");
        }
        if (repository.contains("://") || repository.startsWith("git@")) {
            return repository;
        }
        String host = entry.host() == null || entry.host().isEmpty() ? "github.com" : entry.host();
        return "https://" + host + "/" + repository + ".git";
    }

    private record ProcessResult(int status, String stdout, String stderr) {
    }

    private static ProcessResult runProcess(List<String> command, long timeoutMs) {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectErrorStream(false);
        try {
            Process process = builder.start();
            process.getOutputStream().close();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new ProcessResult(-1, "", "timed out after " + timeoutMs + "ms");
            }
            String stdout = new String(process.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            String stderr = new String(process.getErrorStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            return new ProcessResult(process.exitValue(), stdout, stderr);
        } catch (IOException error) {
            return new ProcessResult(-1, "", error.getMessage() == null ? "spawn failed" : error.getMessage());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new ProcessResult(-1, "", "interrupted");
        }
    }

    private static String formatProcessError(ProcessResult result) {
        String stderr = result.stderr == null ? "" : result.stderr.trim();
        String stdout = result.stdout == null ? "" : result.stdout.trim();
        if (!stderr.isEmpty()) {
            return stderr;
        }
        if (!stdout.isEmpty()) {
            return stdout;
        }
        return "exit status " + result.status;
    }

    // ------------------------------------------------------------------
    // local sources
    // ------------------------------------------------------------------

    private static Path resolveLocalSourcePath(String entryType, String sourcePath, Options options) {
        Path base = (options.localSourceBaseDir != null
                ? options.localSourceBaseDir
                : Path.of("").toAbsolutePath()).toAbsolutePath().normalize();
        Path resolved = base.resolve(sourcePath == null ? "" : sourcePath).normalize();
        if (HostPaths.isHostPathWithinRoot(base, resolved)) {
            return resolved;
        }
        for (SandboxPathGrant grant : options.localSourceGrants) {
            Path grantHostPath = Path.of(grant.hasHostPath() ? grant.hostPath() : grant.path());
            if (HostPaths.isHostPathWithinRoot(grantHostPath.toAbsolutePath().normalize(), resolved)) {
                return resolved;
            }
        }
        throw new UserError(entryType + " source must stay within the local source base directory or "
                + "manifest.extraPathGrants: " + resolved + " (base: " + base + ")");
    }

    private static byte[] readStable(Path source, String entryType) {
        BasicFileAttributes before;
        try {
            before = Files.readAttributes(source, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException error) {
            throw new UserError(entryType + " entry path changed while materializing: " + source);
        }
        if (before.isSymbolicLink()) {
            throw new UserError(entryType + " entries do not follow symbolic links: " + source);
        }
        if (!before.isRegularFile()) {
            throw new UserError(entryType + " entry is not a regular file: " + source);
        }
        byte[] content;
        try {
            content = Files.readAllBytes(source);
        } catch (IOException error) {
            throw new UserError(entryType + " entry path changed while materializing: " + source);
        }
        BasicFileAttributes after = readAttributesIfPresent(source);
        if (after == null || !sameEntry(before, after)) {
            throw new UserError(entryType + " entry path changed while materializing: " + source);
        }
        return content;
    }

    private static void copyLocalDirectory(Path sourceDir, Path destination, Options options,
                                           Path workspaceRoot, String logicalPath,
                                           BasicFileAttributes expectedSource) {
        BasicFileAttributes sourceInfo = expectedSource != null
                ? expectedSource
                : readAttributesForCopy(sourceDir);
        Path sourceRoot = sourceDir.toAbsolutePath().normalize();
        createMaterializationDirectory(workspaceRoot, destination, logicalPath);
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(sourceDir)) {
            for (Path child : stream) {
                children.add(child);
            }
        } catch (IOException error) {
            throw new UserError("Failed to read local_dir entry: " + sourceDir + ": " + error.getMessage());
        }
        runLimited(children.size(), resolveLocalDirConcurrency(options.concurrencyLimits), index -> {
            Path sourcePath = children.get(index);
            Path destinationPath = destination.resolve(sourcePath.getFileName().toString());
            String childLogicalPath = joinLogicalPath(logicalPath, sourcePath.getFileName().toString());
            BasicFileAttributes info = readAttributesForCopy(sourcePath);
            if (info.isSymbolicLink()) {
                throw new UserError("local_dir entries do not support symbolic links: " + sourcePath);
            }
            if (info.isDirectory()) {
                assertChildWithinSource(sourceRoot, sourcePath);
                copyLocalDirectory(sourcePath, destinationPath, options, workspaceRoot, childLogicalPath,
                        info);
                return;
            }
            if (info.isRegularFile()) {
                writeFile(workspaceRoot, destinationPath, childLogicalPath,
                        readStable(sourcePath, "local_dir"));
                return;
            }
            throw new UserError("local_dir entries do not support this file type: " + sourcePath);
        });
    }

    private static void assertChildWithinSource(Path sourceRoot, Path child) {
        try {
            Path resolved = child.toRealPath();
            if (!HostPaths.isHostPathStrictlyWithinRoot(sourceRoot.toRealPath(), resolved)) {
                throw new UserError("local_dir entry path changed while materializing: " + child);
            }
        } catch (IOException error) {
            throw new UserError("local_dir entry path changed while materializing: " + child);
        }
    }

    private static BasicFileAttributes readAttributesForCopy(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException error) {
            throw new UserError("local_dir entry path changed while materializing: " + path);
        }
    }

    private static BasicFileAttributes readAttributesIfPresent(Path path) {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException error) {
            return null;
        }
    }

    private static boolean sameEntry(BasicFileAttributes left, BasicFileAttributes right) {
        Object leftKey = left.fileKey();
        Object rightKey = right.fileKey();
        if (leftKey != null && rightKey != null) {
            return leftKey.equals(rightKey);
        }
        return left.size() == right.size()
                && left.lastModifiedTime().equals(right.lastModifiedTime());
    }

    // ------------------------------------------------------------------
    // filesystem helpers
    // ------------------------------------------------------------------

    private static void createDirectories(Path directory) {
        try {
            Files.createDirectories(directory);
        } catch (IOException error) {
            throw new UserError("Failed to create workspace directory: " + directory + ": "
                    + error.getMessage());
        }
    }

    private static void createMaterializationDirectory(Path workspaceRoot, Path destination,
                                                       String logicalPath) {
        assertSafePath(workspaceRoot, destination, logicalPath);
        createDirectories(destination);
        assertSafePath(workspaceRoot, destination, logicalPath);
    }

    private static void createMaterializationParentDirectory(Path workspaceRoot, Path destination,
                                                             String logicalPath) {
        Path parent = destination.getParent();
        if (parent != null) {
            assertSafePath(workspaceRoot, parent, logicalPath);
            createDirectories(parent);
            assertSafePath(workspaceRoot, parent, logicalPath);
        }
        assertSafePath(workspaceRoot, destination, logicalPath);
    }

    private static void assertSafePath(Path workspaceRoot, Path destination, String logicalPath) {
        Path rootReal;
        try {
            rootReal = workspaceRoot.toRealPath();
        } catch (IOException error) {
            throw escapesWorkspace(logicalPath);
        }
        Path rootAbsolute = workspaceRoot.toAbsolutePath().normalize();
        Path targetAbsolute = destination.toAbsolutePath().normalize();
        if (!HostPaths.isHostPathWithinRoot(rootAbsolute, targetAbsolute)) {
            throw escapesWorkspace(logicalPath);
        }
        Path relative = rootAbsolute.relativize(targetAbsolute);
        if (relative.toString().isEmpty()) {
            return;
        }
        Path current = rootAbsolute;
        for (Path segment : relative) {
            current = current.resolve(segment);
            BasicFileAttributes info = readAttributesIfPresent(current);
            if (info == null) {
                return;
            }
            if (info.isSymbolicLink()) {
                throw new UserError("Sandbox materialization path \"" + displayPath(logicalPath)
                        + "\" escapes the workspace root through a symbolic link.");
            }
            Path currentReal;
            try {
                currentReal = current.toRealPath();
            } catch (IOException error) {
                throw escapesWorkspace(logicalPath);
            }
            if (!HostPaths.isHostPathWithinRoot(rootReal, currentReal)) {
                throw escapesWorkspace(logicalPath);
            }
        }
    }

    private static UserError escapesWorkspace(String logicalPath) {
        return new UserError("Sandbox materialization path \"" + displayPath(logicalPath)
                + "\" escapes the workspace root.");
    }

    private static void writeFile(Path workspaceRoot, Path destination, String logicalPath, byte[] content) {
        assertSafePath(workspaceRoot, destination, logicalPath);
        try (SeekableByteChannel channel = Files.newByteChannel(destination,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
            try (OutputStream out = Channels.newOutputStream(channel)) {
                out.write(content);
            }
        } catch (java.nio.file.FileSystemException error) {
            throw new UserError("Failed to write sandbox file \"" + displayPath(logicalPath)
                    + "\": " + error.getMessage());
        } catch (IOException error) {
            throw new UserError("Failed to write sandbox file \"" + displayPath(logicalPath)
                    + "\": " + error.getMessage());
        }
        assertSafePath(workspaceRoot, destination, logicalPath);
    }

    private static void applyEntryPermissions(Path workspaceRoot, Path destination, Entry entry,
                                              String logicalPath) {
        assertSafePath(workspaceRoot, destination, logicalPath);
        int mode = permissionsFor(entry).toMode() & 0x0FFF;
        chmod(destination, mode);
    }

    private static int modeOf(Path path) {
        try {
            Object mode = Files.getAttribute(path, "unix:mode", LinkOption.NOFOLLOW_LINKS);
            if (mode instanceof Integer value) {
                return value;
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // Fall through to the POSIX view below.
        }
        try {
            return posixToMode(Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS));
        } catch (IOException | UnsupportedOperationException ignored) {
            return 0;
        }
    }

    private static int posixToMode(java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions) {
        int mode = 0;
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OWNER_READ)) {
            mode |= 0400;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE)) {
            mode |= 0200;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE)) {
            mode |= 0100;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.GROUP_READ)) {
            mode |= 0040;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.GROUP_WRITE)) {
            mode |= 0020;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE)) {
            mode |= 0010;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_READ)) {
            mode |= 0004;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE)) {
            mode |= 0002;
        }
        if (permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE)) {
            mode |= 0001;
        }
        return mode;
    }

    /** Applies a mode; the {@code unix:mode} attribute keeps the sticky bit. */
    private static void chmod(Path path, int mode) {
        try {
            Files.setAttribute(path, "unix:mode", mode, LinkOption.NOFOLLOW_LINKS);
            return;
        } catch (IOException | UnsupportedOperationException ignored) {
            // Windows and non-Unix filesystems fall back to the nine-bit POSIX view.
        }
        try {
            Files.setPosixFilePermissions(path, modeToPosix(mode));
        } catch (IOException | UnsupportedOperationException ignored) {
            // A platform without permission bits cannot honour the mode; TS chmod behaves the same.
        }
    }

    private static java.util.Set<java.nio.file.attribute.PosixFilePermission> modeToPosix(int mode) {
        java.util.Set<java.nio.file.attribute.PosixFilePermission> permissions =
                java.util.EnumSet.noneOf(java.nio.file.attribute.PosixFilePermission.class);
        if ((mode & 0400) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OWNER_READ);
        }
        if ((mode & 0200) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OWNER_WRITE);
        }
        if ((mode & 0100) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE);
        }
        if ((mode & 0040) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.GROUP_READ);
        }
        if ((mode & 0020) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.GROUP_WRITE);
        }
        if ((mode & 0010) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE);
        }
        if ((mode & 0004) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OTHERS_READ);
        }
        if ((mode & 0002) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OTHERS_WRITE);
        }
        if ((mode & 0001) != 0) {
            permissions.add(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE);
        }
        return permissions;
    }

    private static void chown(Path path, int uid, int gid) {
        try {
            Files.setAttribute(path, "unix:uid", uid, LinkOption.NOFOLLOW_LINKS);
            Files.setAttribute(path, "unix:gid", gid, LinkOption.NOFOLLOW_LINKS);
        } catch (IOException | UnsupportedOperationException ignored) {
            // Ownership needs privileges and a numeric-owner attribute view; without them there is
            // nothing to apply, matching the TS behaviour of failing only when the host rejects chown.
        }
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isSymbolicLink(path)) {
                try (DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
                    for (Path child : children) {
                        deleteRecursively(child);
                    }
                }
            }
            deletePossiblyReadOnly(path);
        } catch (IOException error) {
            throw new UserError("Failed to remove materialization path: " + path + ": "
                    + error.getMessage());
        }
    }

    /**
     * git marks pack and object files read-only, and on Windows the DOS read-only attribute
     * makes the plain delete fail; clear it once and retry before giving up.
     */
    private static void deletePossiblyReadOnly(Path path) throws IOException {
        try {
            Files.deleteIfExists(path);
        } catch (java.nio.file.AccessDeniedException firstFailure) {
            try {
                Files.setAttribute(path, "dos:readonly", false, LinkOption.NOFOLLOW_LINKS);
                Files.deleteIfExists(path);
            } catch (IOException | UnsupportedOperationException retriedFailure) {
                throw firstFailure;
            }
        }
    }

    // ------------------------------------------------------------------
    // small helpers
    // ------------------------------------------------------------------

    private static Options withManifestSettings(Manifest manifest, Options options) {
        Options copy = new Options();
        copy.concurrencyLimits = options.concurrencyLimits;
        copy.manifestRoot = manifest.root();
        copy.localSourceBaseDir = options.localSourceBaseDir;
        copy.localSourceGrants = manifest.extraPathGrants();
        copy.allowLocalBindMounts = options.allowLocalBindMounts;
        copy.allowIdentityMetadata = options.allowIdentityMetadata;
        copy.supportsMount = options.supportsMount;
        copy.materializeMountHandler = options.materializeMountHandler;
        copy.mountLogicalPath = options.mountLogicalPath;
        return copy;
    }

    private static Map<String, Entry> flattenEntries(Map<String, Entry> entries, String prefix) {
        Map<String, Entry> flat = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            String logicalPath = prefix.isEmpty()
                    ? ManifestEntries.normalize(entry.getKey())
                    : prefix + "/" + ManifestEntries.normalize(entry.getKey());
            flat.put(logicalPath, entry.getValue());
            if (entry.getValue() instanceof DirEntry dir && dir.children() != null) {
                flat.putAll(flattenEntries(dir.children(), logicalPath));
            }
        }
        return flat;
    }

    private static Path resolveLogical(Path workspaceRoot, String logicalPath) {
        Path resolved = workspaceRoot;
        for (String segment : logicalPath.split("/")) {
            if (!segment.isEmpty()) {
                resolved = resolved.resolve(segment);
            }
        }
        return resolved;
    }

    private static String resolveMountLogicalPath(String root, String logicalPath, String mountPath) {
        if (mountPath == null) {
            return ManifestEntries.normalize(logicalPath);
        }
        WorkspacePathPolicy policy = new WorkspacePathPolicy(root, List.of());
        ResolvedSandboxPath resolved = policy.resolve(mountPath, true);
        if (resolved.workspaceRelativePath() == null) {
            throw new UserError("Mount path \"" + mountPath + "\" escapes the workspace root.");
        }
        String relative = ManifestEntries.normalize(resolved.workspaceRelativePath());
        return relative.isEmpty() ? null : relative;
    }

    static boolean isSupportedLocalBindMount(Entry entry) {
        if (!(entry instanceof MountEntry mount)) {
            return false;
        }
        String source = mount.source();
        if (source == null || !Path.of(source).isAbsolute()) {
            return false;
        }
        MountStrategy strategy = mount.mountStrategy();
        return strategy == null || "local_bind".equals(strategy.type());
    }

    private static Boolean readOnlyFlag(Entry entry) {
        if (entry instanceof MountEntry mount) {
            return mount.readOnly();
        }
        if (entry instanceof TypedMount typed) {
            return typed.readOnly();
        }
        return null;
    }

    private static String sourcePath(Entry entry) {
        return entry instanceof MountEntry mount ? mount.source() : null;
    }

    private static String mountPath(Entry entry) {
        return entry instanceof MountEntry mount ? mount.mountPath() : null;
    }

    private static Permissions permissionsFor(Entry entry) {
        Permissions permissions = entry.permissions();
        return permissions == null ? Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS : permissions;
    }

    private static String joinLogicalPath(String parent, String child) {
        String normalizedChild = ManifestEntries.normalize(child);
        if (parent == null || parent.isEmpty() || parent.equals(".")) {
            return normalizedChild;
        }
        String trimmedParent = parent;
        while (trimmedParent.endsWith("/")) {
            trimmedParent = trimmedParent.substring(0, trimmedParent.length() - 1);
        }
        return trimmedParent + "/" + normalizedChild;
    }

    private static String displayPath(String logicalPath) {
        return logicalPath == null || logicalPath.isEmpty() ? "." : logicalPath;
    }

    private static int resolveManifestEntryConcurrency(SandboxConcurrencyLimits limits) {
        return normalizeConcurrencyLimit(limits == null ? null : limits.manifestEntries(),
                DEFAULT_MANIFEST_ENTRY_CONCURRENCY);
    }

    private static int resolveLocalDirConcurrency(SandboxConcurrencyLimits limits) {
        return normalizeConcurrencyLimit(limits == null ? null : limits.localDirFiles(),
                DEFAULT_LOCAL_DIR_CONCURRENCY);
    }

    private static int normalizeConcurrencyLimit(Integer value, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value < 1) {
            throw new UserError("Sandbox concurrency limits must be positive numbers.");
        }
        return value;
    }

    private interface IndexedTask {
        void run(int index);
    }

    private static void runLimited(int count, int limit, IndexedTask task) {
        if (count == 0) {
            return;
        }
        if (limit <= 1 || count == 1) {
            for (int index = 0; index < count; index++) {
                task.run(index);
            }
            return;
        }
        int workers = Math.min(limit, count);
        ExecutorService executor = Executors.newFixedThreadPool(workers);
        try {
            java.util.concurrent.atomic.AtomicInteger next =
                    new java.util.concurrent.atomic.AtomicInteger();
            List<Future<?>> futures = new ArrayList<>(workers);
            for (int worker = 0; worker < workers; worker++) {
                futures.add(executor.submit(() -> {
                    while (true) {
                        int index = next.getAndIncrement();
                        if (index >= count) {
                            return;
                        }
                        task.run(index);
                    }
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new UserError("Sandbox materialization was interrupted.");
                } catch (ExecutionException error) {
                    Throwable cause = error.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    throw new UserError("Sandbox materialization failed: " + cause.getMessage());
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }
}

