package io.agenticbox.memory;

import io.agenticbox.Model;
import java.util.List;

/**
 * A function that combines session history with new input items before the model
 * call, mirroring {@code SessionInputCallback} in
 * {@code packages/agentic/src/memory/session.ts}.
 */
@FunctionalInterface
public interface SessionInputCallback {
    List<Model.Item> apply(List<Model.Item> historyItems, List<Model.Item> newItems);
}
