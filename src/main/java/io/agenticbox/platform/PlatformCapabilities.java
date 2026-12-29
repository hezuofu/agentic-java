package io.agenticbox.platform;

public record PlatformCapabilities(boolean posixPermissions, boolean signals,
                                   boolean pty, boolean runAsUser, boolean docker) {
}
