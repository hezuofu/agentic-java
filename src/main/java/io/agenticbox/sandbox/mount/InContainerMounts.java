package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.error.SandboxMountConfigError;
import java.util.Map;

/**
 * In-container mount detection for backends that cannot serve them. Mirrors
 * {@code manifestHasInContainerMounts} / {@code assertNoDockerInContainerMounts} in
 * {@code sandbox/mountSecurity.ts}.
 */
public final class InContainerMounts {

    private InContainerMounts() {}

    /** True when any mount entry uses a strategy that resolves storage inside the sandbox. */
    public static boolean manifestHasInContainerMounts(Map<String, Object> record) {
        Object entries = record == null ? null : record.get("entries");
        return entriesHaveInContainerMount(entries);
    }

    private static boolean entriesHaveInContainerMount(Object value) {
        if (!(value instanceof Map<?, ?> entries)) {
            return false;
        }
        for (Object rawEntry : entries.values()) {
            if (!(rawEntry instanceof Map<?, ?> rawEntryMap)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) rawEntryMap;
            if (MountCredentialFields.looksLikeMount(entryMap)
                && MountCredentialFields.INSIDE_SANDBOX_STRATEGIES
                    .contains(MountCredentialFields.strategyType(entryMap))) {
                return true;
            }
            if (entriesHaveInContainerMount(entryMap.get("children"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Rejects a record containing in-container mounts, matching the Docker backend's refusal: such
     * storage has no host-side representation to bind into a container.
     */
    public static void assertNoInContainerMounts(Map<String, Object> record) {
        if (!manifestHasInContainerMounts(record)) {
            return;
        }
        throw new SandboxMountConfigError(
            "Docker does not support in-container storage mounts. Create a fresh session with "
                + "a docker volume strategy and a compatible driver, or expose storage mounted on "
                + "the host through a trusted bind or path grant.",
            null
        );
    }
}
