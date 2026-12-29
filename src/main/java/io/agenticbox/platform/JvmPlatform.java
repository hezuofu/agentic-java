package io.agenticbox.platform;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class JvmPlatform implements Platform {
    private static final long DOCKER_PROBE_TIMEOUT_SECONDS = 2;
    private final boolean windows;
    private final Path workingDirectory;
    private final Path temporaryDirectory;
    private volatile PlatformCapabilities capabilities;

    private JvmPlatform() {
        windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        workingDirectory = Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        temporaryDirectory = Path.of(System.getProperty("java.io.tmpdir", ".")).toAbsolutePath().normalize();
    }

    public static JvmPlatform create() {
        return new JvmPlatform();
    }

    @Override public String name() { return "jvm"; }

    @Override
    public PlatformCapabilities capabilities() {
        PlatformCapabilities result = capabilities;
        if (result == null) {
            synchronized (this) {
                result = capabilities;
                if (result == null) {
                    boolean posix = !windows;
                    result = new PlatformCapabilities(posix, posix, false, posix, dockerAvailable());
                    capabilities = result;
                }
            }
        }
        return result;
    }

    @Override public String getenv(String name) { return System.getenv(name); }
    @Override public Path workingDirectory() { return workingDirectory; }
    @Override public Path temporaryDirectory() { return temporaryDirectory; }
    @Override public boolean isWindows() { return windows; }

    private static boolean dockerAvailable() {
        Process process = null;
        try {
            process = new ProcessBuilder("docker", "--version")
                .redirectErrorStream(true)
                .start();
            boolean finished = process.waitFor(DOCKER_PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            // Drain the small version output before returning.
            process.getInputStream().readAllBytes();
            return process.exitValue() == 0;
        } catch (IOException | InterruptedException ex) {
            if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return false;
        }
    }
}
