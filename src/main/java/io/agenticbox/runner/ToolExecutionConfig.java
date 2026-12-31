package io.agenticbox.runner;

/**
 * Tool execution knobs of a run. Mirrors {@code ToolExecutionConfig} in {@code runner/runConfig.ts}.
 *
 * @param maxFunctionToolConcurrency maximum number of local function tool calls executed
 *     concurrently; null starts every call emitted in a turn (provider-side
 *     {@code parallelToolCalls} is unaffected)
 * @param preApprovalInputGuardrails run function tool input guardrails before emitting a pending
 *     human approval interruption; they still run again immediately before execution
 */
public record ToolExecutionConfig(Integer maxFunctionToolConcurrency, boolean preApprovalInputGuardrails) {

    public static final ToolExecutionConfig DEFAULT = new ToolExecutionConfig(null, false);

    public ToolExecutionConfig {
        if (maxFunctionToolConcurrency != null && maxFunctionToolConcurrency < 1) {
            throw new IllegalArgumentException("maxFunctionToolConcurrency must be positive or null");
        }
    }

    /** Config with a concurrency cap and the default guardrail ordering. */
    public static ToolExecutionConfig withMaxConcurrency(int maxFunctionToolConcurrency) {
        return new ToolExecutionConfig(maxFunctionToolConcurrency, false);
    }

    /** Config that runs input guardrails before requesting approval. */
    public static ToolExecutionConfig preApprovalGuardrails() {
        return new ToolExecutionConfig(null, true);
    }

    public ToolExecutionConfig withPreApprovalInputGuardrails(boolean enabled) {
        return new ToolExecutionConfig(maxFunctionToolConcurrency, enabled);
    }
}
