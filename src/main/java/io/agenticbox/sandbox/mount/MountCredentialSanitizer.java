package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Persistence-time redaction of mount credentials from a serialized manifest record.
 *
 * <p><b>Implemented</b> from {@code sandbox/mountSecurity.ts}: the credential marker keys,
 * credential-file environment name matching, direct and strategy-nested credential field stripping
 * (including the rclone VFS cache exception), nested directory recursion, exposure-policy key
 * rejection, marker validation and the "credential file must not point at a serialized manifest
 * entry" cross-check.
 *
 * <p><b>Delegated</b>: the opaque-{@code config} topology comparison and the non-resumable-authority
 * detection live in {@link MountAuthorityAnalyzer} ({@code mountRecordHasOpaqueConfig},
 * {@code recordHasNonResumableAuthority}); this class calls them when building redaction metadata.
 * The {@code rebindPersistedMountCredentials} family lives in {@code LiveMountAuthority}.
 */
public final class MountCredentialSanitizer {

    /** Marker carrying the manifest paths whose credentials were redacted. */
    public static final String KEY_REDACTED_MOUNT_CREDENTIAL_PATHS =
        "__openaiAgentsRedactedMountCredentialPaths";

    /** Marker telling the runtime the persisted authority cannot be resumed. */
    public static final String KEY_NON_RESUMABLE_MOUNT_AUTHORITY =
        "__openaiAgentsNonResumableMountAuthority";

    /** Manifest keys that only a trusted in-memory manifest may carry. */
    public static final Set<String> EXPOSURE_POLICY_KEYS = Set.of(
        "in_container_mount_credential_exposure_allowed_paths",
        "_in_container_mount_credential_exposure_allowed_paths",
        "inContainerMountCredentialExposureAllowedPaths",
        "_inContainerMountCredentialExposureAllowedPaths",
        "in_container_mount_credential_exposure_acknowledged_paths",
        "_in_container_mount_credential_exposure_acknowledged_paths",
        "inContainerMountCredentialExposureAcknowledgedPaths",
        "_inContainerMountCredentialExposureAcknowledgedPaths",
        "in_container_mount_broad_credential_exposure_acknowledged_paths",
        "_in_container_mount_broad_credential_exposure_acknowledged_paths",
        "inContainerMountBroadCredentialExposureAcknowledgedPaths",
        "_inContainerMountBroadCredentialExposureAcknowledgedPaths"
    );

    /** Direct credential fields per mount type, flattened (strategy-nested fields excluded). */
    public static final Set<String> CREDENTIAL_FIELDS = Set.of(
        "accessKeyId",
        "secretAccessKey",
        "sessionToken",
        "accessId",
        "serviceAccountCredentials",
        "serviceAccountFile",
        "accessToken",
        "accountKey",
        "identityClientId",
        "clientSecret",
        "token",
        "boxConfigFile",
        "configCredentials"
    );

    private static final Set<String> CREDENTIAL_FILE_ENVIRONMENT_NAMES = Set.of(
        "AWS_SHARED_CREDENTIALS_FILE",
        "AWS_CONFIG_FILE",
        "AWS_WEB_IDENTITY_TOKEN_FILE",
        "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE",
        "GOOGLE_APPLICATION_CREDENTIALS"
    );

    private MountCredentialSanitizer() {}

    /** Mirrors {@code isMountCredentialFileEnvironmentName}. */
    public static boolean isMountCredentialFileEnvironmentName(String name) {
        if (name == null) {
            return false;
        }
        return CREDENTIAL_FILE_ENVIRONMENT_NAMES.contains(name)
            || "RCLONE_CONFIG".equals(name)
            || (name.startsWith("RCLONE_CONFIG_")
                && (name.endsWith("_FILE") || name.endsWith("_PATH")));
    }

    /** True when the raw entry is a mount entry, following the TS detection rules. */
    public static boolean looksLikeMount(Map<String, Object> entry) {
        return MountCredentialFields.looksLikeMount(entry);
    }

    /** Sorted credential fields present on the entry, including strategy-nested fields. */
    public static List<String> configuredDirectCredentialFields(Map<String, Object> entry) {
        return MountCredentialFields.configuredFields(entry);
    }

    /** Result of {@link #sanitizeEnvironmentForPersistence}. */
    public record PersistedEnvironment(Manifest manifest, Map<String, String> environment) {}

    /**
     * Environment names that act as mount credentials and therefore must not be persisted. Mirrors
     * {@code mountCredentialEnvironmentNamesForPersistence}: only in-container style strategies are
     * considered, and the S3/GCS name families are used per mount type.
     */
    public static Set<String> credentialEnvironmentNamesForPersistence(
        Manifest manifest, Map<String, String> environment
    ) {
        Set<String> names = new LinkedHashSet<>();
        if (manifest == null) {
            return names;
        }
        Map<String, String> extra = environment == null ? Map.of() : environment;
        Set<String> configured = new LinkedHashSet<>(manifest.environment().keySet());
        configured.addAll(extra.keySet());
        for (var target : manifest.mountTargets()) {
            Map<String, Object> entry = ManifestRecords.serializeEntry(target.entry());
            if (!MountCredentialFields.looksLikeMount(entry)
                || !MountCredentialFields.ENVIRONMENT_CREDENTIAL_STRATEGIES
                    .contains(MountCredentialFields.strategyType(entry))) {
                continue;
            }
            if (MountCredentialFields.usesRcloneEnvironment(entry)) {
                for (String name : configured) {
                    if ("RCLONE_CONFIG".equals(name) || name.startsWith("RCLONE_CONFIG_")) {
                        names.add(name);
                    }
                }
            }
            String type = String.valueOf(entry.get("type"));
            if ("s3_mount".equals(type) || "r2_mount".equals(type) || "s3_files_mount".equals(type)) {
                for (String name : MountCredentialFields.S3_MOUNT_ENVIRONMENT_NAMES) {
                    if (configured.contains(name)) {
                        names.add(name);
                    }
                }
                for (String name : MountCredentialFields.S3_MOUNT_BROAD_ENVIRONMENT_NAMES) {
                    if (configured.contains(name)) {
                        names.add(name);
                    }
                }
            }
            if ("gcs_mount".equals(type)) {
                for (String name : MountCredentialFields.GCS_MOUNT_ENVIRONMENT_NAMES) {
                    if (configured.contains(name)) {
                        names.add(name);
                    }
                }
            }
        }
        return names;
    }

    /**
     * Blanks mount-credential environment values before persisting: the provided environment map
     * loses those names, and matching manifest environment entries become empty + ephemeral (keeping
     * their description). Mirrors {@code sanitizeMountCredentialEnvironmentForPersistence}.
     */
    public static PersistedEnvironment sanitizeEnvironmentForPersistence(
        Manifest manifest, Map<String, String> environment
    ) {
        Map<String, String> source = environment == null ? Map.of() : environment;
        Set<String> credentialNames = credentialEnvironmentNamesForPersistence(manifest, source);
        Map<String, String> sanitizedEnvironment = new LinkedHashMap<>(source);
        var builder = manifest.toBuilder();
        for (String name : credentialNames) {
            sanitizedEnvironment.remove(name);
            var value = manifest.environment().get(name);
            if (value != null) {
                builder.putEnvironment(name, new io.agenticbox.sandbox.manifest.Environment(
                    "",
                    null,
                    true,
                    value.description()
                ));
            }
        }
        return new PersistedEnvironment(builder.build(), sanitizedEnvironment);
    }

    /** Result of {@link #sanitizeRecord(Map)}. */
    public record SanitizeResult(Map<String, Object> record, List<String> credentialPaths) {}

    /**
     * Strips direct credential fields from every mount entry (recursing into directory children) and
     * reports the logical paths that were touched. Rejects records carrying exposure-policy keys,
     * which only a trusted in-memory manifest may define.
     */
    public static SanitizeResult sanitizeRecord(Map<String, Object> record) {
        if (record == null) {
            throw new SandboxMountConfigError("persisted sandbox manifest must be an object", null);
        }
        for (String key : EXPOSURE_POLICY_KEYS) {
            if (record.containsKey(key)) {
                throw new SandboxMountConfigError(
                    "persisted sandbox manifest cannot configure mount credential exposure policy: "
                        + key,
                    null
                );
            }
        }

        Map<String, Object> copy = new LinkedHashMap<>(record);
        Object rawEntries = record.get("entries");
        if (rawEntries == null) {
            return new SanitizeResult(copy, List.of());
        }
        if (!(rawEntries instanceof Map<?, ?> entriesMap)) {
            throw new SandboxMountConfigError("persisted sandbox manifest entries must be an object", null);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> entries = (Map<String, Object>) entriesMap;
        Map<String, Object> entriesCopy = new LinkedHashMap<>(entries);
        assertCredentialFilesAreNotManifestEntries(copy, entriesCopy);
        List<String> credentialPaths = new ArrayList<>();
        sanitizeEntryMapping(entriesCopy, "", credentialPaths);
        copy.put("entries", entriesCopy);
        return new SanitizeResult(copy, List.copyOf(new LinkedHashSet<>(credentialPaths)));
    }

    private static void sanitizeEntryMapping(
        Map<String, Object> entries, String prefix, List<String> credentialPaths
    ) {
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> rawEntry)) {
                throw new SandboxMountConfigError(
                    "persisted sandbox manifest entries must contain objects: " + entry.getKey(),
                    null
                );
            }
            // Redaction deletes credential fields in place, so each entry is replaced by a writable copy;
            // a caller-supplied Map.of(...) record would otherwise throw on remove().
            Map<String, Object> entryMap = MountCredentialFields.mutableCopy(rawEntry);
            entries.put(entry.getKey(), entryMap);
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            if (MountCredentialFields.looksLikeMount(entryMap)) {
                List<String> fields = MountCredentialFields.configuredFields(entryMap);
                for (String field : fields) {
                    MountCredentialFields.deleteNestedField(entryMap, field);
                }
                if (!fields.isEmpty()) {
                    credentialPaths.add(path);
                }
            }
            Object type = entryMap.get("type");
            if ("dir".equals(type) && entryMap.get("children") != null) {
                if (!(entryMap.get("children") instanceof Map<?, ?> childrenMap)) {
                    throw new SandboxMountConfigError(
                        "persisted sandbox directory children must be an object: " + path,
                        null
                    );
                }
                Map<String, Object> children = MountCredentialFields.mutableCopy(childrenMap);
                entryMap.put("children", children);
                sanitizeEntryMapping(children, path, credentialPaths);
            }
        }
    }

    /**
     * Every redacted path must still refer to a mount entry; a stale marker means the persisted
     * manifest no longer matches what the runtime believes it redacted.
     */
    public static void validateRedactionPaths(Map<String, Object> record, List<String> paths) {
        if (paths == null || paths.isEmpty()) {
            return;
        }
        Set<String> mountPaths = new LinkedHashSet<>();
        Object rawEntries = record == null ? null : record.get("entries");
        if (rawEntries instanceof Map<?, ?> entries) {
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) entries;
            collectMountPaths(entryMap, "", mountPaths);
        }
        for (String path : paths) {
            if (path == null || path.isBlank()) {
                throw new SandboxMountConfigError("redacted mount path must not be blank", null);
            }
            if (!mountPaths.contains(path)) {
                throw new SandboxMountConfigError(
                    "redacted mount path \"" + path + "\" does not refer to a mount entry",
                    null
                );
            }
        }
    }

    /**
     * Rejects a persisted mount whose credential file points at an entry of the same serialized
     * manifest — that would let a resumed session feed manifest content to a storage client as a
     * credential file. Mirrors {@code assertRawPersistedCredentialFilesAreNotManifestEntries}.
     */
    private static void assertCredentialFilesAreNotManifestEntries(
        Map<String, Object> record, Map<String, Object> entries
    ) {
        Map<String, Map<String, Object>> entriesByPath = new LinkedHashMap<>();
        collectRawEntries(entries, "", entriesByPath);
        Object rootValue = record.get("root");
        String root = rootValue instanceof String rootText && !rootText.isBlank()
            ? rootText : "/workspace";
        Map<String, String> environment = MountCredentialFields.rawEnvironment(record.get("environment"));

        for (Map.Entry<String, Map<String, Object>> item : entriesByPath.entrySet()) {
            Map<String, Object> entry = item.getValue();
            if (!MountCredentialFields.looksLikeMount(entry)) {
                continue;
            }
            Map<String, String> credentialFiles = new LinkedHashMap<>();
            putIfText(credentialFiles, "serviceAccountFile", entry.get("serviceAccountFile"));
            putIfText(credentialFiles, "boxConfigFile", entry.get("boxConfigFile"));
            Map<String, Object> pattern = MountCredentialFields.strategyPattern(entry.get("mountStrategy"));
            if (pattern != null) {
                putIfText(credentialFiles, "mountStrategy.pattern.configFilePath", pattern.get("configFilePath"));
            }
            for (Map.Entry<String, String> credential : MountCredentialFields
                .credentialEnvironmentForEntry(entry, environment).entrySet()) {
                if (isMountCredentialFileEnvironmentName(credential.getKey())
                    && credential.getValue() != null && !credential.getValue().isBlank()) {
                    credentialFiles.put("environment." + credential.getKey(), credential.getValue());
                }
            }
            List<String> offending = new ArrayList<>();
            for (Map.Entry<String, String> file : credentialFiles.entrySet()) {
                if (referencesEntry(file.getValue(), root, entriesByPath)) {
                    offending.add(file.getKey());
                }
            }
            if (!offending.isEmpty()) {
                offending.sort(String::compareTo);
                throw new SandboxMountConfigError(
                    "mount credential files cannot come from a serialized manifest entry: "
                        + String.join(", ", offending) + " (mount path " + item.getKey()
                        + ", root " + root + ")",
                    null
                );
            }
        }
    }

    private static void putIfText(Map<String, String> target, String field, Object value) {
        if (value instanceof String text && !text.isBlank()) {
            target.put(field, text);
        }
    }

    private static boolean referencesEntry(
        String value, String root, Map<String, Map<String, Object>> entriesByPath
    ) {
        boolean absolute = value.startsWith("/");
        String normalizedReference = absolute
            ? io.agenticbox.sandbox.path.PosixPath.normalizePosixPath(value)
            : normalizeRelative(value);
        for (Map.Entry<String, Map<String, Object>> item : entriesByPath.entrySet()) {
            String entryPath = absolute
                ? io.agenticbox.sandbox.path.PosixPath.normalizePosixPath(root + "/" + item.getKey())
                : item.getKey();
            if (entryPath.equals(normalizedReference)) {
                return true;
            }
            Object type = item.getValue().get("type");
            boolean recursiveSource = "local_dir".equals(type) || "git_repo".equals(type);
            if (recursiveSource
                && io.agenticbox.sandbox.path.PosixPath.isUnderPosixPath(normalizedReference, entryPath)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeRelative(String value) {
        String normalized = io.agenticbox.sandbox.path.PosixPath.normalizePosixPath("/" + value.trim());
        return normalized.startsWith("/") ? normalized.substring(1) : normalized;
    }

    private static void collectRawEntries(
        Map<String, Object> entries, String prefix, Map<String, Map<String, Object>> entriesByPath
    ) {
        for (Map.Entry<String, Object> item : entries.entrySet()) {
            if (!(item.getValue() instanceof Map<?, ?> rawEntry)) {
                throw new SandboxMountConfigError(
                    "persisted sandbox manifest entries must contain objects: " + item.getKey(), null
                );
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) rawEntry;
            String path = prefix.isEmpty() ? item.getKey() : prefix + "/" + item.getKey();
            entriesByPath.put(path, entryMap);
            if ("dir".equals(entryMap.get("type")) && entryMap.get("children") instanceof Map<?, ?> children) {
                @SuppressWarnings("unchecked")
                Map<String, Object> childMap = (Map<String, Object>) children;
                collectRawEntries(childMap, path, entriesByPath);
            }
        }
    }

    private static void collectMountPaths(
        Map<String, Object> entries, String prefix, Set<String> mountPaths
    ) {
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> rawEntry)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) rawEntry;
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            if (looksLikeMount(entryMap)) {
                mountPaths.add(path);
            }
            if ("dir".equals(entryMap.get("type")) && entryMap.get("children") instanceof Map<?, ?> children) {
                @SuppressWarnings("unchecked")
                Map<String, Object> childMap = (Map<String, Object>) children;
                collectMountPaths(childMap, path, mountPaths);
            }
        }
    }

    /**
     * Builds the persistence metadata for a state object: the union of already-recorded paths and the
     * paths that currently hold credential fields, plus the non-resumable marker when the persisted
     * manifest carries authority the runtime cannot resume from.
     */
    public static Map<String, Object> serializeRedactionMetadata(Map<String, Object> state) {
        Set<String> paths = new LinkedHashSet<>(readCredentialPaths(state));
        boolean nonResumable = state != null
            && Boolean.TRUE.equals(state.get(KEY_NON_RESUMABLE_MOUNT_AUTHORITY));
        Object manifest = state == null ? null : state.get("manifest");
        if (manifest instanceof Map<?, ?> manifestMap) {
            @SuppressWarnings("unchecked")
            Map<String, Object> manifestRecord = (Map<String, Object>) manifestMap;
            if (manifestRecord.get("entries") instanceof Map<?, ?> entries) {
                @SuppressWarnings("unchecked")
                Map<String, Object> entryMap = (Map<String, Object>) entries;
                collectCredentialFieldPaths(entryMap, "", paths);
            }
            nonResumable = nonResumable || MountAuthorityAnalyzer.recordHasNonResumableAuthority(manifestRecord);
        }
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (!paths.isEmpty()) {
            metadata.put(KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, List.copyOf(paths));
        }
        if (nonResumable) {
            metadata.put(KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true);
        }
        return metadata;
    }

    private static void collectCredentialFieldPaths(
        Map<String, Object> entries, String prefix, Set<String> paths
    ) {
        for (Map.Entry<String, Object> entry : entries.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> rawEntry)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) rawEntry;
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "/" + entry.getKey();
            if (MountCredentialFields.looksLikeMount(entryMap)
                && !MountCredentialFields.configuredFields(entryMap).isEmpty()) {
                paths.add(path);
            }
            if ("dir".equals(entryMap.get("type")) && entryMap.get("children") instanceof Map<?, ?> children) {
                @SuppressWarnings("unchecked")
                Map<String, Object> childMap = (Map<String, Object>) children;
                collectCredentialFieldPaths(childMap, path, paths);
            }
        }
    }

    /** Reads and validates the redaction marker; mirrors {@code readMountCredentialPaths}. */
    public static List<String> readCredentialPaths(Map<String, Object> state) {
        if (state == null) {
            return List.of();
        }
        Object value = state.get(KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new SandboxMountConfigError(
                "persisted sandbox mount credential marker must be an array of strings", null
            );
        }
        List<String> paths = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof String path)) {
                throw new SandboxMountConfigError(
                    "persisted sandbox mount credential marker must be an array of strings", null
                );
            }
            paths.add(path);
        }
        return List.copyOf(paths);
    }

    /** Drops unknown marker shapes, mirroring {@code deserializeMountCredentialRedactionMetadata}. */
    public static Map<String, Object> deserializeRedactionMetadata(Map<String, Object> state) {
        List<String> paths = readCredentialPaths(state);
        Map<String, Object> metadata = new LinkedHashMap<>();
        if (!paths.isEmpty()) {
            metadata.put(KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, paths);
        }
        if (state != null && Boolean.TRUE.equals(state.get(KEY_NON_RESUMABLE_MOUNT_AUTHORITY))) {
            metadata.put(KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true);
        }
        return metadata;
    }
}
