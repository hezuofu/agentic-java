package io.agenticbox.tools.hosted;

/**
 * Discriminated union of hosted tool definitions, mirroring the {@code type}
 * field used by the TypeScript tool types ({@code 'computer'}, {@code 'shell'},
 * {@code 'apply_patch'}).
 */
public sealed interface HostedTool permits ComputerTool, ShellTool, ApplyPatchTool, HostedMcpTool {
    String type();

    String name();
}
