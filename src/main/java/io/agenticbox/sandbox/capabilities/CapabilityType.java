package io.agenticbox.sandbox.capabilities;

/** The capability categories a sandbox or platform may or may not support. */
public enum CapabilityType {
    /** POSIX file permission emulation on the host. */
    POSIX_PERMISSIONS,
    /** Process signal delivery (SIGTERM/SIGKILL escalation). */
    SIGNALS,
    /** Interactive pseudo-terminal allocation. */
    PTY,
    /** Running processes as a different OS user. */
    RUN_AS_USER,
    /** Docker container orchestration. */
    DOCKER,
    /** Local host filesystem access. */
    LOCAL_FILESYSTEM,
    /** Built-in shell exec tool. */
    SHELL,
    /** Built-in filesystem tools. */
    FILESYSTEM
}
