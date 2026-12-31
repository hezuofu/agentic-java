package io.agenticbox.sandbox.process;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs an external command with a hard timeout, bounded stdout/stderr capture on
 * separate streams, and a graceful-then-force kill escalation. Mirrors
 * {@code runSandboxProcess} in runProcess.ts. stdin is closed immediately.
 */
public final class RunProcess {
    public static final long DEFAULT_MAX_OUTPUT_BYTES = 1024 * 1024;
    public static final long FORCE_KILL_DELAY_MS = 5_000;

    private RunProcess() {}

    public static SandboxProcessResult run(String command, List<String> args, RunSandboxProcessOptions options) {
        RunSandboxProcessOptions opts = options == null ? RunSandboxProcessOptions.builder().build() : options;
        long maxOutputBytes = opts.maxOutputBytes() == null ? DEFAULT_MAX_OUTPUT_BYTES : opts.maxOutputBytes();
        Long timeoutMs = opts.timeoutMs();

        ProcessBuilder pb = new ProcessBuilder(command);
        if (args != null) {
            pb.command().addAll(args);
        }
        if (opts.cwd() != null) {
            pb.directory(opts.cwd().toFile());
        }
        if (opts.env() != null) {
            pb.environment().clear();
            pb.environment().putAll(opts.env());
        }
        // Separate streams: do not merge stderr into stdout.
        pb.redirectErrorStream(false);

        Process process;
        try {
            process = pb.start();
            process.getOutputStream().close();
        } catch (IOException ex) {
            return SandboxProcessResult.startFailure(String.valueOf(ex.getMessage()));
        }

        BoundedOutput stdout = new BoundedOutput(maxOutputBytes);
        BoundedOutput stderr = new BoundedOutput(maxOutputBytes);
        Thread stdoutReader = drainAsync(process.getInputStream(), stdout);
        Thread stderrReader = drainAsync(process.getErrorStream(), stderr);

        boolean timedOut = false;
        int exitCode;
        try {
            if (timeoutMs != null && timeoutMs >= 0) {
                if (process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                    exitCode = process.exitValue();
                } else {
                    timedOut = true;
                    process.destroy(); // SIGTERM on POSIX
                    if (!process.waitFor(FORCE_KILL_DELAY_MS, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly(); // SIGKILL on POSIX
                        process.waitFor();
                    }
                    exitCode = process.exitValue();
                }
            } else {
                exitCode = process.waitFor();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            joinQuietly(stdoutReader);
            joinQuietly(stderrReader);
            return new SandboxProcessResult(null, null, stdout.text(), stderr.text(), "process interrupted", true);
        }

        joinQuietly(stdoutReader);
        joinQuietly(stderrReader);
        return new SandboxProcessResult(exitCode, null, stdout.text(), stderr.text(), null, timedOut);
    }

    /**
     * Formats a failure message for a result. Mirrors {@code formatSandboxProcessError}.
     */
    public static String formatSandboxProcessError(SandboxProcessResult result) {
        if (result.timedOut()) {
            return "process timed out";
        }
        if (result.error() != null && !result.error().isEmpty()) {
            return result.error();
        }
        if (result.stderr() != null && !result.stderr().isEmpty()) {
            return result.stderr();
        }
        if (result.stdout() != null && !result.stdout().isEmpty()) {
            return result.stdout();
        }
        return "process failed";
    }

    static Thread drainAsync(InputStream in, BoundedOutput out) {
        Thread thread = new Thread(() -> {
            byte[] buffer = new byte[8192];
            int read;
            try {
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                }
            } catch (IOException ignored) {
                // The process exit/error owns failures.
            }
        }, "sandbox-stream-drain");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    /** Byte-bounded output buffer; excess bytes are discarded (mirrors TS capture). */
    static final class BoundedOutput {
        private final long limit;
        private final java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        private long bytes = 0;

        BoundedOutput(long limit) {
            this.limit = limit <= 0 ? 0 : limit;
        }

        synchronized void write(byte[] data, int offset, int length) {
            long remaining = limit - bytes;
            if (remaining <= 0) {
                return;
            }
            int toWrite = (int) Math.min(length, remaining);
            buffer.write(data, offset, toWrite);
            bytes += toWrite;
        }

        synchronized String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }

        /** Returns everything captured so far and empties the buffer. */
        synchronized String drain() {
            String out = buffer.toString(StandardCharsets.UTF_8);
            buffer.reset();
            bytes = 0;
            return out;
        }
    }
}
