package io.agenticbox.sandbox.mount;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides whether a mount carries authority the runtime cannot safely resume from persisted state.
 * Mirrors {@code mountHasNonResumableAuthority} /
 * {@code persistedManifestRecordHasNonResumableMountAuthority} in {@code sandbox/mountSecurity.ts}.
 *
 * <p>Authority counts as non-resumable when: a mount entry has opaque {@code config} beyond the
 * provider topology, {@code mountStrategy.driverOptions} is non-empty, rclone pattern arguments are
 * not credential-free, a rclone pattern command or config file is set, or s3-files extra options
 * are opaque.
 */
public final class MountAuthorityAnalyzer {

    /** Topology keys accepted in {@code config} per typed mount; anything else is opaque. */
    private static final Map<String, Set<String>> TYPED_MOUNT_TOPOLOGY = Map.of(
        "s3_mount", Set.of("bucket", "prefix", "region", "endpointUrl", "s3Provider"),
        "gcs_mount", Set.of("bucket", "prefix", "region", "endpointUrl"),
        "r2_mount", Set.of("bucket", "prefix", "accountId", "customDomain"),
        "azure_blob_mount", Set.of("container", "prefix", "account", "accountName", "endpoint", "endpointUrl"),
        "box_mount", Set.of("path", "boxSubType", "rootFolderId", "impersonate", "ownedBy"),
        "s3_files_mount", Set.of(
            "fileSystemId", "subpath", "mountTargetIp", "accessPoint", "region", "extraOptions"
        )
    );

    private MountAuthorityAnalyzer() {}

    /** True when the entry is a mount whose authority cannot be resumed. */
    public static boolean mountHasNonResumableAuthority(Map<String, Object> entry) {
        Object driverOptions = MountCredentialFields.readNestedField(entry, "mountStrategy.driverOptions");
        Map<String, Object> pattern = MountCredentialFields.strategyPattern(entry.get("mountStrategy"));

        boolean opaqueDriverOptions = driverOptions instanceof Map<?, ?> options && !options.isEmpty();

        boolean opaquePatternFields = false;
        if (pattern != null) {
            // TS passes the generic 'opaque' field name here, so any non-empty args / extraArgs /
            // options.extraOptions counts as opaque authority regardless of content.
            opaquePatternFields = isOpaque(pattern.get("args"))
                || isOpaque(pattern.get("extraArgs"))
                || isOpaque(ruleOptionsExtra(pattern));
        }

        List<Object> opaqueS3FilesOptions = "s3_files_mount".equals(stringOf(entry.get("type")))
            ? java.util.Arrays.asList(
                entry.get("extraOptions"),
                MountCredentialFields.readNestedField(entry, "config.extraOptions"))
            : List.of();

        boolean patternCommand = pattern != null
            && pattern.get("command") instanceof String command && !command.isEmpty();
        boolean patternConfigFile = pattern != null
            && pattern.get("configFilePath") instanceof String configFilePath && !configFilePath.isEmpty();

        return mountRecordHasOpaqueConfig(entry)
            || opaqueDriverOptions
            || opaquePatternFields
            || opaqueS3FilesOptions.stream().anyMatch(MountAuthorityAnalyzer::isOpaque)
            || patternCommand
            || patternConfigFile;
    }

    /**
     * True when the record contains any mount with non-resumable authority. Walks directory children
     * the same way the TS helper does.
     */
    public static boolean recordHasNonResumableAuthority(Map<String, Object> record) {
        Object entries = record == null ? null : record.get("entries");
        return entriesHaveNonResumableAuthority(entries);
    }

    private static boolean entriesHaveNonResumableAuthority(Object value) {
        if (!(value instanceof Map<?, ?> entries)) {
            return false;
        }
        for (Object rawEntry : entries.values()) {
            if (!(rawEntry instanceof Map<?, ?> entryMapUntyped)) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> entryMap = (Map<String, Object>) entryMapUntyped;
            if (mountHasNonResumableAuthority(entryMap)
                || entriesHaveNonResumableAuthority(entryMap.get("children"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * True when {@code config} carries anything beyond the provider topology. A plain
     * {@code type: "mount"} entry treats any non-empty config as opaque.
     */
    public static boolean mountRecordHasOpaqueConfig(Map<String, Object> entry) {
        Object config = entry.get("config");
        if (!(config instanceof Map<?, ?> configMap) || configMap.isEmpty()) {
            return false;
        }
        String type = stringOf(entry.get("type"));
        if ("mount".equals(type)) {
            return true;
        }
        Set<String> topology = TYPED_MOUNT_TOPOLOGY.get(type);
        if (topology == null) {
            return true;
        }
        for (Object key : configMap.keySet()) {
            if (!topology.contains(String.valueOf(key))) {
                return true;
            }
        }
        return false;
    }

    private static Object ruleOptionsExtra(Map<String, Object> pattern) {
        Object options = pattern.get("options");
        return options instanceof Map<?, ?> optionsMap ? optionsMap.get("extraOptions") : null;
    }

    private static boolean isOpaque(Object value) {
        return value != null && MountCredentialFields.fieldContainsCredentials("opaque", value);
    }

    private static String stringOf(Object value) {
        return value instanceof String text ? text : "";
    }
}
