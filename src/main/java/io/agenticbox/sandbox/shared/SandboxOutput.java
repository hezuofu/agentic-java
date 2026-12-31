package io.agenticbox.sandbox.shared;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Process-output formatting helpers. Mirrors {@code sandbox/shared/output.ts}: token-budgeted
 * truncation that keeps the head and tail of a large output, the {@code Chunk ID / Wall time}
 * response envelope, and wall-time measurement.
 *
 * <p>Byte budgets and token estimates use the TypeScript constants: 4 UTF-8 bytes per token and
 * {@code Math.ceil(bytes / 4)} tokens.</p>
 */
public final class SandboxOutput {

    private static final int APPROX_BYTES_PER_TOKEN = 4;

    private static final Pattern PRESERVED_LEADING_NOTICE = Pattern.compile(
            "^\\[\\.\\.\\.\\d+ characters truncated from process output\\.\\.\\.\\]\\n");

    private SandboxOutput() {}

    /** Result of {@link #truncateOutput}. Mirrors {@code { text, originalTokenCount? }}. */
    public record TruncatedOutput(String text, Integer originalTokenCount) {
    }

    /** Arguments of {@link #formatExecResponse}. Mirrors the {@code formatExecResponse} argument object. */
    public record ExecResponseArgs(
            String output,
            double wallTimeSeconds,
            Integer sessionId,
            Integer exitCode,
            Integer originalTokenCount) {

        public ExecResponseArgs {
            output = output == null ? "" : output;
        }

        /** Response args for a process that already exited. */
        public static ExecResponseArgs exited(String output, double wallTimeSeconds, int exitCode) {
            return new ExecResponseArgs(output, wallTimeSeconds, null, exitCode, null);
        }

        /** Response args for a process still running behind a session id. */
        public static ExecResponseArgs running(String output, double wallTimeSeconds, int sessionId) {
            return new ExecResponseArgs(output, wallTimeSeconds, sessionId, null, null);
        }

        public ExecResponseArgs withOriginalTokenCount(Integer tokens) {
            return new ExecResponseArgs(output, wallTimeSeconds, sessionId, exitCode, tokens);
        }
    }

    /**
     * Truncates process output to a token budget, keeping the start and end of the text and
     * inserting a {@code ...N tokens truncated...} marker in the middle. Mirrors
     * {@code truncateOutput}.
     *
     * @param output raw process output
     * @param maxOutputTokens token budget, or null to keep the output untouched
     */
    public static TruncatedOutput truncateOutput(String output, Integer maxOutputTokens) {
        String text = output == null ? "" : output;
        if (maxOutputTokens == null) {
            return new TruncatedOutput(text, null);
        }
        int maxBytes = Math.max(0, maxOutputTokens) * APPROX_BYTES_PER_TOKEN;
        int outputBytes = byteLength(text);
        if (outputBytes <= maxBytes) {
            return new TruncatedOutput(text, null);
        }

        int originalTokenCount = approximateTokenCountFromBytes(outputBytes);
        int totalLines = countLines(text);
        String fullMarker = formatTruncationMarker(originalTokenCount);
        String lineCountPrefix = "Total output lines: " + totalLines + "\n\n";
        String preservedNotice = preservedLeadingNotice(text);
        String body = preservedNotice.isEmpty() ? text : text.substring(preservedNotice.length());

        if (byteLength(preservedNotice) > maxBytes) {
            preservedNotice = "";
        }
        if (byteLength(lineCountPrefix) + byteLength(preservedNotice) + byteLength(fullMarker) > maxBytes) {
            lineCountPrefix = "";
        }

        int prefixBytes = byteLength(lineCountPrefix) + byteLength(preservedNotice);
        if (prefixBytes + byteLength(fullMarker) > maxBytes) {
            return new TruncatedOutput(
                    lineCountPrefix + preservedNotice + truncateUtf8(fullMarker, maxBytes - prefixBytes),
                    originalTokenCount);
        }

        int bodyBudget = maxBytes - prefixBytes - byteLength(fullMarker);
        ByteBudgetSlice slice = truncateWithByteBudget(body, bodyBudget);
        int retainedBytes = byteLength(preservedNotice) + slice.retainedBytes();
        String marker = formatTruncationMarker(approximateTokenCountFromBytes(outputBytes - retainedBytes));
        return new TruncatedOutput(
                lineCountPrefix + preservedNotice + slice.prefix() + marker + slice.suffix(),
                originalTokenCount);
    }

    /**
     * Renders the sandbox exec response envelope. Mirrors {@code formatExecResponse}: a random
     * six-character chunk id, the wall time to four decimals, then the exit code or running
     * session id, the original token count when truncation happened, and the output itself.
     */
    public static String formatExecResponse(ExecResponseArgs args) {
        List<String> lines = new ArrayList<>();
        lines.add("Chunk ID: " + chunkId());
        lines.add("Wall time: " + String.format(Locale.ROOT, "%.4f", args.wallTimeSeconds()) + " seconds");
        if (args.sessionId() != null) {
            lines.add("Process running with session ID " + args.sessionId());
        } else if (args.exitCode() != null) {
            lines.add("Process exited with code " + args.exitCode());
        }
        if (args.originalTokenCount() != null) {
            lines.add("Original token count: " + args.originalTokenCount());
        }
        lines.add("Output:");
        lines.add(args.output());
        return String.join("\n", lines);
    }

    /** Seconds elapsed since {@code startEpochMillis}. Mirrors {@code elapsedSeconds}. */
    public static double elapsedSeconds(long startEpochMillis) {
        return elapsedSeconds(startEpochMillis, System.currentTimeMillis());
    }

    /** Seconds between two epoch-millisecond instants; lets callers pin the clock in tests. */
    public static double elapsedSeconds(long startEpochMillis, long nowEpochMillis) {
        return (nowEpochMillis - startEpochMillis) / 1000.0;
    }

    /** A six-character chunk id derived from a random UUID, matching the TypeScript shape. */
    public static String chunkId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 6);
    }

    /** {@code prefix/suffix/retainedBytes} of a head-and-tail slice. */
    public record ByteBudgetSlice(String prefix, String suffix, int retainedBytes) {
    }

    /** Splits {@code output} into a head and a tail that together fit {@code maxBytes}. */
    static ByteBudgetSlice truncateWithByteBudget(String output, int maxBytes) {
        int leftBudget = maxBytes / 2;
        int rightBudget = maxBytes - leftBudget;
        byte[] bytes = output.getBytes(StandardCharsets.UTF_8);
        int totalBytes = bytes.length;
        int tailStartTarget = Math.max(0, totalBytes - rightBudget);
        int prefixEnd = 0;
        int suffixStart = totalBytes;
        boolean suffixStarted = false;
        int byteIndex = 0;

        int[] codePoints = output.codePoints().toArray();
        for (int codePoint : codePoints) {
            int characterBytes = byteLength(new String(Character.toChars(codePoint)));
            int characterEnd = byteIndex + characterBytes;
            if (characterEnd <= leftBudget) {
                prefixEnd = characterEnd;
                byteIndex = characterEnd;
                continue;
            }
            if (byteIndex >= tailStartTarget) {
                if (!suffixStarted) {
                    suffixStart = byteIndex;
                    suffixStarted = true;
                }
                byteIndex = characterEnd;
                continue;
            }
            byteIndex = characterEnd;
        }

        if (suffixStart < prefixEnd) {
            suffixStart = prefixEnd;
        }
        String prefix = new String(bytes, 0, prefixEnd, StandardCharsets.UTF_8);
        String suffix = new String(bytes, suffixStart, totalBytes - suffixStart, StandardCharsets.UTF_8);
        return new ByteBudgetSlice(prefix, suffix, prefixEnd + totalBytes - suffixStart);
    }

    /** Marker written into truncated output. Mirrors {@code formatTruncationMarker}. */
    public static String formatTruncationMarker(int tokens) {
        return "..." + tokens + " tokens truncated...";
    }

    /** Keeps whole code points up to {@code maxBytes}. Mirrors {@code truncateUtf8}. */
    public static String truncateUtf8(String output, int maxBytes) {
        StringBuilder builder = new StringBuilder();
        int byteIndex = 0;
        for (int codePoint : output.codePoints().toArray()) {
            String character = new String(Character.toChars(codePoint));
            int characterBytes = byteLength(character);
            if (byteIndex + characterBytes > maxBytes) {
                break;
            }
            byteIndex += characterBytes;
            builder.append(character);
        }
        return builder.toString();
    }

    /** A previously emitted truncation notice kept at the head of re-truncated output. */
    public static String preservedLeadingNotice(String output) {
        if (output == null) {
            return "";
        }
        Matcher matcher = PRESERVED_LEADING_NOTICE.matcher(output);
        return matcher.find() ? matcher.group() : "";
    }

    /** Line count using the TypeScript split semantics ({@code \r\n}, {@code \r} or {@code \n}). */
    public static int countLines(String output) {
        if (output == null || output.isEmpty()) {
            return 0;
        }
        return output.split("\r\n|\r|\n", -1).length;
    }

    /** UTF-8 byte length. Mirrors {@code byteLength}. */
    public static int byteLength(String output) {
        return output == null ? 0 : output.getBytes(StandardCharsets.UTF_8).length;
    }

    /** Token estimate at four bytes per token. Mirrors {@code approximateTokenCountFromBytes}. */
    public static int approximateTokenCountFromBytes(int bytes) {
        if (bytes <= 0) {
            return 0;
        }
        return (int) Math.ceil(bytes / (double) APPROX_BYTES_PER_TOKEN);
    }
}
