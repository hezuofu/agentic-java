package io.agenticbox.events;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.model.StreamEvent;

/**
 * A streaming event passed straight through from the model. Mirrors
 * {@code RunRawModelStreamEvent}.
 *
 * @param data the raw model stream event
 * @param source the provider source string; when not supplied it is derived from {@code data}
 */
public record RunRawModelStreamEvent(StreamEvent data, String source) implements RunStreamEvent {

    public RunRawModelStreamEvent {
        source = source == null ? getRawModelEventSource(data) : source;
    }

    /** Builds an event with the source derived from the provider data, as the TypeScript default does. */
    public static RunRawModelStreamEvent of(StreamEvent data) {
        return new RunRawModelStreamEvent(data, getRawModelEventSource(data));
    }

    @Override
    public String type() {
        return "raw_model_stream_event";
    }

    /**
     * The {@code providerData.rawModelEventSource} string of a {@code model}-typed stream event.
     * Mirrors {@code getRawModelEventSource}; returns null for other event types or absent data.
     */
    public static String getRawModelEventSource(StreamEvent data) {
        if (data == null || !"model".equals(data.type())) {
            return null;
        }
        JsonNode providerData = data.providerData();
        if (providerData == null || !providerData.isObject()) {
            return null;
        }
        JsonNode source = providerData.get("rawModelEventSource");
        return source != null && source.isTextual() ? source.asText() : null;
    }
}
