package io.agenticbox.sandbox.entries;

import java.util.Map;

/** Local bind mount strategy. Mirrors {@code LocalBindMountStrategy} in entries/types.ts. */
public record LocalBindMountStrategy() {

    public static LocalBindMountStrategy of() {
        return new LocalBindMountStrategy();
    }

    public MountStrategy toMountStrategy() {
        return new MountStrategy("local_bind", Map.of());
    }
}
