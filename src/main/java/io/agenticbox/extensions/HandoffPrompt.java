package io.agenticbox.extensions;

import java.util.Objects;

public final class HandoffPrompt {
    private HandoffPrompt() {}

    public static final String RECOMMENDED_PROMPT_PREFIX = "# System context" + (char) 10
            + "You are part of a multi-agent system called the Agents SDK, designed to make agent coordination and execution easy. "
            + "Agents uses two primary abstractions: **Agents** and **Handoffs**. An agent encompasses instructions and tools and can hand off a conversation to another agent when appropriate. "
            + "Handoffs are achieved by calling a handoff function, generally named `transfer_to_<agent_name>`. "
            + "Transfers between agents are handled seamlessly in the background; do not mention or draw attention to these transfers in your conversation with the user.";

    public static String promptWithHandoffInstructions(String prompt) {
        return RECOMMENDED_PROMPT_PREFIX + Character.toString(10).repeat(2) + Objects.requireNonNull(prompt);
    }
}
