package io.agenticbox.model;

import java.util.List;
import java.util.Map;

/**
 * Immutable token-usage snapshot with {@code plus} aggregation semantics.
 *
 * <p>A lightweight, self-contained counterpart to the TypeScript {@code Usage}. If the
 * existing {@code io.agenticbox.Model.Usage} record is sufficient for a caller, this type
 * is not required; it exists to give the model package a self-contained usage value.
 */
public record UsageSnapshot(
        long requests,
        long inputTokens,
        long outputTokens,
        long totalTokens,
        List<Map<String, Object>> inputTokensDetails,
        List<Map<String, Object>> outputTokensDetails,
        List<RequestUsageEntry> requestEntries) {

    public static final UsageSnapshot ZERO = new UsageSnapshot(0, 0, 0, 0, List.of(), List.of(), List.of());

    public UsageSnapshot {
        if (requests < 0 || inputTokens < 0 || outputTokens < 0 || totalTokens < 0) {
            throw new IllegalArgumentException("Usage values must be non-negative");
        }
        inputTokensDetails = inputTokensDetails == null ? List.of() : List.copyOf(inputTokensDetails);
        outputTokensDetails = outputTokensDetails == null ? List.of() : List.copyOf(outputTokensDetails);
        requestEntries = requestEntries == null ? List.of() : List.copyOf(requestEntries);
    }

    /** Returns a copy of this snapshot combined with {@code other}. */
    public UsageSnapshot plus(UsageSnapshot other) {
        return new UsageSnapshot(
                Math.addExact(requests, other.requests),
                Math.addExact(inputTokens, other.inputTokens),
                Math.addExact(outputTokens, other.outputTokens),
                Math.addExact(totalTokens, other.totalTokens),
                concat(inputTokensDetails, other.inputTokensDetails),
                concat(outputTokensDetails, other.outputTokensDetails),
                concat(requestEntries, other.requestEntries));
    }

    /** Per-request usage entry used for detailed cost calculations. */
    public record RequestUsageEntry(
            long inputTokens,
            long outputTokens,
            long totalTokens,
            Map<String, Object> inputTokensDetails,
            Map<String, Object> outputTokensDetails,
            String endpoint) {
        public RequestUsageEntry {
            if (inputTokens < 0 || outputTokens < 0 || totalTokens < 0) {
                throw new IllegalArgumentException("Usage values must be non-negative");
            }
        }
    }

    private static <T> List<T> concat(List<T> first, List<T> second) {
        return java.util.stream.Stream.concat(first.stream(), second.stream()).toList();
    }
}
