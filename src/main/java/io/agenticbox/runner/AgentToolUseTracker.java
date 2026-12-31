package io.agenticbox.runner;

import io.agenticbox.Agent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Remembers which tools each agent used during a run. Mirrors the reference
 * {@code AgentToolUseTracker}: the map is keyed by agent identity, and an empty tool list is only
 * allowed to overwrite a non-empty entry when the caller opts in.
 */
public final class AgentToolUseTracker {

    private final Map<Agent, List<String>> agentToTools = new IdentityHashMap<>();

    /** Records the tool names an agent used this turn, keeping prior non-empty history. */
    public void addToolUse(Agent agent, List<String> toolNames) {
        addToolUse(agent, toolNames, false);
    }

    /**
     * Records the tool names an agent used this turn. With {@code allowEmpty} a caller restoring a
     * checkpoint may record an empty list, which otherwise would be skipped so that a later empty
     * turn cannot erase the evidence that tools were used.
     */
    public void addToolUse(Agent agent, List<String> toolNames, boolean allowEmpty) {
        if (agent == null) {
            return;
        }
        List<String> names = toolNames == null ? List.of() : List.copyOf(toolNames);
        List<String> existing = agentToTools.get(agent);
        if (names.isEmpty() && !allowEmpty) {
            // Skip initial empty writes and avoid overwriting non-empty history.
            if (existing == null || !existing.isEmpty()) {
                return;
            }
        }
        if (!allowEmpty && existing != null && !existing.isEmpty() && names.isEmpty()) {
            return;
        }
        agentToTools.put(agent, names);
    }

    /** Whether the agent already used tools in this run, regardless of which tools they were. */
    public boolean hasUsedTools(Agent agent) {
        return agentToTools.containsKey(agent);
    }

    /** The tool names recorded for an agent, or an empty list when it used none. */
    public List<String> toolsFor(Agent agent) {
        return agentToTools.getOrDefault(agent, List.of());
    }

    /**
     * A name-keyed view of the tracker for serialization. Agent identity keys win when the caller
     * supplies them, exactly as the reference's {@code agentIdentityKeys} option does.
     */
    public Map<String, List<String>> toJson(Map<Agent, String> agentIdentityKeys) {
        Map<String, List<String>> result = new LinkedHashMap<>();
        agentToTools.forEach((agent, names) -> {
            String key = agentIdentityKeys == null ? null : agentIdentityKeys.get(agent);
            result.put(key == null ? agent.name() : key, new ArrayList<>(names));
        });
        return Collections.unmodifiableMap(result);
    }

    /** An empty snapshot of the recorded tool usage. */
    public Map<String, List<String>> toJson() {
        return toJson(null);
    }
}
