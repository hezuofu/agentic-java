package io.agenticbox.sandbox.manifest;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders a manifest as an indented path tree, mirroring {@code renderManifestDescription} in
 * {@code sandbox/manifest.ts}.
 *
 * <p>Three budgets bound the output, and they interact in a way worth keeping: {@code maxLines}
 * stops before a line is added, while {@code maxChars} is checked per line (a line that would
 * overflow ends the walk rather than being skipped); the truncation notice and the hint are added
 * only if they themselves fit. The reported {@code renderedPaths}/{@code totalPaths} are what the
 * caller uses to decide whether the description was cut short.
 */
public final class ManifestDescription {

    public static final int DEFAULT_MAX_LINES = 120;
    public static final int DEFAULT_MAX_CHARS = 12_000;

    /** Optional budgets; {@code depth} null means unlimited. */
    public record Options(Integer depth, Integer maxLines, Integer maxChars) {
        public static Options defaults() {
            return new Options(null, null, null);
        }

        public Options(Integer depth) {
            this(depth, null, null);
        }
    }

    public record Rendered(String text, int renderedPaths, int totalPaths) {
    }

    private ManifestDescription() {
    }

    public static Rendered render(Manifest manifest) {
        return render(manifest, Options.defaults());
    }

    public static Rendered render(Manifest manifest, Options options) {
        Options resolved = options == null ? Options.defaults() : options;
        Integer maxDepth = resolved.depth();
        int maxLines = resolved.maxLines() == null ? DEFAULT_MAX_LINES : resolved.maxLines();
        int maxChars = resolved.maxChars() == null ? DEFAULT_MAX_CHARS : resolved.maxChars();

        List<String> lines = new ArrayList<>();
        lines.add(manifest.root());
        int renderedChars = manifest.root() == null ? 0 : manifest.root().length();

        List<ManifestEntries.IterEntry> entries = ManifestEntries.iterEntries(manifest);
        int renderedPaths = 0;

        for (ManifestEntries.IterEntry entry : entries) {
            if (maxDepth != null && entry.depth() > maxDepth) {
                continue;
            }
            if (lines.size() >= maxLines) {
                break;
            }
            String indent = entry.depth() <= 1 ? "" : "  ".repeat(entry.depth() - 1);
            String logicalPath = entry.logicalPath();
            int slash = logicalPath.lastIndexOf('/');
            String name = slash >= 0 ? logicalPath.substring(slash + 1) : logicalPath;
            String label = "dir".equals(entry.entry().type()) ? name + "/" : name;
            String description = entry.entry().description() == null
                || entry.entry().description().isEmpty()
                ? ""
                : " - " + entry.entry().description();
            String line = indent + label + " # " + entry.absolutePath() + description;
            if (!lineFits(lines, line, maxChars, renderedChars)) {
                break;
            }
            lines.add(line);
            renderedChars += lineCharCost(lines, line);
            renderedPaths += 1;
        }

        int totalPaths = 0;
        for (ManifestEntries.IterEntry entry : entries) {
            if (maxDepth == null || entry.depth() <= maxDepth) {
                totalPaths++;
            }
        }

        if (renderedPaths < totalPaths) {
            renderedChars = appendLineIfFits(lines,
                "... (truncated " + (totalPaths - renderedPaths) + " additional paths)",
                maxChars, renderedChars);
            renderedChars = appendLineIfFits(lines,
                "Hint: increase depth, maxLines, or maxChars to see more of the manifest layout.",
                maxChars, renderedChars);
        }

        return new Rendered(String.join("\n", lines), renderedPaths, totalPaths);
    }

    private static int appendLineIfFits(List<String> lines, String line, int maxChars,
                                        int currentChars) {
        if (!lineFits(lines, line, maxChars, currentChars)) {
            return currentChars;
        }
        lines.add(line);
        return currentChars + lineCharCost(lines, line);
    }

    private static boolean lineFits(List<String> lines, String line, int maxChars,
                                    int currentChars) {
        return currentChars + lineCharCost(lines, line) <= maxChars;
    }

    /** A line costs one separator character when it is not the first line. */
    private static int lineCharCost(List<String> lines, String line) {
        return (lines.isEmpty() ? 0 : 1) + line.length();
    }
}
