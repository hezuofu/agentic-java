package io.agenticbox.mcp;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * Per-call options for {@link MCPServer#callTool(String, java.util.Map, java.util.Map)}, mirroring
 * {@code MCPCallToolOptions} in {@code src/mcp.ts}.
 *
 * <p>The TypeScript shape carries an {@code AbortSignal}. The JVM has no shared cancellation
 * primitive, so the port takes a {@link BooleanSupplier} polled before the request is issued and
 * again before its result is returned; a {@code true} answer raises
 * {@link MCPCallToolOptions.MCPCallAbortedException}.</p>
 */
public record MCPCallToolOptions(BooleanSupplier aborted) {

    /** Options that never abort. */
    public static final MCPCallToolOptions NONE = new MCPCallToolOptions(() -> false);

    public MCPCallToolOptions {
        if (aborted == null) {
            aborted = () -> false;
        }
    }

    /** Options backed by {@code aborted}. */
    public static MCPCallToolOptions of(BooleanSupplier aborted) {
        return new MCPCallToolOptions(aborted);
    }

    /** Whether the caller has cancelled this call. */
    public boolean isAborted() {
        return aborted.getAsBoolean();
    }

    /** Throws when the call has been cancelled. */
    public void throwIfAborted() {
        if (isAborted()) {
            throw new MCPCallAbortedException();
        }
    }

    /** Signals a cancelled MCP tool call; the TypeScript equivalent is the {@code AbortError}. */
    public static final class MCPCallAbortedException extends MCPServerException {
        public MCPCallAbortedException() {
            super("The MCP tool call was aborted.");
        }
    }

    /** Returns these options with an extra cancellation source OR-ed onto the current one. */
    public MCPCallToolOptions orElse(BooleanSupplier other) {
        Objects.requireNonNull(other, "other");
        BooleanSupplier current = aborted;
        return new MCPCallToolOptions(() -> current.getAsBoolean() || other.getAsBoolean());
    }
}
