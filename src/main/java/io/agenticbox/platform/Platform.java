package io.agenticbox.platform;

import java.nio.file.Path;

public interface Platform {
    String name();
    PlatformCapabilities capabilities();
    String getenv(String name);
    Path workingDirectory();
    Path temporaryDirectory();
    boolean isWindows();
}
