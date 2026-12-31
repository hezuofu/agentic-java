package io.agenticbox.sandbox.capabilities;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.memory.MemoryStore;
import io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig;
import io.agenticbox.sandbox.memory.SandboxMemoryLayout;
import io.agenticbox.sandbox.memory.SandboxMemoryPrompts;
import io.agenticbox.sandbox.memory.SandboxMemoryReadConfig;
import io.agenticbox.sandbox.memory.SandboxMemoryStorage;
import io.agenticbox.sandbox.path.RelativePaths;
import io.agenticbox.sandbox.runtime.SandboxSpans;
import io.agenticbox.sandbox.shared.SandboxPathProbe;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Memory capability, mirroring {@code MemoryCapability} in
 * {@code src/sandbox/capabilities/memory.ts}.
 *
 * <p>Two independent sides: {@code read} injects the memory summary into the system prompt, and
 * {@code generate} declares the layout the generation machinery writes into. At least one side must
 * be configured.</p>
 *
 * <p>The summary is read from the sandbox file first, then from the backing {@link MemoryStore};
 * a shell-only session falls back to the marker-wrapped {@code head -c} read the reference uses.
 * On the JVM every session exposes {@code readFile}, so the shell path is only reachable for a
 * session that explicitly throws {@link UnsupportedOperationException}.</p>
 */
public class MemoryCapability extends Capability {

    /** The capability type string. */
    public static final String TYPE = "memory";

    /** Default phase-one model, matching the reference. */
    public static final String DEFAULT_PHASE_ONE_MODEL = "gpt-5.4-mini";

    /** Default phase-two model, matching the reference. */
    public static final String DEFAULT_PHASE_TWO_MODEL = "gpt-5.4";

    /** Default memories directory. */
    public static final String DEFAULT_MEMORIES_DIR = "memories";

    /** Default sessions directory. */
    public static final String DEFAULT_SESSIONS_DIR = "sessions";

    /** Default summary file name. */
    public static final String DEFAULT_SUMMARY_FILE = "memory_summary.md";

    /** Cap on how much of the summary is read, matching {@code MEMORY_SUMMARY_MAX_BYTES}. */
    public static final long MEMORY_SUMMARY_MAX_BYTES = 1_000_000L;

    /** Begin marker wrapped around the shell-read summary. */
    public static final String MEMORY_BEGIN_MARKER = "__OPENAI_AGENTS_MEMORY_SUMMARY_BEGIN__";

    /** End marker wrapped around the shell-read summary. */
    public static final String MEMORY_END_MARKER = "__OPENAI_AGENTS_MEMORY_SUMMARY_END__";

    private final SandboxMemoryReadConfig read;
    private final SandboxMemoryGenerateConfig generate;
    private final SandboxMemoryLayout layout;
    private final MemoryStore store;

    /** Fails: the reference requires at least one of {@code read} or {@code generate}. */
    public MemoryCapability() {
        this(MemoryArgs.defaults());
    }

    public MemoryCapability(MemoryArgs args) {
        MemoryArgs resolved = args == null ? MemoryArgs.defaults() : args;
        this.read = normalizeReadConfig(resolved.read());
        this.generate = normalizeGenerateConfig(resolved.generate());
        this.layout = normalizeLayoutConfig(resolved.layout(), resolved.directory());
        this.store = resolved.store();
        if (this.read == null && this.generate == null) {
            throw new UserError("Memory requires at least one of `read` or `generate`.");
        }
    }

    /** Mirrors the {@code memory(args)} helper. */
    public static MemoryCapability memory(MemoryArgs args) {
        return new MemoryCapability(args);
    }

    /**
     * Mirrors the object-literal form {@code memory({read, generate, layout, store})} from
     * TypeScript, where {@code layout} may be a plain config object.
     */
    public static MemoryCapability memory(Map<String, Object> args) {
        Map<String, Object> resolved = args == null ? Map.of() : args;
        SandboxMemoryLayout layout = normalizeLayoutConfig(
            resolved.get("layout"), stringValue(resolved.get("directory")));
        Object store = resolved.get("store");
        if (store != null && !(store instanceof MemoryStore)) {
            throw new UserError("Memory `store` must be a MemoryStore.");
        }
        return new MemoryCapability(new MemoryArgs(
            resolved.get("read"),
            resolved.get("generate"),
            layout,
            null,
            (MemoryStore) store));
    }

    /** Mirrors {@code memory({read: true})}. */
    public static MemoryCapability memory() {
        return new MemoryCapability(MemoryArgs.readOnly());
    }

    /** Mirrors {@code isMemoryCapability(capability)}. */
    public static boolean isMemoryCapability(Capability capability) {
        return capability != null
            && TYPE.equals(capability.type())
            && capability instanceof MemoryCapability;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** Normalized read settings, or {@code null} when reading is disabled. */
    public SandboxMemoryReadConfig read() {
        return read;
    }

    /** Normalized generate settings, or {@code null} when generation is disabled. */
    public SandboxMemoryGenerateConfig generate() {
        return generate;
    }

    /** Normalized layout. */
    public SandboxMemoryLayout layout() {
        return layout;
    }

    /** Optional backing store used to hydrate and mirror memory files. */
    public MemoryStore store() {
        return store;
    }

    @Override
    public Set<String> requiredCapabilityTypes() {
        if (read == null) {
            return Set.of();
        }
        if (read.liveUpdateOrDefault(true)) {
            return Set.of("filesystem", "shell");
        }
        return Set.of("shell");
    }

    @Override
    public Manifest processManifest(Manifest manifest) {
        Manifest resolved = manifest == null ? Manifest.create() : manifest;
        boolean liveUpdate = read != null && read.liveUpdateOrDefault(true);
        if (liveUpdate || generate != null) {
            resolved = ensureDirectoryEntry(resolved, layout.memoriesDir());
        }
        if (generate != null) {
            resolved = ensureDirectoryEntry(resolved, layout.sessionsDir());
        }
        return resolved;
    }

    @Override
    public String instructions(Manifest manifest) {
        if (read == null) {
            return null;
        }
        SandboxSession session = requireBoundSession();
        if (store != null) {
            new SandboxMemoryStorage(session, store, runAs())
                .hydrateFromStore(layout.memoriesDir());
        }
        String memorySummary = readMemorySummary(session);
        if (memorySummary == null || memorySummary.isEmpty()) {
            return null;
        }
        return SandboxMemoryPrompts.renderMemoryReadPrompt(
            modelResourcePath(manifest, layout.memoriesDir()),
            memorySummary,
            read.liveUpdateOrDefault(true));
    }

    private String readMemorySummary(SandboxSession session) {
        String path = SandboxMemoryStorage.joinRelativePaths(layout.memoriesDir(), layout.summaryFile());

        if (!session.exists(path)) {
            return readStoredText(path);
        }

        byte[] payload;
        try {
            payload = withSandboxSpan("sandbox.memory.read_summary", spanData(path),
                span -> session.readFile(path, MEMORY_SUMMARY_MAX_BYTES));
        } catch (UnsupportedOperationException unsupported) {
            // The reference threads the bound run-as user and tracing parent into the shell read.
            return readMemorySummaryWithShell(session, path, runAs(), tracingParent());
        } catch (RuntimeException error) {
            if (SandboxPathProbe.isSandboxPathNotFoundError(error)) {
                return readStoredText(path);
            }
            throw error;
        }
        return normalizeMemorySummaryPayload(payload);
    }

    private String readStoredText(String path) {
        byte[] stored = store == null ? null : store.read(path);
        return stored == null ? null : normalizeMemorySummaryPayload(stored);
    }

    /**
     * Shell-only summary read: wraps {@code head -c} output in begin/end markers so the payload can
     * be sliced out of whatever noise the shell prints around it.
     */
    static String readMemorySummaryWithShell(SandboxSession session, String path) {
        return readMemorySummaryWithShell(session, path, null, null);
    }

    static String readMemorySummaryWithShell(SandboxSession session, String path, String runAs,
        Object tracingParent) {
        String command = "if [ -f " + shellQuote(path) + " ]; then"
            + " printf '%s\\n' " + shellQuote(MEMORY_BEGIN_MARKER) + ";"
            + " head -c " + MEMORY_SUMMARY_MAX_BYTES + " " + shellQuote(path) + ";"
            + " printf '\\n%s\\n' " + shellQuote(MEMORY_END_MARKER) + ";"
            + " fi";
        SandboxExecResult result = runWithSpan("sandbox.memory.read_summary",
            spanData(path, runAs), tracingParent,
            span -> session.execCommand(ExecCommandArgs.builder(command)
                .login(false)
                .yieldTimeMs(10_000L)
                .maxOutputTokens(20_000)
                .runAs(runAs)
                .build()));
        String output = result == null || result.output() == null ? "" : result.output();

        int begin = output.indexOf(MEMORY_BEGIN_MARKER);
        int end = begin < 0 ? -1 : output.indexOf(MEMORY_END_MARKER, begin + MEMORY_BEGIN_MARKER.length());
        if (begin < 0 || end < 0) {
            return null;
        }
        return normalizeMemorySummaryPayload(
            output.substring(begin + MEMORY_BEGIN_MARKER.length(), end));
    }

    private Map<String, Object> spanData(String path) {
        return spanData(path, runAs());
    }

    private static Map<String, Object> spanData(String path, String runAs) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("path", path);
        if (runAs != null) {
            data.put("run_as", runAs);
        }
        return data;
    }

    private <T> T withSandboxSpan(String name, Map<String, Object> data,
        Function<Span<SpanData.CustomSpanData>, T> fn) {
        return runWithSpan(name, data, tracingParent(), fn);
    }

    private static <T> T runWithSpan(String name, Map<String, Object> data, Object parent,
        Function<Span<SpanData.CustomSpanData>, T> fn) {
        if (parent instanceof Span<?> span) {
            return SandboxSpans.withSandboxSpan(name, data, fn, span);
        }
        if (parent instanceof Trace trace) {
            return SandboxSpans.withSandboxSpan(name, data, fn, trace);
        }
        return SandboxSpans.withSandboxSpan(name, data, fn);
    }

    private static Manifest ensureDirectoryEntry(Manifest manifest, String path) {
        String normalizedPath = RelativePaths.normalize(path);
        if (normalizedPath.isEmpty() || manifestHasOverlappingEntry(manifest, normalizedPath)) {
            return manifest;
        }
        return manifest.toBuilder()
            .putEntry(normalizedPath, DirEntry.of(Map.of()))
            .build();
    }

    private static boolean manifestHasOverlappingEntry(Manifest manifest, String path) {
        Map<String, ?> entries = manifest.entries();
        if (entries == null) {
            return false;
        }
        for (String entryPath : entries.keySet()) {
            String normalizedEntryPath = RelativePaths.normalize(entryPath);
            if (RelativePaths.pathsOverlap(normalizedEntryPath, path)) {
                return true;
            }
        }
        return false;
    }

    static SandboxMemoryReadConfig normalizeReadConfig(Object config) {
        if (config == null || Boolean.FALSE.equals(config)) {
            return null;
        }
        if (Boolean.TRUE.equals(config)) {
            return SandboxMemoryReadConfig.of(true, true);
        }
        if (config instanceof SandboxMemoryReadConfig typed) {
            if (Boolean.FALSE.equals(typed.enabled())) {
                return null;
            }
            return SandboxMemoryReadConfig.of(true, typed.liveUpdateOrDefault(true));
        }
        if (config instanceof Map<?, ?> map) {
            rejectKnownSnakeCaseConfigKeys(map, List.of("live_update"), "memory read config");
            if (Boolean.FALSE.equals(map.get("enabled"))) {
                return null;
            }
            Object liveUpdate = map.get("liveUpdate");
            return SandboxMemoryReadConfig.of(true,
                liveUpdate instanceof Boolean value ? value : null);
        }
        throw new UserError(
            "Memory read config must be a boolean, a SandboxMemoryReadConfig, or a config map.");
    }

    static SandboxMemoryGenerateConfig normalizeGenerateConfig(Object config) {
        if (config == null || Boolean.FALSE.equals(config)) {
            return null;
        }
        if (Boolean.TRUE.equals(config)) {
            return new SandboxMemoryGenerateConfig(
                DEFAULT_PHASE_ONE_MODEL,
                DEFAULT_PHASE_TWO_MODEL,
                null,
                SandboxMemoryGenerateConfig.DEFAULT_CONSOLIDATION_LIMIT,
                SandboxMemoryGenerateConfig.DEFAULT_PHASE_TWO_MAX_TURNS);
        }
        if (config instanceof SandboxMemoryGenerateConfig typed) {
            return normalizeTypedGenerateConfig(typed);
        }
        if (config instanceof Map<?, ?> map) {
            rejectKnownSnakeCaseConfigKeys(map, List.of(
                "max_raw_memories_for_consolidation",
                "phase_one_model",
                "phase_one_model_settings",
                "phase_two_model",
                "phase_two_model_settings",
                "phase_two_max_turns",
                "extra_prompt"), "memory generate config");
            if (Boolean.FALSE.equals(map.get("enabled"))) {
                return null;
            }
            String sharedModel = normalizeMemoryModel(map.get("model"));
            String phaseOneModel = firstModel(map.get("phaseOneModel"), sharedModel);
            String phaseTwoModel = firstModel(map.get("phaseTwoModel"), sharedModel);
            Object extraPrompt = map.get("extraPrompt") != null
                ? map.get("extraPrompt")
                : map.get("instructions");
            int maxRaw = requireConsolidationLimit(map.get("maxRawMemoriesForConsolidation"));
            int phaseTwoMaxTurns = requireNonNegativeInt(map.get("phaseTwoMaxTurns"),
                SandboxMemoryGenerateConfig.DEFAULT_PHASE_TWO_MAX_TURNS, "phaseTwoMaxTurns");
            return new SandboxMemoryGenerateConfig(
                phaseOneModel == null ? DEFAULT_PHASE_ONE_MODEL : phaseOneModel,
                phaseTwoModel == null ? DEFAULT_PHASE_TWO_MODEL : phaseTwoModel,
                extraPrompt instanceof String text && !text.isEmpty() ? text : null,
                maxRaw,
                phaseTwoMaxTurns,
                modelSettingsOf(map.get("phaseOneModelSettings"), "phaseOneModelSettings"),
                modelSettingsOf(map.get("phaseTwoModelSettings"), "phaseTwoModelSettings"));
        }
        throw new UserError(
            "Memory generate config must be a boolean, a SandboxMemoryGenerateConfig, or a config map.");
    }

    private static SandboxMemoryGenerateConfig normalizeTypedGenerateConfig(
        SandboxMemoryGenerateConfig typed) {
        int maxRaw = typed.maxRawMemoriesForConsolidation() == null
            ? SandboxMemoryGenerateConfig.DEFAULT_CONSOLIDATION_LIMIT
            : typed.maxRawMemoriesForConsolidation();
        requireConsolidationLimit(maxRaw);
        String phaseOne = normalizeMemoryModel(typed.phaseOneModel());
        String phaseTwo = normalizeMemoryModel(typed.phaseTwoModel());
        String extraPrompt = typed.extraPrompt() == null || typed.extraPrompt().isEmpty()
            ? null
            : typed.extraPrompt();
        int phaseTwoMaxTurns = typed.phaseTwoMaxTurns() == null
            ? SandboxMemoryGenerateConfig.DEFAULT_PHASE_TWO_MAX_TURNS
            : typed.phaseTwoMaxTurns();
        return new SandboxMemoryGenerateConfig(
            phaseOne == null ? DEFAULT_PHASE_ONE_MODEL : phaseOne,
            phaseTwo == null ? DEFAULT_PHASE_TWO_MODEL : phaseTwo,
            extraPrompt,
            maxRaw,
            phaseTwoMaxTurns,
            typed.phaseOneModelSettings(),
            typed.phaseTwoModelSettings());
    }

    /**
     * Accepts a {@link io.agenticbox.model.ModelSettings} instance or a plain settings map, the two
     * shapes a caller can pass for a phase's model settings.
     */
    private static io.agenticbox.model.ModelSettings modelSettingsOf(Object value, String key) {
        if (value == null) {
            return null;
        }
        if (value instanceof io.agenticbox.model.ModelSettings typed) {
            return typed;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> normalized = new java.util.LinkedHashMap<>();
            map.forEach((k, v) -> normalized.put(String.valueOf(k), v));
            return io.agenticbox.model.ModelSettings.fromMap(normalized);
        }
        throw new UserError("Memory generate config `" + key + "` must be model settings.");
    }

    private static int requireConsolidationLimit(Object value) {
        if (value == null) {
            return SandboxMemoryGenerateConfig.DEFAULT_CONSOLIDATION_LIMIT;
        }
        if (!(value instanceof Integer || value instanceof Long || value instanceof Short)) {
            throw new UserError(
                "MemoryGenerateConfig.maxRawMemoriesForConsolidation must be an integer between 1 and 4096.");
        }
        return requireConsolidationLimit(((Number) value).intValue());
    }

    private static int requireConsolidationLimit(int value) {
        if (value <= 0 || value > 4096) {
            throw new UserError(
                "MemoryGenerateConfig.maxRawMemoriesForConsolidation must be an integer between 1 and 4096.");
        }
        return value;
    }

    private static int requireNonNegativeInt(Object value, int fallback, String name) {
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Number number)) {
            throw new UserError("MemoryGenerateConfig." + name + " must be an integer.");
        }
        return number.intValue();
    }

    private static String normalizeMemoryModel(Object model) {
        if (!(model instanceof String text)) {
            return null;
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String firstModel(Object primary, String fallback) {
        if (primary instanceof String text && !text.trim().isEmpty()) {
            return text.trim();
        }
        return fallback;
    }

    /**
     * Accepts either the typed layout or a config map, matching the TypeScript
     * {@code MemoryLayoutConfig} object. {@code directory} stays supported as the deprecated alias
     * for {@code memoriesDir} and only applies when the layout leaves that path unset.
     */
    static SandboxMemoryLayout normalizeLayoutConfig(Object layout, String directory) {
        if (layout == null) {
            return normalizeLayoutConfig((SandboxMemoryLayout) null, directory);
        }
        if (layout instanceof SandboxMemoryLayout typed) {
            return normalizeLayoutConfig(typed, directory);
        }
        if (layout instanceof Map<?, ?> map) {
            rejectKnownSnakeCaseConfigKeys(map,
                List.of("memories_dir", "sessions_dir", "summary_file"), "memory layout config");
            String memoriesDir = stringValue(map.get("memoriesDir"));
            if (memoriesDir == null) {
                memoriesDir = stringValue(map.get("directory"));
            }
            String sessionsDir = stringValue(map.get("sessionsDir"));
            String summaryFile = stringValue(map.get("summaryFile"));
            return new SandboxMemoryLayout(
                normalizeRequiredRelativePath("layout.memoriesDir",
                    memoriesDir != null ? memoriesDir : directory != null ? directory : DEFAULT_MEMORIES_DIR),
                normalizeRequiredRelativePath("layout.sessionsDir",
                    sessionsDir != null ? sessionsDir : DEFAULT_SESSIONS_DIR),
                normalizeRequiredSummaryFile(summaryFile != null ? summaryFile : DEFAULT_SUMMARY_FILE));
        }
        throw new UserError(
            "Memory layout config must be a SandboxMemoryLayout or a config map.");
    }

    private static String stringValue(Object value) {
        return value instanceof String text && !text.trim().isEmpty() ? text : null;
    }

    static SandboxMemoryLayout normalizeLayoutConfig(SandboxMemoryLayout layout, String directory) {
        if (layout == null) {
            return new SandboxMemoryLayout(
                normalizeRequiredRelativePath("layout.memoriesDir",
                    directory != null ? directory : DEFAULT_MEMORIES_DIR),
                normalizeRequiredRelativePath("layout.sessionsDir", DEFAULT_SESSIONS_DIR),
                normalizeRequiredSummaryFile(DEFAULT_SUMMARY_FILE));
        }
        String memoriesDir = normalizeRequiredRelativePath("layout.memoriesDir", layout.memoriesDir());
        String sessionsDir = normalizeRequiredRelativePath("layout.sessionsDir", layout.sessionsDir());
        String summaryFile = normalizeRequiredSummaryFile(layout.summaryFile());
        return new SandboxMemoryLayout(memoriesDir, sessionsDir, summaryFile);
    }

    private static String normalizeRequiredSummaryFile(String value) {
        String normalized = normalizeRequiredRelativePath("layout.summaryFile", value);
        if (normalized.contains("/")) {
            throw new UserError("Memory layout.summaryFile must be a file name.");
        }
        return normalized;
    }

    static String normalizeRequiredRelativePath(String name, String value) {
        String normalized;
        try {
            normalized = strictNormalizeRelativePath(value);
        } catch (RuntimeException error) {
            throw new UserError(name
                + " must be relative to the sandbox workspace root and must not escape root, got: "
                + value);
        }
        if (normalized.isEmpty()) {
            throw new UserError(name + " must be non-empty.");
        }
        return normalized;
    }

    private static String strictNormalizeRelativePath(String path) {
        if (path == null) {
            throw new IllegalArgumentException("missing path");
        }
        String trimmed = path.trim();
        if (trimmed.isEmpty() || trimmed.equals(".")) {
            return "";
        }
        if (path.contains("\\")) {
            throw new IllegalArgumentException("Manifest path \"" + path + "\" must use \"/\" separators.");
        }
        if (trimmed.startsWith("/")) {
            throw new IllegalArgumentException("Manifest path \"" + path + "\" must be relative.");
        }
        for (String segment : path.split("/")) {
            if (segment.equals("..")) {
                throw new IllegalArgumentException(
                    "Manifest path \"" + path + "\" must not contain parent segments.");
            }
        }
        return RelativePaths.normalize(path);
    }

    static void rejectKnownSnakeCaseConfigKeys(Map<?, ?> value, List<String> keys, String source) {
        if (value == null) {
            return;
        }
        for (String key : keys) {
            if (value.containsKey(key)) {
                throw new UserError("Use camelCase config keys in " + source
                    + "; snake_case key \"" + key + "\" is not supported.");
            }
        }
    }

    static String normalizeMemorySummaryPayload(byte[] payload) {
        if (payload == null) {
            return null;
        }
        return normalizeMemorySummaryPayload(new String(payload, StandardCharsets.UTF_8));
    }

    static String normalizeMemorySummaryPayload(String payload) {
        if (payload == null) {
            return null;
        }
        String normalized = payload.trim();
        return normalized.isEmpty() ? null : normalized;
    }

    /** POSIX single-quote quoting, delegated to the shared helper mirroring {@code shellQuote}. */
    static String shellQuote(String value) {
        return io.agenticbox.sandbox.shared.ShellQuote.shellQuote(value == null ? "" : value);
    }
}
