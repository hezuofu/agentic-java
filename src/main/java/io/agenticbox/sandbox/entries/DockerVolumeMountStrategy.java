package io.agenticbox.sandbox.entries;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Docker-volume mount strategy. Mirrors {@code DockerVolumeMountStrategy} in entries/types.ts and
 * converts to the generic {@link MountStrategy} record used by entries.
 */
public record DockerVolumeMountStrategy(String driver, Map<String, String> driverOptions) {

    public DockerVolumeMountStrategy {
        driverOptions = driverOptions == null ? Map.of() : Map.copyOf(driverOptions);
    }

    public static DockerVolumeMountStrategy of() {
        return new DockerVolumeMountStrategy(null, Map.of());
    }

    public MountStrategy toMountStrategy() {
        Map<String, Object> config = new LinkedHashMap<>();
        if (driver != null && !driver.isBlank()) {
            config.put("driver", driver);
        }
        if (!driverOptions.isEmpty()) {
            config.put("driverOptions", Map.copyOf(driverOptions));
        }
        return new MountStrategy("docker_volume", Map.copyOf(config));
    }
}
