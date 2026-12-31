package io.agenticbox.sandbox.process;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A launched process whose lifetime outlives the call that started it. Mirrors the reference's
 * "unified exec session": when a command is still running at the yield deadline the caller keeps a
 * handle and polls or types into it later instead of killing it.
 *
 * <p>Unlike {@link RunProcess#run}, this handle leaves stdin open so {@link #write} can reach the
 * child, and its output buffers keep filling after the initial yield.</p>
 */
public final class SandboxProcessHandle {

    private final Process process;
    private final RunProcess.BoundedOutput stdout;
    private final RunProcess.BoundedOutput stderr;
    private final OutputStream stdin;
    private final Thread stdoutReader;
    private final Thread stderrReader;

    SandboxProcessHandle(Process process, RunProcess.BoundedOutput stdout,
                         RunProcess.BoundedOutput stderr, Thread stdoutReader, Thread stderrReader) {
        this.process = process;
        this.stdout = stdout;
        this.stderr = stderr;
        this.stdin = process.getOutputStream();
        this.stdoutReader = stdoutReader;
        this.stderrReader = stderrReader;
    }

    /** True while the child has not exited. */
    public boolean alive() {
        return process.isAlive();
    }

    /** Exit code, or null while the child is still running. */
    public Integer exitCode() {
        return process.isAlive() ? null : process.exitValue();
    }

    /**
     * Waits up to {@code millis} for the child to exit without killing it.
     *
     * @return true when the process has exited
     */
    public boolean awaitExit(long millis) {
        try {
            if (process.waitFor(Math.max(0L, millis), TimeUnit.MILLISECONDS)) {
                joinQuietly(stdoutReader);
                joinQuietly(stderrReader);
                return true;
            }
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Writes characters to the child's stdin. */
    public void write(String chars) {
        try {
            stdin.write(chars.getBytes(StandardCharsets.UTF_8));
            stdin.flush();
        } catch (IOException ex) {
            throw new IllegalStateException("Process stdin is no longer writable: " + ex.getMessage(), ex);
        }
    }

    /** Everything captured on stdout so far. */
    public String stdout() {
        return stdout.text();
    }

    /** Everything captured on stderr so far. */
    public String stderr() {
        return stderr.text();
    }

    /** Drains both streams and returns them in the reference's shape. */
    public String drainOutput() {
        String out = stdout.drain();
        String err = stderr.drain();
        if (out.isEmpty()) {
            return err;
        }
        if (err.isEmpty()) {
            return out;
        }
        return out + "\n" + err;
    }

    /** Combined output in the reference's shape: stdout first, stderr appended when present. */
    public String combinedOutput() {
        String out = stdout();
        String err = stderr();
        if (out.isEmpty()) {
            return err;
        }
        if (err.isEmpty()) {
            return out;
        }
        return out + "\n" + err;
    }

    /**
     * Sends an interrupt to the child, mirroring the reference's {@code SIGINT} on a non-tty
     * session.
     *
     * <p>Java cannot raise signals portably, so on a POSIX host this asks the host {@code kill}
     * for {@code -INT}; on Windows and when that attempt fails it falls back to
     * {@link Process#destroy()} (a terminate request), which is a weaker interrupt. The docs say
     * so instead of pretending the two are the same.</p>
     */
    public void interrupt() {
        long pid = process.pid();
        boolean windows = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT)
                .contains("win");
        if (!windows) {
            try {
                Process kill = new ProcessBuilder("kill", "-INT", Long.toString(pid))
                        .redirectErrorStream(true)
                        .start();
                kill.getInputStream().readAllBytes();
                if (kill.waitFor() == 0) {
                    return;
                }
            } catch (IOException | InterruptedException ignored) {
                if (ignored instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        process.destroy();
    }

    /** Forcibly ends the child without going through an interrupt. */
    public void destroy() {
        process.destroy();
    }

    /** Starts a handle over an already-launched process. */
    public static SandboxProcessHandle of(Process process, long maxOutputBytes) {
        RunProcess.BoundedOutput out = new RunProcess.BoundedOutput(maxOutputBytes);
        RunProcess.BoundedOutput err = new RunProcess.BoundedOutput(maxOutputBytes);
        Thread outReader = RunProcess.drainAsync(process.getInputStream(), out);
        Thread errReader = RunProcess.drainAsync(process.getErrorStream(), err);
        return new SandboxProcessHandle(process, out, err, outReader, errReader);
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join(2_000L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Launch options shared with {@link RunProcess}. */
    public static SandboxProcessHandle start(String command, List<String> args,
                                             RunSandboxProcessOptions options) {
        RunSandboxProcessOptions opts = options == null
                ? RunSandboxProcessOptions.builder().build()
                : options;
        long maxOutputBytes = opts.maxOutputBytes() == null
                ? RunProcess.DEFAULT_MAX_OUTPUT_BYTES
                : opts.maxOutputBytes();
        ProcessBuilder builder = new ProcessBuilder(command);
        if (args != null) {
            builder.command().addAll(args);
        }
        if (opts.cwd() != null) {
            builder.directory(opts.cwd().toFile());
        }
        if (opts.env() != null) {
            builder.environment().clear();
            builder.environment().putAll(opts.env());
        }
        builder.redirectErrorStream(false);
        try {
            return of(builder.start(), maxOutputBytes);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start process: " + ex.getMessage(), ex);
        }
    }
}
