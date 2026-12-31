package io.agenticbox.sandbox.docker;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs the {@code docker} CLI with binary-safe stdout capture, optional stdin, a hard timeout and
 * separate stderr. Mirrors the {@code runSandboxProcess} usage in {@code sandboxes/docker.ts} while
 * keeping file payloads byte-exact.
 */
final class DockerCli {

    record Result(int exitCode, byte[] stdout, String stderr, boolean timedOut, String error) {

        boolean succeeded() {
            return error == null && !timedOut && exitCode == 0;
        }

        String failureMessage() {
            if (error != null) return error;
            if (timedOut) return "docker command timed out";
            String detail = stderr == null ? "" : stderr.strip();
            return detail.isEmpty() ? "docker command failed with exit code " + exitCode : detail;
        }
    }

    private static final long FORCE_KILL_DELAY_MS = 5_000;

    private DockerCli() {}

    static Result run(List<String> args, byte[] stdin, long timeoutMs) {
        ProcessBuilder builder = new ProcessBuilder("docker");
        for (String arg : args) {
            builder.command().add(File.separatorChar == '\\' ? windowsArgument(arg) : arg);
        }
        builder.redirectErrorStream(false);

        Process process;
        try {
            process = builder.start();
        } catch (IOException failure) {
            return new Result(-1, new byte[0], "", false, "docker CLI is not available: " + failure.getMessage());
        }

        Thread writer = stdin == null ? null : writeAsync(process.getOutputStream(), stdin);
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        Thread stdoutReader = drainAsync(process.getInputStream(), stdout);
        Thread stderrReader = drainAsync(process.getErrorStream(), stderr);

        boolean timedOut = false;
        int exitCode;
        try {
            if (timeoutMs > 0) {
                if (process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                    exitCode = process.exitValue();
                } else {
                    timedOut = true;
                    process.destroy();
                    if (!process.waitFor(FORCE_KILL_DELAY_MS, TimeUnit.MILLISECONDS)) {
                        process.destroyForcibly();
                        process.waitFor();
                    }
                    exitCode = process.exitValue();
                }
            } else {
                exitCode = process.waitFor();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            joinQuietly(stdoutReader);
            joinQuietly(stderrReader);
            if (writer != null) joinQuietly(writer);
            return new Result(-1, stdout.toByteArray(), stderr.toString(java.nio.charset.StandardCharsets.UTF_8),
                    false, "docker command interrupted");
        } finally {
            if (stdin != null) {
                try {
                    process.getOutputStream().close();
                } catch (IOException ignored) {
                    // stream already closed by the writer thread
                }
            }
        }

        joinQuietly(stdoutReader);
        joinQuietly(stderrReader);
        if (writer != null) joinQuietly(writer);
        return new Result(exitCode, stdout.toByteArray(),
                stderr.toString(java.nio.charset.StandardCharsets.UTF_8), timedOut, null);
    }

    private static String windowsArgument(String arg) {
        if (!arg.isEmpty() && arg.indexOf('"') < 0 && arg.indexOf(' ') < 0 && arg.indexOf('\t') < 0) {
            return arg;
        }
        // Prequote the Windows argv entry so literal quotes reach Docker instead of splitting it.
        var quoted = new StringBuilder().append('"');
        int backslashes = 0;
        for (int i = 0; i < arg.length(); i++) {
            char ch = arg.charAt(i);
            if (ch == '\\') {
                backslashes++;
                continue;
            }
            quoted.append("\\".repeat(ch == '"' ? 2 * backslashes + 1 : backslashes)).append(ch);
            backslashes = 0;
        }
        return quoted.append("\\".repeat(2 * backslashes)).append('"').toString();
    }

    private static Thread writeAsync(OutputStream stream, byte[] payload) {
        Thread thread = new Thread(() -> {
            try (stream) {
                stream.write(payload);
                stream.flush();
            } catch (IOException ignored) {
                // the child may exit before consuming stdin
            }
        }, "agentic-docker-stdin");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static Thread drainAsync(InputStream stream, ByteArrayOutputStream sink) {
        Thread thread = new Thread(() -> {
            try (stream) {
                stream.transferTo(sink);
            } catch (IOException ignored) {
                // best-effort capture; the process result still carries the exit code
            }
        }, "agentic-docker-io");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join(5_000);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
