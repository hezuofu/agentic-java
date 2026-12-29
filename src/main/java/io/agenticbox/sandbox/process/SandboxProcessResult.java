package io.agenticbox.sandbox.process;

/**
 * Result of running a sandbox process. Mirrors {@code SandboxProcessResult} in
 * {@code packages/agentic/src/sandbox/sandboxes/shared/runProcess.ts}.
 *
 * @param status process exit code, or null when the process could not be started
 * @param signal terminating signal; always null on the JVM (Process does not expose signals)
 * @param stdout captured stdout (bounded)
 * @param stderr captured stderr (bounded)
 * @param error start failure message, or null
 * @param timedOut whether the process was terminated by the timeout
 */
public record SandboxProcessResult(
        Integer status,
        String signal,
        String stdout,
        String stderr,
        String error,
        boolean timedOut) {

    public static SandboxProcessResult startFailure(String message) {
        return new SandboxProcessResult(null, null, "", "", message, false);
    }

    public boolean succeeded() {
        return status != null && status == 0 && !timedOut;
    }
}
