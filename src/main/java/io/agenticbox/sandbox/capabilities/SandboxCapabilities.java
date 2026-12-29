package io.agenticbox.sandbox.capabilities;

import io.agenticbox.platform.Platform;
import io.agenticbox.platform.PlatformCapabilities;
import java.util.Locale;

/**
 * Resolved sandbox capability flags for the current host. Mirrors the
 * combination of {@code PlatformCapabilities} and the TypeScript capability
 * checks. PTY is never claimed on a plain JVM; Docker is probed by running
 * {@code docker --version} with a short timeout.
 */
public record SandboxCapabilities(
        boolean posixPermissions,
        boolean signals,
        boolean pty,
        boolean runAsUser,
        boolean docker,
        boolean localFilesystem) {

    public boolean supports(CapabilityType type) {
        return switch (type) {
            case POSIX_PERMISSIONS -> posixPermissions;
            case SIGNALS -> signals;
            case PTY -> pty;
            case RUN_AS_USER -> runAsUser;
            case DOCKER -> docker;
            case LOCAL_FILESYSTEM -> localFilesystem;
            case SHELL, FILESYSTEM -> true; // built-in tools run on the host
        };
    }

    public static SandboxCapabilities probe() {
        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT).contains("win");
        boolean posix = !windows;
        return new SandboxCapabilities(
                posix,
                posix,
                false, // JVM has no built-in PTY allocation
                posix,
                dockerAvailable(),
                true);
    }

    /** Adapts the existing Platform SPI capabilities into sandbox capabilities. */
    public static SandboxCapabilities fromPlatform(Platform platform) {
        PlatformCapabilities capabilities = platform.capabilities();
        return new SandboxCapabilities(
                capabilities.posixPermissions(),
                capabilities.signals(),
                capabilities.pty(),
                capabilities.runAsUser(),
                capabilities.docker(),
                true);
    }

    private static boolean dockerAvailable() {
        Process process = null;
        try {
            process = new ProcessBuilder("docker", "--version")
                    .redirectErrorStream(true)
                    .start();
            boolean finished = process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return false;
            }
            process.getInputStream().readAllBytes();
            return process.exitValue() == 0;
        } catch (Exception ex) {
            if (process != null) {
                process.destroyForcibly();
            }
            return false;
        }
    }
}
