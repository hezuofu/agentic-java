package io.agenticbox.tools.hosted;

/**
 * Runtime context passed to {@link Editor} operations, mirroring
 * {@code EditorInvocationContext} in src/editor.ts. The {@code toolCallId} is
 * for correlation only; it does not indicate approval.
 */
public record EditorInvocationContext(RunContext runContext, String toolCallId) {
    public EditorInvocationContext(RunContext runContext) {
        this(runContext, null);
    }
}
