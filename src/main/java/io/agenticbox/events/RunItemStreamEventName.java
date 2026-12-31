package io.agenticbox.events;

/** The names a {@link RunItemStreamEvent} can fire under. Mirrors {@code RunItemStreamEventName}. */
public enum RunItemStreamEventName {
    MESSAGE_OUTPUT_CREATED("message_output_created"),
    HANDOFF_REQUESTED("handoff_requested"),
    HANDOFF_OCCURRED("handoff_occurred"),
    TOOL_SEARCH_CALLED("tool_search_called"),
    TOOL_SEARCH_OUTPUT_CREATED("tool_search_output_created"),
    TOOL_CALLED("tool_called"),
    TOOL_OUTPUT("tool_output"),
    REASONING_ITEM_CREATED("reasoning_item_created"),
    COMPACTION_ITEM_CREATED("compaction_item_created"),
    TOOL_APPROVAL_REQUESTED("tool_approval_requested");

    private final String wireValue;

    RunItemStreamEventName(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    public static RunItemStreamEventName fromWire(String value) {
        for (RunItemStreamEventName name : values()) {
            if (name.wireValue.equals(value)) {
                return name;
            }
        }
        throw new IllegalArgumentException("Unknown run item stream event name: " + value);
    }

    @Override
    public String toString() {
        return wireValue;
    }
}
