package io.agenticbox.events;

import io.agenticbox.items.RunItemBase;

/**
 * A streaming event wrapping a run item. Mirrors {@code RunItemStreamEvent}.
 *
 * @param name the event name the item fired under
 * @param item the item that was created or updated
 */
public record RunItemStreamEvent(RunItemStreamEventName name, RunItemBase item) implements RunStreamEvent {

    @Override
    public String type() {
        return "run_item_stream_event";
    }
}
