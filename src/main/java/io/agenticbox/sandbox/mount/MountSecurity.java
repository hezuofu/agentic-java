package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.entries.AzureBlobMountEntry;
import io.agenticbox.sandbox.entries.BoxMountEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.GCSMountEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.R2MountEntry;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mount credential-boundary validation. Mirrors the security-critical subset of
 * {@code packages/agentic/src/sandbox/mountSecurity.ts}: credential fields are
 * detected per mount type and, for in-container strategies, must be explicitly
 * acknowledged on the manifest for the exact mount path before the mount is
 * accepted. Outside-sandbox strategies (local_bind, docker_volume) do not
 * require acknowledgement.
 */
public final class MountSecurity {
    private static final Map<String, List<String>> CREDENTIAL_FIELDS_BY_MOUNT_TYPE = Map.of(
            "s3_mount", List.of("accessKeyId", "secretAccessKey", "sessionToken"),
            "gcs_mount", List.of("accessId", "secretAccessKey", "serviceAccountCredentials", "serviceAccountFile", "accessToken"),
            "r2_mount", List.of("accessKeyId", "secretAccessKey"),
            "azure_blob_mount", List.of("accountKey", "identityClientId"),
            "box_mount", List.of("clientSecret", "accessToken", "token", "boxConfigFile", "configCredentials"),
            "s3_files_mount", List.of());

    /** Fields that imply broad credential discovery and require broad acknowledgement. */
    private static final Map<String, List<String>> BROAD_FIELDS_BY_MOUNT_TYPE = Map.of(
            "gcs_mount", List.of("serviceAccountFile", "accessToken"),
            "box_mount", List.of("boxConfigFile", "configCredentials"),
            "azure_blob_mount", List.of("identityClientId"),
            "s3_files_mount", List.of());

    private static final Set<String> OUTSIDE_SANDBOX_STRATEGIES = Set.of(
            "docker_volume", "local_bind", "modal_cloud_bucket", "cloudflare_bucket_mount", "blaxel_drive");

    private static final Set<String> INSIDE_SANDBOX_STRATEGIES = Set.of(
            "in_container", "e2b_cloud_bucket", "daytona_cloud_bucket", "vercel_cloud_bucket", "blaxel_cloud_bucket");

    private static final Set<String> CREDENTIAL_FILE_ENVIRONMENT_NAMES = Set.of(
            "AWS_SHARED_CREDENTIALS_FILE",
            "AWS_CONFIG_FILE",
            "AWS_WEB_IDENTITY_TOKEN_FILE",
            "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE",
            "GOOGLE_APPLICATION_CREDENTIALS");

    private MountSecurity() {}

    public static boolean isMountCredentialFileEnvironmentName(String name) {
        if (name == null) {
            return false;
        }
        return CREDENTIAL_FILE_ENVIRONMENT_NAMES.contains(name)
                || "RCLONE_CONFIG".equals(name)
                || (name.startsWith("RCLONE_CONFIG_")
                        && (name.endsWith("_FILE") || name.endsWith("_PATH")));
    }

    /**
     * Returns the sorted credential fields configured on a mount entry.
     */
    public static List<String> configuredMountCredentialFields(Entry entry) {
        Set<String> configured = new LinkedHashSet<>();
        List<String> fields = CREDENTIAL_FIELDS_BY_MOUNT_TYPE.getOrDefault(entry.type(), List.of());
        for (String field : fields) {
            if (fieldValue(entry, field) != null) {
                configured.add(field);
            }
        }
        if (entry instanceof MountEntry mount
                && INSIDE_SANDBOX_STRATEGIES.contains(strategyType(entry))
                && mount.source() != null) {
            configured.add("source");
        }
        List<String> result = new ArrayList<>(configured);
        result.sort(String::compareTo);
        return result;
    }

    /**
     * Validates credential boundaries for every mount target in the manifest.
     * Throws {@link SandboxMountError} for unacknowledged in-container
     * credential exposure and for invalid explicit credential pairs.
     */
    public static void validateMountCredentialBoundaries(Manifest manifest) {
        for (ManifestMountTarget target : manifest.mountTargets()) {
            validateExplicitCredentialPairs(target.entry(), target.mountPath());
            List<String> credentialFields = configuredMountCredentialFields(target.entry());
            String strategyType = strategyType(target.entry());
            if (OUTSIDE_SANDBOX_STRATEGIES.contains(strategyType)) {
                continue;
            }
            if (credentialFields.isEmpty()) {
                continue;
            }
            boolean mountScopedAck = manifest.acknowledgesInContainerMountCredentialExposure(target.mountPath(), "mount_scoped");
            boolean broadAck = manifest.acknowledgesInContainerMountCredentialExposure(target.mountPath(), "broad");
            List<String> broadFields = broadFields(target.entry(), credentialFields);
            boolean hasBroad = !broadFields.isEmpty();
            if (hasBroad && !broadAck) {
                throw new SandboxMountError(
                        "Broad credential authority cannot be exposed to a helper inside a model-controlled sandbox by default. "
                                + "Use a credentialless or external/provider-native strategy, or explicitly acknowledge broad credential exposure "
                                + "for this exact path with Manifest.withInContainerMountBroadCredentialExposureAcknowledged().",
                        details(target));
            }
            if (!mountScopedAck) {
                throw new SandboxMountError(
                        "Mount-scoped credentials cannot be exposed to a helper inside a model-controlled sandbox by default. "
                                + "Use a credentialless or external/provider-native strategy, or explicitly acknowledge credential exposure "
                                + "for this exact path with Manifest.withInContainerMountCredentialExposureAcknowledged().",
                        details(target));
            }
        }
    }

    /**
     * Validates that environment entries referencing credential files are not
     * silently exposed to an unacknowledged in-container mount.
     */
    public static void validateMountEnvironmentCredentialBoundaries(Manifest manifest, Map<String, Object> environment) {
        if (environment == null || environment.isEmpty()) {
            return;
        }
        boolean hasInContainerMounts = manifest.mountTargets().stream()
                .anyMatch(target -> INSIDE_SANDBOX_STRATEGIES.contains(strategyType(target.entry())));
        if (!hasInContainerMounts) {
            return;
        }
        for (Map.Entry<String, Object> entry : environment.entrySet()) {
            if (isMountCredentialFileEnvironmentName(entry.getKey()) && entry.getValue() != null) {
                // A credential-file environment variable is a broad authority; it requires
                // broad acknowledgement for the mount paths that would consume it.
                for (ManifestMountTarget target : manifest.mountTargets()) {
                    if (INSIDE_SANDBOX_STRATEGIES.contains(strategyType(target.entry()))
                            && !manifest.acknowledgesInContainerMountCredentialExposure(target.mountPath(), "broad")) {
                        throw new SandboxMountError(
                                "Environment variable " + entry.getKey()
                                        + " references a credential file and cannot be exposed to an unacknowledged in-container mount.",
                                details(target));
                    }
                }
            }
        }
    }

    private static List<String> broadFields(Entry entry, List<String> credentialFields) {
        List<String> broad = BROAD_FIELDS_BY_MOUNT_TYPE.getOrDefault(entry.type(), List.of());
        List<String> result = new ArrayList<>();
        for (String field : credentialFields) {
            if (broad.contains(field)) {
                result.add(field);
            }
        }
        if (entry instanceof MountEntry mount && mount.mountStrategy() != null
                && mount.mountStrategy().config() != null) {
            Object credentialEnvironment = mount.mountStrategy().config().get("credentialEnvironment");
            Object configFilePath = null;
            Object pattern = mount.mountStrategy().config().get("pattern");
            if (pattern instanceof Map<?, ?> map) {
                configFilePath = map.get("configFilePath");
            }
            if (credentialEnvironment != null || configFilePath != null) {
                result.add("mountStrategy.credentialEnvironment");
                result.add("mountStrategy.pattern.configFilePath");
            }
        }
        return result;
    }

    private static void validateExplicitCredentialPairs(Entry entry, String mountPath) {
        if (entry instanceof S3MountEntry s3) {
            if ((s3.accessKeyId() == null) != (s3.secretAccessKey() == null)) {
                throw new SandboxMountError(
                        "S3 mounts must provide accessKeyId and secretAccessKey together.",
                        details(entry, mountPath));
            }
        }
        if (entry instanceof GCSMountEntry gcs) {
            if ((gcs.accessId() == null) != (gcs.secretAccessKey() == null)) {
                throw new SandboxMountError(
                        "GCS mounts must provide accessId and secretAccessKey together.",
                        details(entry, mountPath));
            }
        }
        if (entry instanceof R2MountEntry r2) {
            if ((r2.accessKeyId() == null) != (r2.secretAccessKey() == null)) {
                throw new SandboxMountError(
                        "R2 mounts must provide accessKeyId and secretAccessKey together.",
                        details(entry, mountPath));
            }
        }
    }

    private static String strategyType(Entry entry) {
        if (entry instanceof MountEntry mount && mount.mountStrategy() != null) {
            return mount.mountStrategy().type();
        }
        if (entry instanceof io.agenticbox.sandbox.entries.TypedMount typed && typed.mountStrategy() != null) {
            return typed.mountStrategy().type();
        }
        return "";
    }

    private static Object fieldValue(Entry entry, String field) {
        return switch (entry.type()) {
            case "s3_mount" -> {
                S3MountEntry s3 = (S3MountEntry) entry;
                yield switch (field) {
                    case "accessKeyId" -> s3.accessKeyId();
                    case "secretAccessKey" -> s3.secretAccessKey();
                    case "sessionToken" -> s3.sessionToken();
                    default -> null;
                };
            }
            case "gcs_mount" -> {
                GCSMountEntry gcs = (GCSMountEntry) entry;
                yield switch (field) {
                    case "accessId" -> gcs.accessId();
                    case "secretAccessKey" -> gcs.secretAccessKey();
                    case "serviceAccountCredentials" -> gcs.serviceAccountCredentials();
                    case "serviceAccountFile" -> gcs.serviceAccountFile();
                    case "accessToken" -> gcs.accessToken();
                    default -> null;
                };
            }
            case "r2_mount" -> {
                R2MountEntry r2 = (R2MountEntry) entry;
                yield switch (field) {
                    case "accessKeyId" -> r2.accessKeyId();
                    case "secretAccessKey" -> r2.secretAccessKey();
                    default -> null;
                };
            }
            case "azure_blob_mount" -> {
                AzureBlobMountEntry azure = (AzureBlobMountEntry) entry;
                yield switch (field) {
                    case "accountKey" -> azure.accountKey();
                    case "identityClientId" -> azure.identityClientId();
                    default -> null;
                };
            }
            case "box_mount" -> {
                BoxMountEntry box = (BoxMountEntry) entry;
                yield switch (field) {
                    case "clientSecret" -> box.clientSecret();
                    case "accessToken" -> box.accessToken();
                    case "token" -> box.token();
                    case "boxConfigFile" -> box.boxConfigFile();
                    case "configCredentials" -> box.configCredentials();
                    default -> null;
                };
            }
            case "mount" -> ((MountEntry) entry).field(field);
            default -> null;
        };
    }

    private static Map<String, Object> details(ManifestMountTarget target) {
        return details(target.entry(), target.mountPath());
    }

    private static Map<String, Object> details(Entry entry, String mountPath) {
        return Map.of(
                "mountPath", mountPath == null ? "" : mountPath,
                "mountType", entry.type(),
                "mountStrategy", strategyType(entry),
                "credentialFields", configuredMountCredentialFields(entry));
    }
}
