package io.agenticbox.types;

/**
 * Base shape shared by every protocol item, adding an optional identifier.
 *
 * <p>Mirrors the TypeScript {@code ItemBase} schema from {@code types/protocol.ts}.
 */
public interface ItemBase extends SharedBase {

    /**
     * An ID to identify the item. Optional by default; model providers that absolutely require
     * this field validate it at the model layer.
     */
    String id();
}
