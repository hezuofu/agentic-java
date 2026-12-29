package io.agenticbox.sandbox.capabilities;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Known model context windows used by dynamic compaction. Mirrors {@code CompactionModelInfo}. */
public final class CompactionModelInfo {
    private static final Pattern PINNED_DATE = Pattern.compile("-\\d{4}-\\d{2}-\\d{2}$");

    private static final Set<String> WINDOW_1M = Set.copyOf(new LinkedHashSet<>(List.of(
            "gpt-6-astra", "gpt-6-sol", "gpt-6-luna", "gpt-6.1-sol", "gpt-5.6", "gpt-5.6-sol",
            "gpt-5.6-terra", "gpt-5.6-luna", "gpt-5.4", "gpt-5.4-2026-03-05", "gpt-5.4-pro",
            "gpt-5.4-pro-2026-03-05", "gpt-4.1", "gpt-4.1-2025-04-14", "gpt-4.1-mini",
            "gpt-4.1-mini-2025-04-14", "gpt-4.1-nano", "gpt-4.1-nano-2025-04-14")));

    private static final Set<String> WINDOW_400K = Set.copyOf(new LinkedHashSet<>(List.of(
            "gpt-5", "gpt-5-codex", "gpt-5-mini", "gpt-5-nano", "gpt-5-pro", "gpt-5.1",
            "gpt-5.1-codex", "gpt-5.1-codex-max", "gpt-5.1-codex-mini", "gpt-5.2",
            "gpt-5.2-codex", "gpt-5.2-codex-cyber", "gpt-5.2-pro", "gpt-5.3-codex",
            "gpt-5.3-codex-spark", "gpt-5.4-mini", "gpt-5.4-nano")));

    private static final Set<String> WINDOW_200K = Set.copyOf(new LinkedHashSet<>(List.of(
            "codex-mini-latest", "o1", "o1-2024-12-17", "o1-pro", "o3", "o3-2025-04-16",
            "o3-mini", "o3-pro", "o3-deep-research", "o4-mini", "o4-mini-2025-04-16",
            "o4-mini-deep-research")));

    private static final Set<String> WINDOW_128K = Set.copyOf(new LinkedHashSet<>(List.of(
            "gpt-4o", "gpt-4o-2024-08-06", "gpt-4o-mini", "gpt-4o-mini-2024-07-18",
            "gpt-5-chat-latest", "gpt-5.1-chat-latest", "gpt-5.2-chat-latest",
            "gpt-5.3-chat-latest")));

    private final int contextWindow;

    public CompactionModelInfo(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    public int contextWindow() {
        return contextWindow;
    }

    /** Returns the known context window for a model name, or {@code null} when unknown. */
    public static CompactionModelInfo forModel(String model) {
        for (String candidate : candidates(model)) {
            if (WINDOW_1M.contains(candidate)) return new CompactionModelInfo(1_047_576);
            if (WINDOW_400K.contains(candidate)) return new CompactionModelInfo(400_000);
            if (WINDOW_200K.contains(candidate)) return new CompactionModelInfo(200_000);
            if (WINDOW_128K.contains(candidate)) return new CompactionModelInfo(128_000);
        }
        return null;
    }

    private static List<String> candidates(String model) {
        String trimmed = model.trim();
        if (trimmed.isEmpty()) return List.of();
        int slash = trimmed.lastIndexOf('/');
        String withoutProvider = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        String normalized = withoutProvider.toLowerCase(Locale.ROOT);
        String withoutDate = PINNED_DATE.matcher(normalized).replaceFirst("");
        var unique = new LinkedHashSet<String>();
        unique.add(normalized);
        unique.add(withoutDate);
        return List.copyOf(unique);
    }
}
