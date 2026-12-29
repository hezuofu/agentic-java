package io.agenticbox.tools.hosted;

/**
 * Host interface that executes shell commands on behalf of the agent, mirroring
 * {@code Shell} in src/shell.ts. A provider wires a concrete implementation
 * (local process execution, a hosted cloud shell, a Docker sandbox, etc.); this
 * port ships {@link LocalShellRunner} for local execution only.
 */
public interface Shell {
    ShellResult run(ShellAction action);
}
