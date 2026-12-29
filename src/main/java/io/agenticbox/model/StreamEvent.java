package io.agenticbox.model;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A single event returned by a streaming model call.
 *
 * <p>Mirrors the TypeScript {@code StreamEvent} discriminated union. The {@code type()}
 * values are {@code response_started}, {@code output_text_delta}, {@code response_done}
 * and {@code model}.
 */
public sealed interface StreamEvent {

    /** The discriminated-union type discriminator. */
    String type();

    /** Optional provider-specific data carried by every event. */
    JsonNode providerData();

    /** A new response has started. */
    record ResponseStarted(JsonNode providerData) implements StreamEvent {
        public ResponseStarted {
            providerData = StreamEvent.copy(providerData);
        }

        @Override
        public String type() {
            return "response_started";
        }

        @Override
        public JsonNode providerData() {
            return StreamEvent.copy(providerData);
        }
    }

    /** New output text is available to stream to the user. */
    record OutputTextDelta(String itemId, String delta, JsonNode providerData) implements StreamEvent {
        public OutputTextDelta {
            delta = delta == null ? "" : delta;
            providerData = StreamEvent.copy(providerData);
        }

        @Override
        public String type() {
            return "output_text_delta";
        }

        @Override
        public JsonNode providerData() {
            return StreamEvent.copy(providerData);
        }
    }

    /** The response has completed. */
    record ResponseCompleted(CompletedResponse response, JsonNode providerData) implements StreamEvent {
        public ResponseCompleted {
            providerData = StreamEvent.copy(providerData);
        }

        @Override
        public String type() {
            return "response_done";
        }

        @Override
        public JsonNode providerData() {
            return StreamEvent.copy(providerData);
        }
    }

    /** A raw model event (the {@code model} event). */
    record GenericItem(Object event, JsonNode toolInput, JsonNode providerData) implements StreamEvent {
        public GenericItem {
            toolInput = StreamEvent.copy(toolInput);
            providerData = StreamEvent.copy(providerData);
        }

        @Override
        public String type() {
            return "model";
        }

        @Override
        public JsonNode providerData() {
            return StreamEvent.copy(providerData);
        }
    }

    static JsonNode copy(JsonNode value) {
        return value == null ? null : value.deepCopy();
    }
}
