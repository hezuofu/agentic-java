package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.entries.Entries;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.path.HostPath;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Builds lazy skill sources from a local directory, mirroring {@code localDirLazySkillSource} in
 * {@code sandbox/localSkills.ts}: each direct child directory that carries a readable {@code SKILL.md}
 * becomes one index row, with its name/description read from the frontmatter when present.
 *
 * <p>The source directory must stay inside the base directory or inside one of the manifest's extra
 * path grants, and any symlinked ancestor makes the source undiscoverable — the same fail-closed
 * behaviour as the TypeScript helper (discovery returns an empty index instead of throwing).
 */
public final class LocalDirSkillSources {

    private LocalDirSkillSources() {}

    /** Builds a lazy source from a plain path, resolved against the working directory. */
    public static LocalDirLazySkillSource of(String src) {
        return of(new LocalDirLazySkillSourceOptions(src));
    }

    public static LocalDirLazySkillSource of(LocalDirLazySkillSourceOptions options) {
        Path sourceRoot = resolveSourceRoot(options);
        return new LocalDirLazySkillSource(
            Entries.localDir(sourceRoot.toString()),
            null,
            (Manifest manifest, String skillsPath) ->
                discover(options, manifest == null ? List.of() : manifest.extraPathGrants())
        );
    }

    /** Runs the discovery pass; unreadable or out-of-scope sources simply yield an empty index. */
    static List<SkillIndexEntry> discover(
        LocalDirLazySkillSourceOptions options, List<SandboxPathGrant> sourceGrants
    ) {
        Path base = baseDir(options);
        Path root;
        try {
            root = resolveLocalSkillSourcePath(options.src(), base, sourceGrants);
        } catch (RuntimeException error) {
            return List.of();
        }
        if (hasSymlinkAncestor(root) || !Files.isDirectory(root)) {
            return List.of();
        }

        List<Path> children;
        try (Stream<Path> listing = Files.list(root)) {
            children = listing
                .filter(Files::isDirectory)
                .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                .toList();
        } catch (IOException error) {
            return List.of();
        }

        List<SkillIndexEntry> index = new ArrayList<>();
        for (Path child : children) {
            String directoryName = child.getFileName().toString();
            Path skillMarkdown = child.resolve("SKILL.md");
            if (!isRegularFileWithoutSymlink(skillMarkdown)) {
                continue;
            }
            String markdown;
            try {
                markdown = Files.readString(skillMarkdown, StandardCharsets.UTF_8);
            } catch (IOException error) {
                continue;
            }
            Map<String, String> frontmatter = SandboxSkillFrontmatter.parse(markdown);
            index.add(new SkillIndexEntry(
                frontmatter.getOrDefault("name", directoryName),
                frontmatter.getOrDefault("description", "No description provided."),
                directoryName
            ));
        }
        return List.copyOf(index);
    }

    private static Path baseDir(LocalDirLazySkillSourceOptions options) {
        String configuredBase = options.baseDir();
        Path base = configuredBase == null
            ? Paths.get("").toAbsolutePath()
            : Paths.get(configuredBase).toAbsolutePath();
        return base.normalize();
    }

    private static Path resolveSourceRoot(LocalDirLazySkillSourceOptions options) {
        // Building the source itself never validates scope: containment is enforced during
        // discovery, against the manifest grants that exist at that point.
        return baseDir(options).resolve(options.src() == null ? "" : options.src()).normalize();
    }

    private static Path resolveLocalSkillSourcePath(
        String sourcePath, Path base, List<SandboxPathGrant> sourceGrants
    ) {
        Path resolved = base.resolve(sourcePath == null ? "" : sourcePath).normalize();
        if (HostPath.isHostPathWithinRoot(base, resolved)) {
            return resolved;
        }
        for (SandboxPathGrant grant : sourceGrants) {
            Path grantRoot = Paths.get(HostPath.sandboxPathGrantHostPath(grant)).toAbsolutePath()
                .normalize();
            if (HostPath.isHostPathWithinRoot(grantRoot, resolved)) {
                return resolved;
            }
        }
        throw new IllegalArgumentException("local skill source is outside base directory");
    }

    /** True when any ancestor of {@code path} is a symlink (the source root itself excluded). */
    private static boolean hasSymlinkAncestor(Path path) {
        Path current = path.toAbsolutePath().normalize().getParent();
        while (current != null) {
            Path parent = current.getParent();
            if (parent == null) {
                break;
            }
            if (Files.isSymbolicLink(current)) {
                return true;
            }
            if (!Files.exists(current)) {
                return false;
            }
            current = parent;
        }
        return false;
    }

    private static boolean isRegularFileWithoutSymlink(Path path) {
        return Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS);
    }

    /** Convenience for tests and callers that only need the parsed frontmatter map. */
    static Map<String, String> parseFrontmatter(String markdown) {
        return new LinkedHashMap<>(SandboxSkillFrontmatter.parse(markdown));
    }
}
