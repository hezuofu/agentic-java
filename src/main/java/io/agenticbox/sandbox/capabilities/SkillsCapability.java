package io.agenticbox.sandbox.capabilities;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.GitRepoEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.LocalFileEntry;
import io.agenticbox.sandbox.error.SandboxSkillsConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.path.RelativePaths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Skills capability. Mirrors {@code SkillsCapability} in {@code sandbox/capabilities/skills.ts}:
 * validation, manifest materialization, index derivation, instructions rendering, the runtime
 * {@code SKILL.md} probe over a bound session, and the lazy {@code load_skill} tool.
 *
 * <p>{@code load_skill} is contributed only for {@code lazyFrom} sources, and staging needs a
 * session that implements {@link io.agenticbox.sandbox.session.SandboxEntryMaterializer}; a backend
 * without it fails loudly at assembly time instead of silently pretending the skill loaded. The tool
 * resolves its manifest lazily, because the manifest is rewritten during assembly and the capability
 * outlives that step.
 */
public class SkillsCapability extends Capability {
    public static final String DEFAULT_SKILLS_PATH = ".agents";
    static final String NO_DESCRIPTION = "No description provided.";

    static final String SKILLS_SECTION_INTRO = """
        A skill is a set of local instructions to follow that is stored in a `SKILL.md` file. Below is \
        the list of skills that can be used. Each entry includes a name, description, and file path so \
        you can open the source for full instructions when using a specific skill.""";

    static final String HOW_TO_USE_SKILLS_SECTION = """
        ### How to use skills
        - Discovery: The list above is the skills available in this session (name + description + file path). Skill bodies live on disk at the listed paths.
        - Trigger rules: If the user names a skill (with `$SkillName` or plain text) OR the task clearly matches a skill's description shown above, you must use that skill for that turn. Multiple mentions mean use them all. Do not carry skills across turns unless re-mentioned.
        - Missing/blocked: If a named skill isn't in the list or the path can't be read, say so briefly and continue with the best fallback.
        - How to use a skill (progressive disclosure):
          1) After deciding to use a skill, open its `SKILL.md`. Read only enough to follow the workflow.
          2) If `SKILL.md` points to extra folders such as `references/`, load only the specific files needed for the request; don't bulk-load everything.
          3) If `scripts/` exist, prefer running or patching them instead of retyping large code blocks.
          4) If `assets/` or templates exist, reuse them instead of recreating from scratch.
        - Coordination and sequencing:
          - If multiple skills apply, choose the minimal set that covers the request and state the order you'll use them.
          - Announce which skill(s) you're using and why (one short line). If you skip an obvious skill, say why.
        - Context hygiene:
          - Keep context small: summarize long sections instead of pasting them; only load extra files when needed.
          - Avoid deep reference-chasing: prefer opening only files directly linked from `SKILL.md` unless you're blocked.
          - When variants exist (frameworks, providers, domains), pick only the relevant reference file(s) and note that choice.
        - Safety and fallback: If a skill can't be applied cleanly (missing files, unclear instructions), state the issue, pick the next-best approach, and continue.""";

    static final String HOW_TO_USE_LAZY_SKILLS_SECTION = """
        ### How to use skills
        - Discovery: The list above is the skill index available in this session (name + description + workspace path). In lazy mode, those paths are loaded on demand instead of being present up front.
        - Trigger rules: If the user names a skill (with `$SkillName` or plain text) OR the task clearly matches a skill's description shown above, you must use that skill for that turn. Multiple mentions mean use them all. Do not carry skills across turns unless re-mentioned.
        - Missing/blocked: If a named skill isn't in the list or the path can't be read, say so briefly and continue with the best fallback.
        - How to use a skill (progressive disclosure):
          1) After deciding to use a lazy skill, call `load_skill` for that skill first, then open its `SKILL.md`.
          2) If `SKILL.md` points to extra folders such as `references/`, load only the specific files needed for the request; don't bulk-load everything.
          3) If `scripts/` exist, prefer running or patching them instead of retyping large code blocks.
          4) If `assets/` or templates exist, reuse them instead of recreating from scratch.
        - Coordination and sequencing:
          - If multiple skills apply, choose the minimal set that covers the request and state the order you'll use them.
          - Announce which skill(s) you're using and why (one short line). If you skip an obvious skill, say why.
        - Context hygiene:
          - Keep context small: summarize long sections instead of pasting them; only load extra files when needed.
          - Avoid deep reference-chasing: prefer opening only files directly linked from `SKILL.md` unless you're blocked.
          - When variants exist (frameworks, providers, domains), pick only the relevant reference file(s) and note that choice.
        - Safety and fallback: If a skill can't be applied cleanly (missing files, unclear instructions), state the issue, pick the next-best approach, and continue.""";

    private static final String LAZY_LOADING_SECTION = """
        ### Lazy loading
        - These skills are indexed for planning, but they are not materialized in the workspace yet.
        - Call `load_skill` with a single skill name from the list before reading its `SKILL.md` or other files from the workspace.
        - `load_skill` stages exactly one skill under the listed path. If you need more than one skill, call it multiple times.""";

    private final List<SkillDescriptor> skills;
    private final Entry from;
    private final LocalDirLazySkillSource lazyFrom;
    private final List<SkillIndexEntry> index;
    private final String skillsPath;
    /** Manifest seen by {@link #processManifest}, needed to resolve lazy skills inside the tool. */
    private Manifest activeManifest;

    public SkillsCapability(List<SkillDescriptor> skills, Entry from,
                            LocalDirLazySkillSource lazyFrom, List<SkillIndexEntry> index,
                            String skillsPath) {
        this.skills = skills == null ? List.of() : List.copyOf(skills);
        this.from = from;
        this.lazyFrom = lazyFrom;
        this.index = index == null ? null : List.copyOf(index);
        this.skillsPath = RelativePaths.normalize(
            skillsPath == null || skillsPath.isEmpty() ? DEFAULT_SKILLS_PATH : skillsPath);
        validate();
    }

    /** Builds from the TS-shaped {@link SkillsArgs} record; the direct analogue of {@code skills()}. */
    public SkillsCapability(SkillsArgs args) {
        this(args == null ? null : args.skills(), args == null ? null : args.from(),
            args == null ? null : args.lazyFrom(), args == null ? null : args.index(),
            args == null ? null : args.skillsPath());
    }

    /** Declares skills inline; the shorthand the TS {@code skills()} factory supports. */
    public static SkillsCapability of(List<SkillDescriptor> skills) {
        return new SkillsCapability(skills, null, null, null, DEFAULT_SKILLS_PATH);
    }

    /** The TypeScript {@code skills(args)} factory. */
    public static SkillsCapability skills(SkillsArgs args) {
        return new SkillsCapability(args);
    }

    /** Points at a directory that already contains the skill tree. */
    public static SkillsCapability fromEntry(Entry from) {
        return new SkillsCapability(null, from, null, null, DEFAULT_SKILLS_PATH);
    }

    /** Indexes a directory without materializing it; skills are staged by {@code load_skill}. */
    public static SkillsCapability lazyFrom(LocalDirLazySkillSource lazyFrom) {
        return new SkillsCapability(null, null, lazyFrom, null, DEFAULT_SKILLS_PATH);
    }

    @Override
    public String type() {
        return "skills";
    }

    public List<SkillDescriptor> skills() {
        return skills;
    }

    public Entry from() {
        return from;
    }

    public LocalDirLazySkillSource lazyFrom() {
        return lazyFrom;
    }

    public List<SkillIndexEntry> index() {
        return index;
    }

    public String skillsPath() {
        return skillsPath;
    }

    private void validate() {
        int configuredSources = (skills.isEmpty() ? 0 : 1) + (from == null ? 0 : 1)
            + (lazyFrom == null ? 0 : 1);
        if (configuredSources == 0) {
            throw new SandboxSkillsConfigError(
                "skills capability requires `skills`, `from`, or `lazyFrom`.");
        }
        if (configuredSources > 1) {
            throw new SandboxSkillsConfigError(
                "skills capability accepts only one of `skills`, `from`, or `lazyFrom`.");
        }
        if (from != null && !isDirectoryLike(from)) {
            throw new SandboxSkillsConfigError(
                "skills from must be a directory-like entry such as dir, git_repo, or mount.");
        }

        Set<String> seenNames = new LinkedHashSet<>();
        for (SkillDescriptor skill : skills) {
            String normalizedName = RelativePaths.normalize(skill.name());
            if (!seenNames.add(normalizedName)) {
                throw new SandboxSkillsConfigError("duplicate skill name: " + skill.name());
            }
        }
    }

    private static boolean isDirectoryLike(Entry entry) {
        return entry instanceof DirEntry
            || entry instanceof LocalDirEntry
            || entry instanceof GitRepoEntry
            || "mount".equals(entry.type())
            || "s3_mount".equals(entry.type())
            || "gcs_mount".equals(entry.type())
            || "r2_mount".equals(entry.type())
            || "azure_blob_mount".equals(entry.type())
            || "box_mount".equals(entry.type())
            || "s3_files_mount".equals(entry.type());
    }

    /**
     * Materializes declared skills (or the {@code from} tree) under {@code skillsPath}, refusing to
     * overwrite anything the manifest already declares. A lazy source is left alone on purpose: the
     * whole point is that its contents are staged later, one skill at a time.
     */
    @Override
    public Manifest processManifest(Manifest manifest) {
        Map<String, Entry> entries = new LinkedHashMap<>(manifest.entries());
        Set<String> existingPaths = new LinkedHashSet<>();
        entries.keySet().forEach(path -> existingPaths.add(RelativePaths.normalize(path)));

        if (lazyFrom != null) {
            List<String> overlaps = existingPaths.stream()
                .filter(path -> RelativePaths.pathsOverlap(path, skillsPath))
                .sorted()
                .toList();
            if (!overlaps.isEmpty()) {
                throw new SandboxSkillsConfigError(
                    "skills lazyFrom path overlaps existing manifest entries: "
                        + String.join(", ", overlaps));
            }
            return remember(manifest);
        }

        if (from != null) {
            String overlap = existingPaths.stream()
                .filter(path -> RelativePaths.pathsOverlap(path, skillsPath))
                .findFirst()
                .orElse(null);
            if (overlap != null) {
                throw new SandboxSkillsConfigError(
                    "skills path overlaps existing manifest entries: " + overlap);
            }
            entries.put(skillsPath, from);
            return remember(rebuild(manifest, entries));
        }

        for (SkillDescriptor skill : skills) {
            String skillPath = RelativePaths.join(skillsPath, skill.name());
            String overlap = existingPaths.stream()
                .filter(path -> RelativePaths.pathsOverlap(path, skillPath))
                .findFirst()
                .orElse(null);
            if (overlap != null) {
                throw new SandboxSkillsConfigError(
                    "skill path overlaps existing manifest entries: " + skillPath);
            }
            entries.put(skillPath, renderSkillDescriptor(skill));
            existingPaths.add(skillPath);
        }
        return remember(rebuild(manifest, entries));
    }

    private Manifest remember(Manifest manifest) {
        this.activeManifest = manifest;
        return manifest;
    }

    /** Configuration copy: bindings and the remembered manifest stay behind. */
    @Override
    public Capability copy() {
        return new SkillsCapability(skills, from, lazyFrom, index, skillsPath);
    }

    private static Manifest rebuild(Manifest manifest, Map<String, Entry> entries) {
        return Manifest.builder()
            .version(manifest.version())
            .root(manifest.root())
            .entries(entries)
            .environment(manifest.environment())
            .users(manifest.users())
            .groups(manifest.groups())
            .extraPathGrants(manifest.extraPathGrants().stream()
                .map(io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit::from)
                .toList())
            .remoteMountCommandAllowlist(manifest.remoteMountCommandAllowlist())
            .build();
    }

    /** Builds the directory entry a declared skill materializes to. */
    static DirEntry renderSkillDescriptor(SkillDescriptor skill) {
        Map<String, Entry> children = new LinkedHashMap<>();
        children.put("SKILL.md", normalizeSkillContent(skill));
        if (!skill.scripts().isEmpty()) {
            children.put("scripts",
                new DirEntry(EntryCommon.empty(), new LinkedHashMap<>(skill.scripts())));
        }
        if (!skill.references().isEmpty()) {
            children.put("references",
                new DirEntry(EntryCommon.empty(), new LinkedHashMap<>(skill.references())));
        }
        if (!skill.assets().isEmpty()) {
            children.put("assets",
                new DirEntry(EntryCommon.empty(), new LinkedHashMap<>(skill.assets())));
        }
        return new DirEntry(EntryCommon.empty(), children);
    }

    private static Entry normalizeSkillContent(SkillDescriptor skill) {
        if (skill.binaryContent() != null) {
            return new FileEntry(EntryCommon.empty(),
                new String(skill.binaryContent(), java.nio.charset.StandardCharsets.ISO_8859_1));
        }
        return new FileEntry(EntryCommon.empty(), skill.content() == null ? "" : skill.content());
    }

    @Override
    public String instructions(Manifest manifest) {
        List<SkillIndexEntry> runtimeMetadata = resolveRuntimeMetadata(manifest);
        List<SkillIndexEntry> metadata = resolveSkillsMetadata(manifest, runtimeMetadata).stream()
            .map(skill -> new SkillIndexEntry(skill.name(), skill.description(),
                modelResourcePath(manifest, skill.path() == null ? skill.name() : skill.path())))
            .toList();
        if (metadata.isEmpty() && from != null) {
            return renderSkillsDiscoveryInstructions(
                modelResourcePath(manifest, skillsPath.isEmpty() ? "." : skillsPath));
        }
        if (metadata.isEmpty()) {
            return null;
        }
        return renderSkillsInstructions(metadata, lazyFrom != null);
    }

    /**
     * Probes the live workspace for skills: lists the skills path, reads each child's SKILL.md and
     * takes the name/description from its frontmatter. A directory without SKILL.md is skipped; a
     * missing skills path means "no skills" rather than an error.
     *
     * <p>When the listing has directories but none carries readable metadata, the declared manifest
     * tree is used as a fallback, because a partially materialized workspace should still advertise
     * the skills it declares.
     */
    List<SkillIndexEntry> resolveRuntimeMetadata(Manifest manifest) {
        if (from == null || session() == null) {
            return null;
        }
        List<SandboxDirectoryEntry> entries;
        try {
            entries = session().listDirectory(skillsPath);
        } catch (RuntimeException error) {
            if (isPathNotFound(error)) {
                return List.of();
            }
            throw error;
        }

        List<SkillIndexEntry> metadata = new ArrayList<>();
        for (SandboxDirectoryEntry entry : entries == null ? List.<SandboxDirectoryEntry>of() : entries) {
            if (!SandboxDirectoryEntry.Type.DIR.wireValue().equals(entry.type())) {
                continue;
            }
            String markdown;
            try {
                byte[] content = session().readFile(
                    RelativePaths.join(entry.path(), "SKILL.md"), 0);
                markdown = content == null ? ""
                    : new String(content, java.nio.charset.StandardCharsets.UTF_8);
            } catch (RuntimeException error) {
                if (isPathNotFound(error)) {
                    continue;
                }
                throw error;
            }
            Map<String, String> frontmatter = SandboxSkillFrontmatter.parse(markdown);
            metadata.add(new SkillIndexEntry(
                frontmatter.getOrDefault("name", entry.name()),
                frontmatter.getOrDefault("description", NO_DESCRIPTION),
                entry.name()));
        }
        if (!metadata.isEmpty() || entries == null || entries.isEmpty()) {
            return metadata;
        }
        return availableDeclaredSkills(entries);
    }

    /**
     * Declared skills that are actually present on disk. Used when a shallow listing produced no
     * metadata: the manifest knows the skills, and {@code exists} confirms each SKILL.md.
     */
    List<SkillIndexEntry> availableDeclaredSkills(List<SandboxDirectoryEntry> listing) {
        if (index != null || session() == null) {
            return List.of();
        }
        List<SkillIndexEntry> available = new ArrayList<>();
        for (SkillIndexEntry skill : deriveIndexFromDirEntry(from, "eager")) {
            String relative = RelativePaths.normalize(skill.name());
            // A shallow listing already covered every direct child, so only nested declarations need
            // a second look.
            if (listing != null) {
                String[] segments = relative.split("/", 2);
                String parent = segments[0];
                boolean nested = segments.length > 1 && !segments[1].isEmpty();
                boolean parentListed = listing.stream().anyMatch(entry ->
                    SandboxDirectoryEntry.Type.DIR.wireValue().equals(entry.type())
                        && parent.equals(entry.name()));
                if (!nested || !parentListed) {
                    continue;
                }
            }
            String path = RelativePaths.join(RelativePaths.join(skillsPath, relative), "SKILL.md");
            try {
                if (session().exists(path)) {
                    available.add(skill);
                }
            } catch (RuntimeException error) {
                if (!isPathNotFound(error)) {
                    throw error;
                }
            }
        }
        return available;
    }

    /** Best-effort not-found detection; the JVM session SPI has no single not-found error type. */
    private static boolean isPathNotFound(RuntimeException error) {
        if (error instanceof io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError) {
            return true;
        }
        String message = error.getMessage();
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("no such file") || lower.contains("not found");
    }
    /** Index rows after path resolution, sorted by name like TS. */
    public List<SkillIndexEntry> resolveSkillsMetadata(Manifest manifest) {
        return resolveSkillsMetadata(manifest, null);
    }

    /** Index rows, preferring the runtime listing when the workspace could be probed. */
    public List<SkillIndexEntry> resolveSkillsMetadata(Manifest manifest,
                                                       List<SkillIndexEntry> runtimeMetadata) {
        if (!skills.isEmpty()) {
            return skills.stream()
                .map(skill -> new SkillIndexEntry(skill.name(), skill.description(),
                    RelativePaths.join(skillsPath, skill.name())))
                .sorted(Comparator.comparing(SkillIndexEntry::name))
                .toList();
        }
        List<SkillIndexEntry> configured = resolveLazySkillIndex(manifest);
        if (configured == null) {
            configured = index != null ? index
                : runtimeMetadata != null ? runtimeMetadata
                : deriveIndexFromDirEntry(from, "eager");
        }
        return configured.stream()
            .map(skill -> new SkillIndexEntry(skill.name(), skill.description(),
                RelativePaths.join(skillsPath,
                    skill.path() == null ? RelativePaths.normalize(skill.name()) : skill.path())))
            .sorted(Comparator.comparing(SkillIndexEntry::name))
            .toList();
    }

    private List<SkillIndexEntry> resolveLazySkillIndex(Manifest manifest) {
        if (lazyFrom == null) {
            return null;
        }
        if (lazyFrom.index() != null) {
            return lazyFrom.index();
        }
        if (lazyFrom.getIndex() != null) {
            List<SkillIndexEntry> derived = lazyFrom.getIndex().apply(manifest, skillsPath);
            if (derived != null && !derived.isEmpty()) {
                return derived;
            }
        }
        List<SkillIndexEntry> derived = deriveIndexFromDirEntry(lazyFrom.source(), "lazy");
        return derived.isEmpty() ? null : derived;
    }

    /**
     * Derives index rows from a manifest directory entry. In eager mode a child counts only when a
     * SKILL.md is declared, either inside the child or beside it by relative path; in lazy mode every
     * child directory counts, because the files are not there yet.
     */
    static List<SkillIndexEntry> deriveIndexFromDirEntry(Entry entry, String mode) {
        if (!(entry instanceof DirEntry dir) || dir.children() == null) {
            return List.of();
        }
        List<SkillIndexEntry> derived = new ArrayList<>();
        for (Map.Entry<String, Entry> child : dir.children().entrySet()) {
            if (!(child.getValue() instanceof DirEntry childDir)) {
                continue;
            }
            boolean counts = "lazy".equals(mode)
                || declaresSkillFile(childDir)
                || declaresSkillFile(dir, RelativePaths.join(child.getKey(), "SKILL.md"));
            if (!counts) {
                continue;
            }
            String description = childDir.common() == null ? null : childDir.common().description();
            derived.add(new SkillIndexEntry(child.getKey(),
                description == null || description.isEmpty() ? NO_DESCRIPTION : description));
        }
        return derived;
    }

    private static boolean declaresSkillFile(DirEntry directory) {
        return declaresSkillFile(directory, "SKILL.md");
    }

    private static boolean declaresSkillFile(DirEntry directory, String skillPath) {
        String expected = RelativePaths.normalize(skillPath == null ? "SKILL.md" : skillPath);
        if (directory.children() == null) {
            return false;
        }
        return directory.children().entrySet().stream().anyMatch(entry -> {
            Entry value = entry.getValue();
            boolean isFile = value instanceof FileEntry || value instanceof LocalFileEntry;
            return isFile && RelativePaths.normalize(entry.getKey()).equals(expected);
        });
    }

    /**
     * Finds the single lazy skill matching a requested name. Ambiguity is an error rather than a
     * guess: staging the wrong skill would run the agent against unrelated instructions.
     */
    public SkillIndexEntry resolveLazySkillMatch(String skillName, Manifest manifest) {
        List<SkillIndexEntry> candidates = resolveLazySkillIndex(manifest);
        if (candidates == null) {
            candidates = index != null ? index : List.of();
        }
        List<SkillIndexEntry> matches = candidates.stream().filter(skill -> {
            String relativePath = RelativePaths.normalize(
                skill.path() == null ? skill.name() : skill.path());
            String baseName = relativePath.isEmpty() ? relativePath
                : relativePath.substring(relativePath.lastIndexOf('/') + 1);
            return skillName.equals(skill.name())
                || skillName.equals(relativePath)
                || skillName.equals(baseName);
        }).toList();

        if (matches.isEmpty()) {
            throw new SandboxSkillsConfigError("lazy skill not found: " + skillName);
        }
        if (matches.size() > 1) {
            throw new SandboxSkillsConfigError("lazy skill name is ambiguous: " + skillName);
        }
        return matches.get(0);
    }

    /**
     * The {@code load_skill} tool for lazy sources. Only declared in lazy mode, like TS: when skills
     * are materialized up front there is nothing to load.
     */
    /**
     * Contributes {@code load_skill} only for lazy sources, exactly like TS: when skills are
     * materialized up front there is nothing to load. The session must be able to stage entries,
     * which is checked here so a misconfigured backend fails at assembly time.
     */
    @Override
    public List<Object> tools() {
        if (lazyFrom == null) {
            return List.of();
        }
        SandboxSession session = requireBoundSession();
        if (!(session instanceof SandboxEntryMaterializer)) {
            throw new SandboxSkillsConfigError(
                "Skills sandbox sessions must provide pathExists() and materializeEntry().");
        }
        return List.of(loadSkillTool());
    }

    public Agent.Tool loadSkillTool(Manifest manifest) {
        if (lazyFrom == null) {
            throw new SandboxSkillsConfigError(
                "skills capability declares load_skill only for lazyFrom sources.");
        }
        return buildLoadSkillTool(() -> manifest);
    }

    /**
     * {@code load_skill} bound to the manifest remembered by {@link #processManifest}. Resolving the
     * manifest lazily keeps the tool usable after the manifest is rewritten during assembly.
     */
    public Agent.Tool loadSkillTool() {
        if (lazyFrom == null) {
            throw new SandboxSkillsConfigError(
                "skills capability declares load_skill only for lazyFrom sources.");
        }
        return buildLoadSkillTool(() -> {
            Manifest bound = activeManifest;
            if (bound == null) {
                throw new SandboxSkillsConfigError(
                    "skills load_skill needs the manifest: call processManifest() first.");
            }
            return bound;
        });
    }

    private Agent.Tool buildLoadSkillTool(java.util.function.Supplier<Manifest> manifestSupplier) {
        SandboxSession session = requireBoundSession();
        java.util.Map<String, Object> skillNameProperty = new java.util.LinkedHashMap<>();
        skillNameProperty.put("type", "string");
        skillNameProperty.put("minLength", 1);
        skillNameProperty.put("description",
            "Name of the lazily configured skill to materialize.");
        java.util.Map<String, Object> schema = new java.util.LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", java.util.Map.of("skill_name", skillNameProperty));
        schema.put("required", java.util.List.of("skill_name"));
        schema.put("additionalProperties", false);

        Model.ToolSpec spec = new Model.ToolSpec(
            "load_skill",
            "Load a single lazily configured skill into the sandbox so its SKILL.md, scripts, "
                + "references, and assets can be read from the workspace.",
            Agent.json(schema));
        return new Agent.Tool(spec, (context, arguments) -> {
            String skillName = arguments.path("skill_name").asText("");
            if (skillName.isEmpty()) {
                throw new SandboxSkillsConfigError("load_skill requires a non-empty skill_name.");
            }
            StageResult staged = stageLazySkill(skillName, manifestSupplier.get(), session);
            return Agent.json(java.util.Map.of(
                "status", staged.status(),
                "skill_name", staged.skillName(),
                "path", staged.path()));
        }, null, null, null, null, null);
    }
    /** Result of staging one lazy skill: whether its SKILL.md was already present or just copied. */
    public record StageResult(String status, String skillName, String path) {
    }

    /**
     * Stages exactly one lazily indexed skill into the workspace and reports whether it was already
     * there. Mirrors the {@code load_skill} execution: the markdown file is the readiness probe, so a
     * half-copied directory is retried instead of treated as loaded.
     */
    public StageResult stageLazySkill(String skillName, Manifest manifest,
                                      SandboxSession session) {
        if (lazyFrom == null) {
            throw new SandboxSkillsConfigError("skills capability has no lazyFrom source to load from.");
        }
        if (!(session instanceof SandboxEntryMaterializer materializer)) {
            throw new SandboxSkillsConfigError(
                "Skills sandbox sessions must provide pathExists() and materializeEntry().");
        }
        SkillIndexEntry match = resolveLazySkillMatch(skillName, manifest);
        String relativeSkillPath = RelativePaths.normalize(
            match.path() == null ? match.name() : match.path());
        String destinationPath = RelativePaths.join(skillsPath, relativeSkillPath);
        String skillMarkdownPath = RelativePaths.join(destinationPath, "SKILL.md");
        String modelPath = modelResourcePath(manifest, destinationPath);

        if (session.exists(skillMarkdownPath)) {
            return new StageResult("already_loaded", match.name(), modelPath);
        }
        materializer.materializeEntry(destinationPath,
            resolveLazySkillEntry(lazyFrom.source(), relativeSkillPath));
        return new StageResult("loaded", match.name(), modelPath);
    }

    /**
     * Rewrites a lazy source so it points at one skill subtree: a local directory gets the skill path
     * appended, a git repo gets it appended to its subpath, and an in-manifest directory is walked to
     * the child.
     */
    Entry resolveLazySkillEntry(Entry source, String relativeSkillPath) {
        String type = source.type();
        if ("local_dir".equals(type)) {
            String src = ((LocalDirEntry) source).src();
            if (src == null || src.isEmpty()) {
                throw new SandboxSkillsConfigError(
                    "Lazy skill local_dir sources require a concrete src value.");
            }
            return new LocalDirEntry(((LocalDirEntry) source).common(),
                joinSourcePath(src, relativeSkillPath));
        }
        if ("git_repo".equals(type)) {
            GitRepoEntry repo = (GitRepoEntry) source;
            String baseSubpath = repo.subpath() == null ? "" : RelativePaths.normalize(repo.subpath());
            return new GitRepoEntry(repo.common(), repo.host(), repo.repo(), repo.ref(),
                RelativePaths.join(baseSubpath, relativeSkillPath));
        }
        if ("dir".equals(type)) {
            Entry child = readDirChild((DirEntry) source, relativeSkillPath);
            if (child == null) {
                throw new SandboxSkillsConfigError(
                    "lazy skill source path not found: " + relativeSkillPath);
            }
            return child;
        }
        throw new SandboxSkillsConfigError("Lazy skill source type is not supported yet: " + type);
    }

    private static String joinSourcePath(String sourceRoot, String relativePath) {
        String trimmedRoot = sourceRoot.replaceAll("[\\\\/]+$", "");
        return trimmedRoot.isEmpty() ? relativePath : trimmedRoot + "/" + relativePath;
    }

    private static Entry readDirChild(DirEntry source, String relativeSkillPath) {
        Entry current = source;
        for (String segment : RelativePaths.normalize(relativeSkillPath).split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (!(current instanceof DirEntry dir) || dir.children() == null) {
                return null;
            }
            current = dir.children().get(segment);
        }
        return current;
    }
    static String renderSkillsDiscoveryInstructions(String resolvedSkillsPath) {        return "## Skills\n" + SKILLS_SECTION_INTRO
            + "\n\n### Skill source\n- Skills are materialized under " + resolvedSkillsPath
            + "\n- Discover available skills by inspecting child directories and their SKILL.md files"
            + " at runtime.\n\n" + HOW_TO_USE_SKILLS_SECTION;
    }

    static String renderSkillsInstructions(List<SkillIndexEntry> metadata, boolean lazy) {
        String availableSkills = metadata.stream()
            .map(skill -> "- " + skill.name() + ": " + skill.description() + " (file: "
                + (skill.path() == null ? skill.name() : skill.path()) + ")")
            .reduce((left, right) -> left + "\n" + right)
            .orElse("");
        String lazyLoadingSection = lazy ? LAZY_LOADING_SECTION + "\n\n" : "";
        String usageInstructions = lazy ? HOW_TO_USE_LAZY_SKILLS_SECTION : HOW_TO_USE_SKILLS_SECTION;
        return "## Skills\n" + SKILLS_SECTION_INTRO
            + "\n\n### Available skills\n" + availableSkills + "\n\n"
            + lazyLoadingSection + usageInstructions;
    }
}
