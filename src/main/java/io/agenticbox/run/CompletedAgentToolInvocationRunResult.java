package io.agenticbox.run;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import java.util.List;
import java.util.Objects;

/**
 * The result of an {@code AgentTool} invocation: a completed nested run plus the
 * tool-call identity that triggered it, mirroring
 * {@code CompletedAgentToolInvocationRunResult} in src/agent.ts.
 *
 * <p>TypeScript models it as {@code RunResult & { agentToolInvocation }}; the JVM
 * has no record inheritance, so this wrapper exposes the completed result's
 * fields directly.
 *
 * @param result             the nested run result (must be completed, not paused)
 * @param agentToolInvocation the tool call that started the nested run
 */
public record CompletedAgentToolInvocationRunResult(Runner.Completed result,
                                                    AgentToolInvocation agentToolInvocation) {
    public CompletedAgentToolInvocationRunResult {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(agentToolInvocation, "agentToolInvocation");
    }

    public String runId() {
        return result.runId();
    }

    public String lastAgent() {
        return result.lastAgent();
    }

    public JsonNode finalOutput() {
        return result.finalOutput();
    }

    public List<Model.Item> newItems() {
        return result.newItems();
    }

    public Model.Usage usage() {
        return result.usage();
    }
}
