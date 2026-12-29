package io.agenticbox.tools.hosted;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A local {@link Shell} implementation that runs commands through the host's
 * default shell ({@code cmd.exe} on Windows, {@code /bin/sh} on Unix), with
 * per-command timeout and output-length enforcement.
 *
 * <p>PTY/Docker/cloud execution is intentionally unsupported and fails
 * explicitly: commands run over plain pipes (no TTY), and hosted environments
 * must be handled by a provider-backed {@link Shell} implementation — see
 * {@link UnsupportedHostedFeatureException}.
 */
public final class LocalShellRunner implements Shell {
    private final Path workDir;
    private final long defaultTimeoutMs;

    public LocalShellRunner() {
        this(null, 0);
    }

    public LocalShellRunner(Path workDir) {
        this(workDir, 0);
    }

    public LocalShellRunner(Path workDir, long defaultTimeoutMs) {
        this.workDir = workDir == null ? null : workDir.toAbsolutePath().normalize();
        this.defaultTimeoutMs = Math.max(0, defaultTimeoutMs);
    }

    @Override
    public ShellResult run(ShellAction action) {
        if (action.commands().isEmpty()) {
            return new ShellResult(List.of(), action.maxOutputLength(), null);
        }
        List<ShellOutputResult> outputs = new ArrayList<>(action.commands().size());
        for (String command : action.commands()) {
            outputs.add(runCommand(command, action.timeoutMs(), action.maxOutputLength()));
        }
        return new ShellResult(outputs, action.maxOutputLength(), null);
    }

    private ShellOutputResult runCommand(String command, Integer timeoutMs, Integer maxOutputLength) {
        long timeout = timeoutMs != null ? timeoutMs : defaultTimeoutMs;
        Process process = null;
        try {
            process = startProcess(command);
            final Process captured = process;
            if (timeout > 0 && !process.waitFor(timeout, TimeUnit.MILLISECONDS)) {
                process.destroy();
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
                return new ShellOutputResult("", "", new ShellCallOutcome.Timeout());
            }

            StringBuilder stderr = new StringBuilder();
            Thread stderrThread = new Thread(() -> {
                try (InputStream err = captured.getErrorStream()) {
                    stderr.append(readFully(err));
                } catch (IOException ignored) {
                    // best-effort read
                }
            });
            stderrThread.start();

            String stdout;
            try (InputStream in = process.getInputStream()) {
                stdout = readFully(in);
            }
            stderrThread.join();

            int exitCode = process.exitValue();
            return new ShellOutputResult(truncate(stdout, maxOutputLength),
                    truncate(stderr.toString(), maxOutputLength),
                    new ShellCallOutcome.Exit(exitCode));
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ShellOutputResult("", "Failed to execute command: " + e.getMessage(),
                    new ShellCallOutcome.Exit(1));
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private Process startProcess(String command) throws IOException {
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd.exe", "/d", "/s", "/c", command)
                : new ProcessBuilder("/bin/sh", "-c", command);
        builder.redirectErrorStream(false);
        if (workDir != null) {
            builder.directory(workDir.toFile());
        }
        return builder.start();
    }

    private static String readFully(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] data = new byte[8192];
        int n;
        while ((n = stream.read(data)) != -1) {
            buffer.write(data, 0, n);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static String truncate(String value, Integer maxOutputLength) {
        if (maxOutputLength == null || value == null || value.length() <= maxOutputLength) {
            return value;
        }
        return value.substring(0, maxOutputLength);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
