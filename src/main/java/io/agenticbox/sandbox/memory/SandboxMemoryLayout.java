package io.agenticbox.sandbox.memory;

import java.util.Arrays;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Where a memory capability keeps its files inside the sandbox. Mirrors the normalized
 * {@code Memory.layout} in {@code capabilities/memory.ts}: paths are relative, {@code .} and empty
 * segments are dropped, so {@code "a//b/./c"} and {@code "a/b/c"} are the same layout.
 */
public record SandboxMemoryLayout(String memoriesDir, String sessionsDir, String summaryFile) {

    public SandboxMemoryLayout {
        memoriesDir = normalize(memoriesDir);
        sessionsDir = normalize(sessionsDir);
        summaryFile = normalize(summaryFile);
    }

    public static SandboxMemoryLayout of(String memoriesDir, String sessionsDir, String summaryFile) {
        return new SandboxMemoryLayout(memoriesDir, sessionsDir, summaryFile);
    }

    /** Identity of the layout; two capabilities only share memory when all three paths match. */
    public String key() {
        return memoriesDir + '\0' + sessionsDir + '\0' + summaryFile;
    }

    public String rolloutTranscriptPath(String rolloutId) {
        return join(sessionsDir, rolloutId + ".jsonl");
    }

    public String rawMemoryPath(String rolloutId) {
        return join(memoriesDir, "raw_memories/" + rolloutId + ".md");
    }

    public String rolloutSummaryPath(String rolloutId, String slug) {
        return join(memoriesDir, "rollout_summaries/" + rolloutId + "_" + slug + ".md");
    }

    static String join(String left, String right) {
        if (left == null || left.isEmpty()) {
            return normalize(right);
        }
        return normalize(left + "/" + right);
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return Arrays.stream(value.split("/"))
            .filter(part -> !part.isEmpty() && !part.equals("."))
            .collect(Collectors.joining("/"));
    }

    public static SandboxMemoryLayout requireComplete(SandboxMemoryLayout layout) {
        Objects.requireNonNull(layout, "memory layout");
        if (layout.memoriesDir().isEmpty() || layout.sessionsDir().isEmpty()) {
            throw new IllegalArgumentException("memory layout requires memoriesDir and sessionsDir");
        }
        return layout;
    }
}
