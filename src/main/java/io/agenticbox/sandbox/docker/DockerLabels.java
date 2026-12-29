package io.agenticbox.sandbox.docker;

import io.agenticbox.error.UserError;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * SDK-owned Docker label keys and user label validation. Mirrors the label constants and
 * {@code normalizeDockerLabels} in {@code sandboxes/docker.ts}: user-supplied labels may not
 * override the keys the SDK uses to track ownership, session identity and mount authority.
 */
public final class DockerLabels {
    public static final String OWNERSHIP_LABEL = "openai-agents-sandbox";
    public static final String SESSION_IDENTITY_LABEL = "openai-agents-sandbox.session-identity";
    public static final String MOUNT_AUTHORITY_FINGERPRINT_LABEL =
        "openai-agents-sandbox.mount-authority-fingerprint";

    public static final Set<String> RESERVED_LABELS = Set.of(
        OWNERSHIP_LABEL,
        SESSION_IDENTITY_LABEL,
        MOUNT_AUTHORITY_FINGERPRINT_LABEL
    );

    private DockerLabels() {}

    /**
     * Validates user labels, rejecting reserved keys. Returns an immutable copy.
     */
    public static Map<String, String> normalize(Map<String, String> labels, String source) {
        if (labels == null) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : labels.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                throw new UserError(source + " must use non-empty label keys.");
            }
            if (RESERVED_LABELS.contains(key)) {
                throw new UserError(source + " cannot override reserved SDK label \"" + key + "\".");
            }
            if (entry.getValue() == null) {
                throw new UserError(source + " must use string values for label \"" + key + "\".");
            }
            copy.put(key, entry.getValue());
        }
        return Map.copyOf(copy);
    }
}
