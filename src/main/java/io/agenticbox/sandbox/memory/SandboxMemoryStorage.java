package io.agenticbox.sandbox.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * File operations for memory generation, mirroring {@code SandboxMemoryStorage} in
 * {@code memory/storage.ts}: layout bootstrap, JSONL appends, text reads/writes, and the phase-two
 * selection files.
 *
 * <p>The TS implementation has a shell-only fallback for sessions without {@code readFile}; the JVM
 * {@link SandboxSession} SPI always exposes {@code readFile}/{@code writeFile}, so only the direct path
 * is implemented. Directory creation still goes through the session shell, because the SPI has no
 * mkdir.
 */
public final class SandboxMemoryStorage implements SandboxMemoryStore {

    /** Cap on how much of a memory file is read, matching {@code MEMORY_TEXT_MAX_BYTES}. */
    public static final long MEMORY_TEXT_MAX_BYTES = 1_000_000L;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final SandboxSession session;
    private final MemoryStore backingStore;
    private String runAs;

    public SandboxMemoryStorage(SandboxSession session) {
        this(session, null, null);
    }

    public SandboxMemoryStorage(SandboxSession session, MemoryStore backingStore, String runAs) {
        if (session == null) {
            throw new IllegalArgumentException("memory storage requires a session");
        }
        this.session = session;
        this.backingStore = backingStore;
        this.runAs = runAs;
    }

    /** Normalizes a manifest-relative path: drops empty and {@code .} segments. */
    public static String normalizeRelativePath(String path) {
        if (path == null) {
            return "";
        }
        return Arrays.stream(path.split("/"))
            .filter(part -> !part.isEmpty() && !part.equals("."))
            .reduce((left, right) -> left + "/" + right)
            .orElse("");
    }

    public static String joinRelativePaths(String... parts) {
        String result = "";
        for (String part : parts) {
            String normalized = normalizeRelativePath(part);
            if (normalized.isEmpty()) {
                continue;
            }
            result = result.isEmpty() ? normalized : result + "/" + normalized;
        }
        return result;
    }

    public void updateRuntimeContext(String runAs) {
        this.runAs = runAs;
    }

    /** Creates the directory skeleton and the two bootstrap files expected by memory agents. */
    public void ensureLayout(SandboxMemoryLayout layout) {
        String memoriesDir = layout.memoriesDir();
        ensureDir(memoriesDir);
        ensureDir(joinRelativePaths(memoriesDir, "raw_memories"));
        ensureDir(joinRelativePaths(memoriesDir, "rollout_summaries"));
        ensureDir(joinRelativePaths(memoriesDir, "skills"));
        ensureDir(layout.sessionsDir());
        ensureFile(joinRelativePaths(memoriesDir, "MEMORY.md"));
        if (!layout.summaryFile().isEmpty()) {
            ensureFile(joinRelativePaths(memoriesDir, layout.summaryFile()));
        }
    }

    /**
     * Copies every store file under {@code prefix} into the workspace, skipping paths that already
     * exist there. Mirrors {@code hydrateFromStore} in {@code memory/storage.ts}: a store that cannot
     * list, or a session that cannot materialize entries, is a no-op rather than an error.
     */
    public void hydrateFromStore(String prefix) {
        if (backingStore == null || !(session instanceof SandboxEntryMaterializer materializer)) {
            return;
        }
        List<String> files = backingStore.list(prefix);
        if (files == null || files.isEmpty()) {
            return;
        }
        List<String> sorted = new ArrayList<>(files);
        sorted.sort(String::compareTo);
        for (String filePath : sorted) {
            String normalizedPath = normalizeRelativePath(filePath);
            if (normalizedPath.isEmpty() || session.exists(normalizedPath)) {
                continue;
            }
            byte[] payload = backingStore.read(filePath);
            if (payload == null || payload.length == 0) {
                continue;
            }
            materializer.materializeEntry(normalizedPath,
                FileEntry.of(new String(payload, StandardCharsets.UTF_8)));
        }
    }

    /** Appends one JSON line, inserting a newline separator when the file does not end with one. */
    public void appendJsonl(String path, Object payload) {
        String line;
        try {
            line = JSON.writeValueAsString(payload);
        } catch (Exception error) {
            throw new UserError("Failed to encode memory JSONL line: " + error.getMessage());
        }
        String normalized = normalizeRelativePath(path);
        String existing = readText(normalized);
        String separator = existing != null && !existing.isEmpty() && !existing.endsWith("\n") ? "\n" : "";
        writeText(normalized, (existing == null ? "" : existing) + separator + line + "\n");
    }

    /** Reads a memory file as UTF-8 text, falling back to the backing store when absent in the sandbox. */
    public String readText(String path) {
        String normalized = normalizeRelativePath(path);
        if (!session.exists(normalized)) {
            byte[] stored = backingStore == null ? null : backingStore.read(normalized);
            return stored == null ? null : new String(stored, StandardCharsets.UTF_8);
        }
        byte[] payload = session.readFile(normalized, MEMORY_TEXT_MAX_BYTES);
        return payload == null ? null : new String(payload, StandardCharsets.UTF_8);
    }

    public void writeText(String path, String content) {
        String normalized = normalizeRelativePath(path);
        String text = content == null ? "" : content;
        session.writeFile(normalized, text.getBytes(StandardCharsets.UTF_8));
        if (backingStore != null) {
            backingStore.write(normalized, text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Lists a directory; a missing directory yields an empty list rather than an error. */
    public List<SandboxDirectoryEntry> listDir(String path) {
        try {
            List<SandboxDirectoryEntry> entries = session.listDirectory(normalizeRelativePath(path));
            return entries == null ? List.of() : entries;
        } catch (RuntimeException error) {
            return List.of();
        }
    }

    @Override
    public String readTranscript(SandboxMemoryLayout layout, String rolloutId) {
        return readText(layout.rolloutTranscriptPath(rolloutId));
    }

    /** Writes artifacts with unknown metadata; callers that parsed the transcript use the fuller form. */
    @Override
    public void writeArtifacts(SandboxMemoryLayout layout, String rolloutId, MemoryRolloutArtifacts artifacts) {
        writeRolloutArtifacts(layout, rolloutId, artifacts, null, null);
    }

    @Override
    public void consolidate(SandboxMemoryLayout layout, int maxRawMemories) {
        MemorySelectionItem.PhaseTwoInputSelection selection =
            buildPhaseTwoInputSelection(layout.memoriesDir(), maxRawMemories);
        if (!rebuildRawMemories(layout.memoriesDir(), selection.selected())) {
            return;
        }
        writePhaseTwoSelection(layout.memoriesDir(), selection.selected());
    }

    /**
     * Writes the raw memory and rollout summary files for one rollout, and returns the summary file
     * path so callers can include it in prompts.
     */
    public String writeRolloutArtifacts(
        SandboxMemoryLayout layout, String rolloutId, MemoryRolloutArtifacts artifacts,
        String updatedAt, String terminalState
    ) {
        String slug = normalizeRolloutSlug(artifacts.rolloutSlug());
        String rolloutPath = layout.rolloutTranscriptPath(rolloutId);
        String summaryFile = joinRelativePaths("rollout_summaries", rolloutId + "_" + slug + ".md");
        writeText(layout.rawMemoryPath(rolloutId), formatRawMemory(
            updatedAt, rolloutId, rolloutPath, summaryFile, terminalState, artifacts.rawMemory()));
        writeText(joinRelativePaths(layout.memoriesDir(), summaryFile), formatRolloutSummary(
            updatedAt, rolloutPath, sessionIdOrEmpty(), terminalState, artifacts.rolloutSummary()));
        return summaryFile;
    }

    /** Selects raw memories for phase two, newest first, capped at the consolidation limit. */
    public MemorySelectionItem.PhaseTwoInputSelection buildPhaseTwoInputSelection(
        String memoriesDir, int maxRawMemories
    ) {
        List<MemorySelectionItem> current = listCurrentSelectionItems(memoriesDir);
        List<MemorySelectionItem> selected = current.stream().limit(Math.max(1, maxRawMemories)).toList();
        List<MemorySelectionItem> prior = readPhaseTwoSelection(memoriesDir);
        LinkedHashSet<String> selectedIds = new LinkedHashSet<>(selected.stream()
            .map(MemorySelectionItem::rolloutId).toList());
        LinkedHashSet<String> priorIds = new LinkedHashSet<>(prior.stream()
            .map(MemorySelectionItem::rolloutId).toList());
        LinkedHashSet<String> retained = new LinkedHashSet<>();
        for (String id : selectedIds) {
            if (priorIds.contains(id)) {
                retained.add(id);
            }
        }
        List<MemorySelectionItem> removed = prior.stream()
            .filter(item -> !selectedIds.contains(item.rolloutId()))
            .toList();
        return new MemorySelectionItem.PhaseTwoInputSelection(selected, retained, removed);
    }

    /** Rebuilds {@code raw_memories.md}; returns false when no selected raw memory has content. */
    public boolean rebuildRawMemories(String memoriesDir, List<MemorySelectionItem> selectedItems) {
        List<String> chunks = new ArrayList<>();
        for (MemorySelectionItem item : selectedItems) {
            String rawMemory = readText(joinRelativePaths(memoriesDir, "raw_memories", item.rolloutId() + ".md"));
            if (rawMemory != null && !rawMemory.isBlank()) {
                chunks.add(stripTrailingWhitespace(rawMemory));
            }
        }
        if (chunks.isEmpty()) {
            return false;
        }
        writeText(joinRelativePaths(memoriesDir, "raw_memories.md"), String.join("\n\n", chunks));
        return true;
    }

    /** Records the phase-two selection so the next run can report what was dropped. */
    public void writePhaseTwoSelection(String memoriesDir, List<MemorySelectionItem> selectedItems) {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", 1);
        root.put("updated_at", Instant.now().toString());
        ArrayNode selected = root.putArray("selected");
        for (MemorySelectionItem item : selectedItems) {
            ObjectNode entry = selected.addObject();
            entry.put("rollout_id", item.rolloutId());
            entry.put("updated_at", item.updatedAt());
            entry.put("rollout_path", item.rolloutPath());
            entry.put("rollout_summary_file", item.rolloutSummaryFile());
            entry.put("terminal_state", item.terminalState());
        }
        try {
            writeText(
                joinRelativePaths(memoriesDir, "phase_two_selection.json"),
                JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n");
        } catch (Exception error) {
            throw new UserError("Failed to serialize phase two selection: " + error.getMessage());
        }
    }

    private List<MemorySelectionItem> readPhaseTwoSelection(String memoriesDir) {
        String raw = readText(joinRelativePaths(memoriesDir, "phase_two_selection.json"));
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            var json = JSON.readTree(raw);
            var selected = json.path("selected");
            if (!selected.isArray()) {
                return List.of();
            }
            List<MemorySelectionItem> items = new ArrayList<>();
            for (var entry : selected) {
                String rolloutId = text(entry, "rollout_id");
                String summaryFile = text(entry, "rollout_summary_file");
                if (rolloutId.isEmpty() || summaryFile.isEmpty()) {
                    continue;
                }
                items.add(new MemorySelectionItem(
                    rolloutId, text(entry, "updated_at"), text(entry, "rollout_path"),
                    summaryFile, text(entry, "terminal_state")));
            }
            return items;
        } catch (Exception error) {
            return List.of();
        }
    }

    private List<MemorySelectionItem> listCurrentSelectionItems(String memoriesDir) {
        String rawMemoriesDir = joinRelativePaths(memoriesDir, "raw_memories");
        List<MemorySelectionItem> items = new ArrayList<>();
        for (SandboxDirectoryEntry entry : listDir(rawMemoriesDir)) {
            if ("dir".equals(entry.type()) || entry.name() == null || !entry.name().endsWith(".md")) {
                continue;
            }
            String rawMemory = readText(joinRelativePaths(rawMemoriesDir, entry.name()));
            if (rawMemory == null) {
                continue;
            }
            MemorySelectionItem item = extractSelectionItem(rawMemory);
            if (item != null) {
                items.add(item);
            }
        }
        items.sort(SandboxMemoryStorage::compareNewestFirst);
        return items;
    }

    /** Newest parseable timestamps first, unknown timestamps last, ties broken by rollout id. */
    static int compareNewestFirst(MemorySelectionItem a, MemorySelectionItem b) {
        Instant aTime = parseTimestamp(a.updatedAt());
        Instant bTime = parseTimestamp(b.updatedAt());
        if (aTime != null && bTime != null) {
            int comparison = bTime.compareTo(aTime);
            if (comparison != 0) {
                return comparison;
            }
        } else if (aTime != null) {
            return -1;
        } else if (bTime != null) {
            return 1;
        }
        return b.rolloutId().compareTo(a.rolloutId());
    }

    private static Instant parseTimestamp(String updatedAt) {
        if (updatedAt == null || updatedAt.isEmpty() || updatedAt.equals("unknown")) {
            return null;
        }
        try {
            return Instant.parse(updatedAt.replace(' ', 'T'));
        } catch (RuntimeException error) {
            return null;
        }
    }

    private static MemorySelectionItem extractSelectionItem(String rawMemory) {
        String rolloutId = metadataValue(rawMemory, "rollout_id");
        String summaryFile = metadataValue(rawMemory, "rollout_summary_file");
        if (rolloutId.isEmpty() || summaryFile.isEmpty()) {
            return null;
        }
        return new MemorySelectionItem(
            rolloutId, metadataValue(rawMemory, "updated_at"), metadataValue(rawMemory, "rollout_path"),
            summaryFile, metadataValue(rawMemory, "terminal_state"));
    }

    private static String metadataValue(String rawMemory, String key) {
        String prefix = key + ":";
        for (String line : rawMemory.split("\n")) {
            if (line.startsWith(prefix)) {
                return line.substring(prefix.length()).strip();
            }
        }
        return "";
    }

    private void ensureDir(String path) {
        String normalized = normalizeRelativePath(path);
        if (normalized.isEmpty()) {
            return;
        }
        ExecCommandArgs args = ExecCommandArgs.builder("mkdir -p -- " + shellQuote(normalized))
            .login(false)
            .runAs(runAs)
            .build();
        SandboxExecResult result = session.execCommand(args);
        Integer exitCode = result.exitCode();
        if (exitCode != null && exitCode != 0) {
            throw new UserError(
                "Failed to create memory directory \"" + normalized + "\": " + result.stderr());
        }
    }

    private void ensureFile(String path) {
        if (readText(path) != null) {
            return;
        }
        writeText(path, "");
    }

    private String sessionIdOrEmpty() {
        if (session instanceof io.agenticbox.sandbox.session.SandboxSessionStateProvider provider) {
            Object id = provider.stateEnvelope().providerState().get("sessionId");
            return id == null ? "" : String.valueOf(id);
        }
        return "";
    }

    /** Same slug rules as {@code normalizeRolloutSlug}: lowercase, non-alphanumerics to dashes. */
    public static String normalizeRolloutSlug(String slug) {
        String normalized = slug == null ? "" : slug.strip().toLowerCase(java.util.Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("(^-+|-+$)", "");
        return normalized.isEmpty() ? "rollout" : normalized;
    }

    private static String formatRawMemory(
        String updatedAt, String rolloutId, String rolloutPath, String rolloutSummaryFile,
        String terminalState, String rawMemory
    ) {
        return String.join("\n",
            "rollout_id: " + rolloutId,
            "updated_at: " + nullToUnknown(updatedAt),
            "rollout_path: " + rolloutPath,
            "rollout_summary_file: " + rolloutSummaryFile,
            "terminal_state: " + nullToUnknown(terminalState),
            "",
            stripTrailingWhitespace(rawMemory == null ? "" : rawMemory),
            "");
    }

    private static String formatRolloutSummary(
        String updatedAt, String rolloutPath, String sessionId, String terminalState, String summary
    ) {
        return String.join("\n",
            "session_id: " + sessionId,
            "updated_at: " + nullToUnknown(updatedAt),
            "rollout_path: " + rolloutPath,
            "terminal_state: " + nullToUnknown(terminalState),
            "",
            stripTrailingWhitespace(summary == null ? "" : summary),
            "");
    }

    private static String nullToUnknown(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }

    private static String stripTrailingWhitespace(String value) {
        return value.replaceAll("\\s+$", "");
    }

    private static String shellQuote(String value) {
        return io.agenticbox.sandbox.shared.ShellQuote.shellQuote(value);
    }

    private static String text(com.fasterxml.jackson.databind.JsonNode node, String field) {
        var value = node.get(field);
        return value == null || value.isNull() ? "" : value.asText("").strip();
    }
}
