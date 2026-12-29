package io.agenticbox.sandbox.docker;

import io.agenticbox.sandbox.shared.StableJson;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Content fingerprints used by the Docker runtime to bind a container to the authority it was
 * created with. Mirrors {@code dockerMountAuthorityFingerprint} and
 * {@code dockerMaterializedEntriesFingerprint} in {@code sandboxes/docker.ts}.
 */
public final class DockerFingerprints {

    private DockerFingerprints() {}

    /**
     * SHA-256 over the mount authority of a container: session identity, workspace mount, path-grant
     * and manifest bind mounts (both sorted by target), users/groups and the mounted manifest entries
     * (sorted by mount path).
     */
    public static String mountAuthorityFingerprint(
        String sessionIdentity,
        Map<String, Object> workspaceMount,
        List<Map<String, Object>> pathGrantMounts,
        List<Map<String, Object>> manifestBindMounts,
        List<Map<String, Object>> users,
        List<Map<String, Object>> groups,
        List<Map<String, Object>> mountedManifestEntries
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionIdentity", sessionIdentity);
        payload.put("workspaceMount", workspaceMount);
        payload.put("mountedGrants", sortBy(pathGrantMounts, "target"));
        payload.put("mountedManifestBinds", sortBy(manifestBindMounts, "target"));
        payload.put("users", users == null ? List.of() : users);
        payload.put("groups", groups == null ? List.of() : groups);
        payload.put("mountedManifestEntries", sortBy(mountedManifestEntries, "mountPath"));
        return sha256Hex(StableJson.stringify(payload));
    }

    /** SHA-256 over the non-mount entries materialized before the container was created. */
    public static String materializedEntriesFingerprint(List<Map<String, Object>> entries) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("entries", entries == null ? List.of() : entries);
        return sha256Hex(StableJson.stringify(payload));
    }

    static List<Map<String, Object>> sortBy(List<Map<String, Object>> values, String key) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.comparing(item -> String.valueOf(item.get(key))));
        return sorted;
    }

    static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hashed.length * 2);
            for (byte b : hashed) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }
}
