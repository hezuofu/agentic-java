package io.agenticbox.items;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.types.ModelItem;

/**
 * Base class for run items, mirroring {@code RunItemBase} from {@code items.ts}.
 *
 * <p>A run item wraps a protocol {@link ModelItem} together with the run's execution
 * context (the agent that produced/consumed it, plus item-specific metadata). Each concrete
 * subclass carries a fixed {@link #type()} discriminator and a {@link #toJson()} snapshot
 * that mirrors the TypeScript {@code toJSON()} output.
 *
 * <p>The sealed hierarchy corresponds to the TypeScript {@code RunItem} union:
 * {@link RunInputItem}, {@link RunMessageOutputItem}, {@link RunToolCallItem},
 * {@link RunToolSearchCallItem}, {@link RunToolSearchOutputItem}, {@link RunToolCallOutputItem},
 * {@link RunReasoningItem}, {@link RunCompactionItem}, {@link RunHandoffCallItem},
 * {@link RunHandoffOutputItem} and {@link RunToolApprovalItem}.
 *
 * <p>Java ergonomic note: in TypeScript {@code rawItem} and {@code type} are public mutable
 * fields; here they are immutable and exposed via accessors. {@code rawItem} is nullable,
 * exactly as in TypeScript, and {@link #baseJson()} omits it when absent (mirroring
 * {@code JSON.stringify} dropping {@code undefined} properties).
 */
public abstract sealed class RunItemBase
        permits RunInputItem, RunMessageOutputItem, RunToolCallItem, RunToolSearchCallItem,
                RunToolSearchOutputItem, RunToolCallOutputItem, RunReasoningItem,
                RunCompactionItem, RunHandoffCallItem, RunHandoffOutputItem, RunToolApprovalItem {

    private final ModelItem rawItem;

    /**
     * Constructs a run item wrapping the given protocol item (may be {@code null}).
     *
     * <p>Protocol items are immutable records whose {@code providerData} is detached on
     * construction, so no defensive copy is required here.
     */
    protected RunItemBase(ModelItem rawItem) {
        this.rawItem = rawItem;
    }

    /** The discriminated-union run-item type discriminator (e.g. {@code "input_item"}). */
    public abstract String type();

    /** The wrapped protocol item, or {@code null} when the run item carries none. */
    public ModelItem rawItem() {
        return rawItem;
    }

    /**
     * Produces the base {@code {type, rawItem}} JSON shared by every run item. {@code rawItem}
     * is omitted when absent, matching {@code JSON.stringify} semantics for {@code undefined}.
     */
    protected ObjectNode baseJson() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("type", type());
        if (rawItem != null) {
            node.set("rawItem", rawItem.toJson());
        }
        return node;
    }

    /** Serializes this run item to its JSON representation (mirrors {@code toJSON()}). */
    public abstract ObjectNode toJson();
}
