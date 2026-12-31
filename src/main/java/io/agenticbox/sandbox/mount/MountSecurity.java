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
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxSessionState;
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
        validateMountEnvironmentCredentialBoundaries(manifest, environment, false);
    }

    /**
     * Full environment-credential validation, mirroring
     * {@code validateMountEnvironmentCredentialBoundaries} in mountSecurity.ts: the effective
     * environment (manifest entries overlaid by the caller's resolved values) feeds both the
     * credential-pair check and the credential-file check.
     *
     * @param preserveDeferredValuePresence true when the client prepares the environment, so a
     *     resolver-backed {@code manifest.environment} value that the caller has not resolved yet
     *     counts as "present but deferred" instead of absent. Without it a client-owned environment
     *     would look like a half-configured credential and be rejected before the client can fill it.
     */
    public static void validateMountEnvironmentCredentialBoundaries(
            Manifest manifest, Map<String, Object> environment, boolean preserveDeferredValuePresence) {
        Map<String, String> environmentStrings = toStringEnvironment(environment);
        Set<String> unresolved = preserveDeferredValuePresence
                ? unresolvedEnvironmentNames(manifest, environmentStrings)
                : Set.of();
        Map<String, String> effective = mountEffectiveEnvironment(manifest, environmentStrings, unresolved);
        boolean hasInContainerMounts = manifest.mountTargets().stream()
                .anyMatch(target -> INSIDE_SANDBOX_STRATEGIES.contains(strategyType(target.entry())));
        if (!hasInContainerMounts) {
            return;
        }
        for (ManifestMountTarget target : manifest.mountTargets()) {
            Map<String, String> credentialEnvironment = MountCredentialFields.credentialEnvironmentForEntry(
                    ManifestRecords.serializeEntry(target.entry()), effective);
            validateMountCredentialEnvironmentPairs(target.entry(), credentialEnvironment, unresolved);
        }
        for (Map.Entry<String, String> entry : effective.entrySet()) {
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

    private static Map<String, String> toStringEnvironment(Map<String, Object> environment) {
        if (environment == null || environment.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new java.util.LinkedHashMap<>();
        environment.forEach((name, value) -> {
            if (name != null && value instanceof String text) {
                result.put(name, text);
            }
        });
        return result;
    }

    /**
     * Environment names declared on the manifest whose value the caller has not resolved yet, so the
     * only thing known about them is that they exist. Mirrors the unresolved-name filter of
     * {@code validateMountEnvironmentCredentialBoundaries}.
     */
    public static Set<String> unresolvedEnvironmentNames(Manifest manifest, Map<String, String> environment) {
        Set<String> names = new LinkedHashSet<>();
        Map<String, String> resolved = environment == null ? Map.of() : environment;
        for (Map.Entry<String, io.agenticbox.sandbox.manifest.Environment> entry
                : manifest.environment().entrySet()) {
            io.agenticbox.sandbox.manifest.Environment value = entry.getValue();
            if (value == null || resolved.containsKey(entry.getKey())) {
                continue;
            }
            if (value.hasResolver()) {
                names.add(entry.getKey());
            }
        }
        return names;
    }

    /**
     * Overlays the caller's resolved environment on the manifest's own values, representing deferred
     * entries with {@link #UNRESOLVED_ENVIRONMENT_REFERENCE} so presence survives but content does
     * not. Mirrors {@code mountEffectiveEnvironment}.
     */
    public static Map<String, String> mountEffectiveEnvironment(
            Manifest manifest, Map<String, String> environment, Set<String> unresolvedEnvironmentNames) {
        Map<String, String> effective = new java.util.LinkedHashMap<>();
        Set<String> unresolved = unresolvedEnvironmentNames == null ? Set.of() : unresolvedEnvironmentNames;
        for (Map.Entry<String, io.agenticbox.sandbox.manifest.Environment> entry
                : manifest.environment().entrySet()) {
            io.agenticbox.sandbox.manifest.Environment value = entry.getValue();
            effective.put(entry.getKey(), unresolved.contains(entry.getKey())
                    ? UNRESOLVED_ENVIRONMENT_REFERENCE
                    : value == null ? "" : value.value());
        }
        if (environment != null) {
            effective.putAll(environment);
        }
        return effective;
    }

    private static final String UNRESOLVED_ENVIRONMENT_REFERENCE = "__openai_unresolved_environment_reference__";

    /**
     * Rejects a half-configured credential pair coming from the environment. Mirrors
     * {@code validateMountCredentialEnvironmentPairs}: the S3 pair plus session-token rule, and the
     * same rule for every {@code RCLONE_CONFIG_<remote>} block that carries part of an AWS pair.
     * Names the caller flagged as unresolved are exempt, because their value is unknown rather than
     * missing.
     */
    public static void validateMountCredentialEnvironmentPairs(
            Entry entry, Map<String, String> environment, Set<String> unresolvedEnvironmentNames) {
        Map<String, String> env = environment == null ? Map.of() : environment;
        Set<String> unresolved = unresolvedEnvironmentNames == null ? Set.of() : unresolvedEnvironmentNames;
        String type = entry.type();
        if ("s3_mount".equals(type) || "r2_mount".equals(type) || "s3_files_mount".equals(type)) {
            Map<String, Object> record = ManifestRecords.serializeEntry(entry);
            boolean entryPair = nonEmpty(record.get("accessKeyId")) && nonEmpty(record.get("secretAccessKey"));
            if (!entryPair) {
                String accessKeyId = optionalCredentialString(env.get("AWS_ACCESS_KEY_ID"));
                String secretAccessKey = optionalCredentialString(env.get("AWS_SECRET_ACCESS_KEY"));
                boolean accessPairIsUnresolved =
                        unresolved.contains("AWS_ACCESS_KEY_ID") || unresolved.contains("AWS_SECRET_ACCESS_KEY");
                if (!accessPairIsUnresolved) {
                    assertCredentialPair(accessKeyId, secretAccessKey,
                            "S3 mount environment credentials require both AWS_ACCESS_KEY_ID and "
                                    + "AWS_SECRET_ACCESS_KEY when either is provided.",
                            Map.of("mountType", type));
                }
                boolean hasSessionToken =
                        optionalCredentialString(env.get("AWS_SESSION_TOKEN")) != null
                                || optionalCredentialString(env.get("AWS_SECURITY_TOKEN")) != null;
                if (!accessPairIsUnresolved
                        && !unresolved.contains("AWS_SESSION_TOKEN")
                        && !unresolved.contains("AWS_SECURITY_TOKEN")
                        && hasSessionToken
                        && (accessKeyId == null || secretAccessKey == null)) {
                    throw new SandboxMountError(
                            "S3 mount environment credentials require a complete AWS_ACCESS_KEY_ID and "
                                    + "AWS_SECRET_ACCESS_KEY pair when a session token is provided.",
                            Map.of("mountType", type));
                }
            }
        }

        Set<String> rcloneRemotePrefixes = new LinkedHashSet<>();
        java.util.regex.Pattern rclone = java.util.regex.Pattern.compile(
                "^(RCLONE_CONFIG_.+)_(?:ACCESS_KEY_ID|SECRET_ACCESS_KEY|SESSION_TOKEN|SECURITY_TOKEN)$");
        for (String name : env.keySet()) {
            java.util.regex.Matcher matcher = rclone.matcher(name);
            if (matcher.matches()) {
                rcloneRemotePrefixes.add(matcher.group(1));
            }
        }
        for (String prefix : rcloneRemotePrefixes) {
            String accessKeyId = optionalCredentialString(env.get(prefix + "_ACCESS_KEY_ID"));
            String secretAccessKey = optionalCredentialString(env.get(prefix + "_SECRET_ACCESS_KEY"));
            boolean accessPairIsUnresolved =
                    unresolved.contains(prefix + "_ACCESS_KEY_ID") || unresolved.contains(prefix + "_SECRET_ACCESS_KEY");
            Map<String, Object> details = Map.of("mountType", type, "remote", prefix);
            if (!accessPairIsUnresolved) {
                assertCredentialPair(accessKeyId, secretAccessKey,
                        "Rclone remote environment credentials require both ACCESS_KEY_ID and "
                                + "SECRET_ACCESS_KEY when either is provided.",
                        details);
            }
            boolean hasSessionToken =
                    optionalCredentialString(env.get(prefix + "_SESSION_TOKEN")) != null
                            || optionalCredentialString(env.get(prefix + "_SECURITY_TOKEN")) != null;
            if (!accessPairIsUnresolved
                    && !unresolved.contains(prefix + "_SESSION_TOKEN")
                    && !unresolved.contains(prefix + "_SECURITY_TOKEN")
                    && hasSessionToken
                    && (accessKeyId == null || secretAccessKey == null)) {
                throw new SandboxMountError(
                        "Rclone remote environment credentials require a complete ACCESS_KEY_ID and "
                                + "SECRET_ACCESS_KEY pair when a session token is provided.",
                        details);
            }
        }
    }

    private static void assertCredentialPair(
            String accessKeyId, String secretAccessKey, String message, Map<String, Object> details) {
        if ((accessKeyId == null) != (secretAccessKey == null)) {
            throw new SandboxMountError(message, details);
        }
    }

    private static String optionalCredentialString(String value) {
        return value != null && !value.isEmpty() ? value : null;
    }

    private static boolean nonEmpty(Object value) {
        if (value instanceof String text) {
            return !text.isEmpty();
        }
        return value != null;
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

    /**
     * Refuses to resume a session whose mount authority cannot be rebuilt from a
     * current trusted manifest. Mirrors {@code assertMountCredentialsRebound},
     * checking in the same order:
     *
     * <ol>
     *   <li>the state is marked non-resumable (a privileged transition already
     *       touched provider state);</li>
     *   <li>credentials were redacted from persisted state and still need a trusted
     *       rebind;</li>
     *   <li>the session carries in-container mounts;</li>
     *   <li>the persisted mount topology was never rebound from a trusted
     *       manifest.</li>
     * </ol>
     *
     * <p>All four failures are {@code mount_config_invalid}: resuming is not a
     * repair path, the caller has to create a fresh sandbox from current
     * configuration.</p>
     */
    public static void assertMountCredentialsRebound(java.util.Map<String, Object> state, Manifest manifest) {
        if (state != null && Boolean.TRUE.equals(
                state.get(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY))) {
            throw new SandboxMountError(
                    "Sandbox session state contains non-resumable mount authority. Create a fresh "
                            + "sandbox from current trusted configuration.",
                    null,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        java.util.Set<String> paths = new java.util.LinkedHashSet<>(
                MountCredentialSanitizer.readCredentialPaths(state == null ? java.util.Map.of() : state));
        paths.addAll(LiveMountAuthority.pendingMountCredentialPaths(manifest));
        if (!paths.isEmpty()) {
            throw new SandboxMountError(
                    "Sandbox session state requires trusted mount credentials for these entry paths: "
                            + String.join(", ", paths)
                            + ". Resume it through the Runner with a current manifest that defines each mount.",
                    null,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        if (manifestHasInContainerMounts(manifest)) {
            throw new SandboxMountError(
                    "Sandbox session state with in-container mounts cannot be resumed safely. Create "
                            + "a fresh sandbox so mount helpers are recreated from current trusted "
                            + "configuration.",
                    null,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        java.util.Map<String, Object> mounts = mountsByLogicalPath(manifest);
        boolean requiresTrustedRebind = (LiveMountAuthority.isPersistedMountTopology(manifest)
                && !mounts.isEmpty())
                || mounts.values().stream().anyMatch(mount -> !configuredMountCredentialFields(
                        (Entry) mount).isEmpty());
        if (requiresTrustedRebind && !LiveMountAuthority.isTrustedCredentialRebound(manifest)) {
            throw new SandboxMountError(
                    "Persisted sandbox mount topology must be rebound from a current trusted manifest "
                            + "before resume.",
                    null,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
    }

    /**
     * State-level overload of {@link #assertMountCredentialsRebound(Map, Manifest)} for a rebuilt
     * state, whose redaction markers no longer exist: the JVM state has no provider map, so the
     * caller is expected to have validated the envelope before rebuilding. Mirrors the reference's
     * {@code assertMountCredentialsRebound(state)}.
     */
    public static void assertMountCredentialsRebound(SandboxSessionState state) {
        assertMountCredentialsRebound(Map.of(), state.manifest());
    }

    /** True when any mount target uses a strategy that runs inside the sandbox container. */
    public static boolean manifestHasInContainerMounts(Manifest manifest) {
        return manifest.mountTargets().stream()
                .anyMatch(target -> INSIDE_SANDBOX_STRATEGIES.contains(strategyType(target.entry())));
    }

    private static java.util.Map<String, Object> mountsByLogicalPath(Manifest manifest) {
        java.util.Map<String, Object> mounts = new java.util.LinkedHashMap<>();
        for (ManifestMountTarget target : manifest.mountTargets()) {
            mounts.put(target.logicalPath(), target.entry());
        }
        return mounts;
    }

    private static Map<String, Object> details(Entry entry, String mountPath) {
        return Map.of(
                "mountPath", mountPath == null ? "" : mountPath,
                "mountType", entry.type(),
                "mountStrategy", strategyType(entry),
                "credentialFields", configuredMountCredentialFields(entry));
    }

    /**
     * A credential file an entry points at, tagged with the field that names it.
     * Mirrors {@code MountCredentialFileReference}.
     *
     * @param field the field the path came from: {@code serviceAccountFile},
     *     {@code boxConfigFile}, {@code mountStrategy.pattern.configFilePath} or
     *     {@code environment.<NAME>}
     * @param path the referenced path
     */
    public record MountCredentialFileReference(String field, String path) {

        public MountCredentialFileReference {
            if (field == null || field.isBlank()) {
                throw new IllegalArgumentException("Mount credential file reference needs a field.");
            }
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("Mount credential file reference needs a path.");
            }
        }

        public Map<String, Object> toJson() {
            return Map.of("field", field, "path", path);
        }
    }

    /**
     * An effective path an entry occupies in the manifest, mirroring
     * {@code EffectiveManifestEntryPath}. {@code recursive} is true for sources
     * that materialize a whole tree ({@code local_dir}, {@code git_repo}).
     */
    public record EffectiveManifestEntryPath(String path, boolean recursive) {

        public EffectiveManifestEntryPath {
            if (path == null || path.isBlank()) {
                throw new IllegalArgumentException("Effective manifest entry path must be non-empty.");
            }
            path = io.agenticbox.sandbox.path.PosixPath.normalizePosixPath(path);
        }

        public static EffectiveManifestEntryPath of(Entry entry, String path) {
            return new EffectiveManifestEntryPath(path, isRecursiveSource(entry));
        }
    }

    /** True for entries whose materialization covers everything under their path. */
    public static boolean isRecursiveSource(Entry entry) {
        return entry != null && ("local_dir".equals(entry.type()) || "git_repo".equals(entry.type()));
    }

    /**
     * Merges the manifest's declared environment values under an explicit
     * environment map, explicit values winning. Mirrors
     * {@code mountEffectiveEnvironment}.
     */
    public static Map<String, String> effectiveEnvironment(Manifest manifest,
            Map<String, String> environment) {
        Map<String, String> merged = new java.util.LinkedHashMap<>();
        if (manifest != null) {
            for (Map.Entry<String, io.agenticbox.sandbox.manifest.Environment> entry
                    : manifest.environment().entrySet()) {
                io.agenticbox.sandbox.manifest.Environment value = entry.getValue();
                merged.put(entry.getKey(), value == null || value.value() == null ? "" : value.value());
            }
        }
        if (environment != null) {
            merged.putAll(environment);
        }
        return merged;
    }

    /**
     * Lists every credential file an entry references. Mirrors
     * {@code mountCredentialFileReferences}: three field positions are checked
     * directly, then credential-file environment names whose values are
     * non-blank are recorded as {@code environment.<NAME>}.
     *
     * <p>Field order is stable and duplicates collapse onto the first field that
     * names the same slot, exactly like the TypeScript map.</p>
     */
    public static List<MountCredentialFileReference> mountCredentialFileReferences(
            Manifest manifest, Entry entry, Map<String, String> environment) {
        Map<String, Object> record = io.agenticbox.sandbox.manifest.ManifestRecords.serializeEntry(entry);
        Map<String, Object> pattern = MountCredentialFields.strategyPattern(record.get("mountStrategy"));
        Map<String, String> credentialFiles = new java.util.LinkedHashMap<>();
        for (String field : List.of("serviceAccountFile", "boxConfigFile")) {
            Object value = record.get(field);
            if (value instanceof String text && !text.trim().isEmpty()) {
                credentialFiles.put(field, text);
            }
        }
        if (pattern != null && pattern.get("configFilePath") instanceof String configFile
                && !configFile.trim().isEmpty()) {
            credentialFiles.put("mountStrategy.pattern.configFilePath", configFile);
        }
        Map<String, String> credentialEnvironment = MountCredentialFields.credentialEnvironmentForEntry(
                record, effectiveEnvironment(manifest, environment));
        for (Map.Entry<String, String> entryValue : credentialEnvironment.entrySet()) {
            if (isMountCredentialFileEnvironmentName(entryValue.getKey())
                    && entryValue.getValue() != null && !entryValue.getValue().trim().isEmpty()) {
                credentialFiles.put("environment." + entryValue.getKey(), entryValue.getValue());
            }
        }
        List<MountCredentialFileReference> references = new ArrayList<>();
        for (Map.Entry<String, String> entryValue : credentialFiles.entrySet()) {
            references.add(new MountCredentialFileReference(entryValue.getKey(), entryValue.getValue()));
        }
        return references;
    }

    public static List<MountCredentialFileReference> mountCredentialFileReferences(
            Manifest manifest, Entry entry) {
        return mountCredentialFileReferences(manifest, entry, Map.of());
    }

    /**
     * Rejects credential files that resolve onto a path the manifest itself
     * serializes. Mirrors {@code validateMountCredentialFileEffectivePaths}.
     *
     * <p>A credential file that lands on a serialized entry would be written into
     * persisted session state, so this check runs before any provider side
     * effect. The reported field list is sorted, matching the TypeScript error
     * payload.</p>
     */
    public static void validateMountCredentialFileEffectivePaths(Entry entry, String mountPath,
            List<MountCredentialFileReference> credentialFiles,
            List<EffectiveManifestEntryPath> manifestEntries) {
        List<String> serializedFields = new ArrayList<>();
        for (MountCredentialFileReference reference : credentialFiles == null ? List.<MountCredentialFileReference>of()
                : credentialFiles) {
            boolean serialized = false;
            for (EffectiveManifestEntryPath candidate : manifestEntries == null
                    ? List.<EffectiveManifestEntryPath>of() : manifestEntries) {
                if (candidate.path().equals(reference.path())
                        || (candidate.recursive()
                                && io.agenticbox.sandbox.path.PosixPath.isUnderPosixPath(
                                        reference.path(), candidate.path()))) {
                    serialized = true;
                    break;
                }
            }
            if (serialized) {
                serializedFields.add(reference.field());
            }
        }
        if (serializedFields.isEmpty()) {
            return;
        }
        java.util.Collections.sort(serializedFields);
        throw new SandboxMountError(
                "Mount credential files cannot resolve to a serialized manifest entry.",
                Map.of(
                        "mountPath", mountPath == null ? "" : mountPath,
                        "mountType", entry.type(),
                        "credentialFields", serializedFields),
                io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
    }

    /**
     * What a mount path admitted for credential exposure. Mirrors
     * {@code MountCredentialExposureDecision}.
     */
    public record MountCredentialExposureDecision(
            boolean credentialExposureAcknowledged, boolean broadCredentialExposureAcknowledged) {
    }

    /** One SDK-owned in-container mount capability. Mirrors {@code InContainerMountCredentialCapability}. */
    public record InContainerMountCredentialCapability(
            List<String> strategyTypes,
            String provider,
            String patternType,
            List<String> mountScopedCredentialFields,
            List<String> broadCredentialFields,
            boolean enablesBroadCredentialDiscovery) {
    }

    private static final List<String> RCLONE_STRATEGY_TYPES =
            List.of("in_container", "e2b_cloud_bucket", "daytona_cloud_bucket");

    private static final List<InContainerMountCredentialCapability> IN_CONTAINER_CAPABILITIES = List.of(
            new InContainerMountCredentialCapability(RCLONE_STRATEGY_TYPES, "s3", "rclone",
                    List.of("accessKeyId", "secretAccessKey", "sessionToken"),
                    List.of("mountStrategy.credentialEnvironment", "mountStrategy.pattern.configFilePath"), true),
            new InContainerMountCredentialCapability(RCLONE_STRATEGY_TYPES, "r2", "rclone",
                    List.of("accessKeyId", "secretAccessKey"),
                    List.of("mountStrategy.credentialEnvironment", "mountStrategy.pattern.configFilePath"), true),
            new InContainerMountCredentialCapability(RCLONE_STRATEGY_TYPES, "gcs", "rclone",
                    List.of("accessId", "secretAccessKey", "serviceAccountCredentials", "accessToken"),
                    List.of("serviceAccountFile", "mountStrategy.credentialEnvironment",
                            "mountStrategy.pattern.configFilePath"), true),
            new InContainerMountCredentialCapability(RCLONE_STRATEGY_TYPES, "azure_blob", "rclone",
                    List.of("accountKey"),
                    List.of("identityClientId", "managedIdentity", "mountStrategy.credentialEnvironment",
                            "mountStrategy.pattern.configFilePath"), true),
            new InContainerMountCredentialCapability(RCLONE_STRATEGY_TYPES, "box", "rclone",
                    List.of("clientSecret", "accessToken", "token", "configCredentials"),
                    List.of("boxConfigFile", "mountStrategy.credentialEnvironment",
                            "mountStrategy.pattern.configFilePath"), false),
            new InContainerMountCredentialCapability(List.of("in_container"), "s3", "mountpoint",
                    List.of("accessKeyId", "secretAccessKey", "sessionToken"),
                    List.of("mountStrategy.credentialEnvironment"), true),
            new InContainerMountCredentialCapability(List.of("in_container"), "gcs", "mountpoint",
                    List.of("accessId", "secretAccessKey"), List.of(), false),
            new InContainerMountCredentialCapability(List.of("in_container"), "azure_blob", "fuse",
                    List.of("accountKey"), List.of("identityClientId", "managedIdentity"), true),
            new InContainerMountCredentialCapability(List.of("in_container"), "s3_files", "s3files",
                    List.of(),
                    List.of("workloadIdentity", "extraOptions", "config.extraOptions",
                            "mountStrategy.pattern.options.extraOptions"), true),
            new InContainerMountCredentialCapability(List.of("vercel_cloud_bucket"), "s3", null,
                    List.of("accessKeyId", "secretAccessKey", "sessionToken"),
                    List.of("mountStrategy.credentialEnvironment"), true),
            new InContainerMountCredentialCapability(List.of("blaxel_cloud_bucket"), "s3", null,
                    List.of("accessKeyId", "secretAccessKey", "sessionToken"), List.of(), false),
            new InContainerMountCredentialCapability(List.of("blaxel_cloud_bucket"), "r2", null,
                    List.of("accessKeyId", "secretAccessKey"), List.of(), false),
            new InContainerMountCredentialCapability(List.of("blaxel_cloud_bucket"), "gcs", null,
                    List.of("accessId", "secretAccessKey", "serviceAccountCredentials", "accessToken"),
                    List.of("serviceAccountFile"), false));

    /**
     * Validates credential exposure at the path a mount actually occupies.
     * Mirrors {@code validateMountCredentialBoundariesAtEffectivePath}: an
     * acknowledgement recorded for the declared mount path cannot cover a
     * different effective path, and an acknowledgement must be backed by an
     * SDK-owned capability.
     */
    public static MountCredentialExposureDecision validateMountCredentialBoundariesAtEffectivePath(
            Manifest manifest, String logicalPath, Entry entry, String effectivePath) {
        boolean[] effective = mountCredentialExposureAcknowledgement(manifest, effectivePath);
        String declaredPath = null;
        for (ManifestMountTarget target : manifest.mountTargets()) {
            if (target.logicalPath() != null && target.logicalPath().equals(logicalPath)) {
                declaredPath = target.mountPath();
                break;
            }
        }
        boolean[] declared = declaredPath == null
                ? new boolean[] {false, false}
                : mountCredentialExposureAcknowledgement(manifest, declaredPath);
        String[] authorities = {"mount_scoped", "broad"};
        for (int i = 0; i < authorities.length; i++) {
            if (declared[i] && !effective[i]) {
                throw new SandboxMountError(
                        "Mount credentials cannot be exposed to a helper inside a model-controlled sandbox "
                                + "because the effective mount path does not match the trusted exact-path "
                                + "acknowledgement.",
                        Map.of(
                                "mountType", entry.type(),
                                "mountStrategy", strategyType(entry),
                                "credentialAuthority", authorities[i]),
                        io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
            }
        }
        if (effective[0] || effective[1]) {
            InContainerMountCredentialCapability capability = inContainerMountCredentialCapability(entry);
            Map<String, Object> details = withNullable(
                    Map.of("mountType", entry.type(), "mountStrategy", strategyType(entry)),
                    "mountProvider", sdkOwnedMountProvider(entry),
                    "mountPattern", resolvedInContainerMountPatternType(entry));
            if (capability == null) {
                throw new SandboxMountError(
                        "Credential-bearing in-container mounts require an SDK-supported strategy, provider, "
                                + "mount type, and pattern combination before exposure can be acknowledged.",
                        withNullable(details, "mountProvider", sdkOwnedMountProvider(entry),
                                "mountPattern", resolvedInContainerMountPatternType(entry)),
                        io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
            }
            validateAcknowledgementSupportedByCapability(capability, effective, details);
        }
        recordValidatedEffectivePath(manifest, logicalPath, effectivePath);
        return new MountCredentialExposureDecision(effective[0] || effective[1], effective[1]);
    }

    /** Returns the effective path recorded for a logical mount path, or null. */
    public static String validatedMountEffectivePath(Manifest manifest, String logicalPath) {
        synchronized (VALIDATED_EFFECTIVE_PATHS) {
            Map<String, String> recorded = VALIDATED_EFFECTIVE_PATHS.get(manifest);
            return recorded == null ? null : recorded.get(logicalPath);
        }
    }

    private static final Map<Manifest, Map<String, String>> VALIDATED_EFFECTIVE_PATHS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static void recordValidatedEffectivePath(Manifest manifest, String logicalPath,
            String effectivePath) {
        String normalized = io.agenticbox.sandbox.path.PosixPath.normalizePosixPath(effectivePath);
        synchronized (VALIDATED_EFFECTIVE_PATHS) {
            Map<String, String> recorded = VALIDATED_EFFECTIVE_PATHS.computeIfAbsent(
                    manifest, ignored -> new java.util.LinkedHashMap<>());
            recorded.put(logicalPath, normalized);
        }
    }

    private static boolean[] mountCredentialExposureAcknowledgement(Manifest manifest, String mountPath) {
        return new boolean[] {
                manifest.acknowledgesInContainerMountCredentialExposure(mountPath, "mount_scoped"),
                manifest.acknowledgesInContainerMountCredentialExposure(mountPath, "broad")};
    }

    private static InContainerMountCredentialCapability inContainerMountCredentialCapability(Entry entry) {
        String strategy = strategyType(entry);
        String provider = sdkOwnedMountProvider(entry);
        if (provider == null) {
            return null;
        }
        String patternType = resolvedInContainerMountPatternType(entry);
        for (InContainerMountCredentialCapability capability : IN_CONTAINER_CAPABILITIES) {
            if (capability.strategyTypes().contains(strategy)
                    && capability.provider().equals(provider)
                    && java.util.Objects.equals(capability.patternType(), patternType)) {
                return capability;
            }
        }
        return null;
    }

    private static String sdkOwnedMountProvider(Entry entry) {
        if (entry == null || "mount".equals(entry.type())) {
            return null;
        }
        if (entry instanceof io.agenticbox.sandbox.entries.TypedMount typed) {
            String provider = typed.provider();
            try {
                String sdkProvider = TypedMountConfig.typedMountProviderConfig(entry).provider();
                return provider == null || provider.equals(sdkProvider) ? sdkProvider : null;
            } catch (RuntimeException ignored) {
                return provider;
            }
        }
        return null;
    }

    private static String resolvedInContainerMountPatternType(Entry entry) {
        io.agenticbox.sandbox.entries.MountStrategy strategy = mountStrategy(entry);
        if (strategy != null && strategy.patternType() != null) {
            return strategy.patternType();
        }
        String strategyType = strategyType(entry);
        if ("e2b_cloud_bucket".equals(strategyType) || "daytona_cloud_bucket".equals(strategyType)) {
            return "rclone";
        }
        if (!"in_container".equals(strategyType)) {
            return null;
        }
        return switch (entry.type()) {
            case "s3_files_mount" -> "s3files";
            case "s3_mount", "r2_mount", "gcs_mount", "azure_blob_mount", "box_mount" -> "rclone";
            default -> null;
        };
    }

    private static io.agenticbox.sandbox.entries.MountStrategy mountStrategy(Entry entry) {
        if (entry instanceof io.agenticbox.sandbox.entries.MountEntry mount) {
            return mount.mountStrategy();
        }
        if (entry instanceof io.agenticbox.sandbox.entries.TypedMount typed) {
            return typed.mountStrategy();
        }
        return null;
    }

    private static void validateAcknowledgementSupportedByCapability(
            InContainerMountCredentialCapability capability, boolean[] acknowledgement,
            Map<String, Object> details) {
        if (acknowledgement[0] && capability.mountScopedCredentialFields().isEmpty()) {
            throw new SandboxMountError(
                    "The selected in-container mount capability does not support mount-scoped credential "
                            + "exposure acknowledgement.",
                    details,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
        if (acknowledgement[1]
                && capability.broadCredentialFields().isEmpty()
                && !capability.enablesBroadCredentialDiscovery()) {
            throw new SandboxMountError(
                    "The selected in-container mount capability does not support broad credential exposure "
                            + "acknowledgement.",
                    details,
                    io.agenticbox.sandbox.error.SandboxErrorCode.MOUNT_CONFIG_INVALID);
        }
    }

    private static Map<String, Object> withNullable(Map<String, Object> details, String key, Object value,
            String key2, Object value2) {
        Map<String, Object> merged = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : details.entrySet()) {
            if (entry.getValue() != null) {
                merged.put(entry.getKey(), entry.getValue());
            }
        }
        if (value != null) {
            merged.put(key, value);
        }
        if (value2 != null) {
            merged.put(key2, value2);
        }
        return merged;
    }

    /**
     * Resolves every environment entry, validates the resolved values against
     * mount credential boundaries, and returns a manifest holding the resolved
     * values. Mirrors {@code resolveAndValidateMountEnvironment}; the
     * TypeScript signature is async because environment resolution may be
     * async, the JVM resolvers are synchronous.
     */
    public static Manifest resolveAndValidateMountEnvironment(Manifest manifest) {
        boolean hasEnvironmentCredentialMount = manifest.mountTargets().stream()
                .anyMatch(target -> MountCredentialFields.ENVIRONMENT_CREDENTIAL_STRATEGIES
                        .contains(strategyType(target.entry())));
        if (!hasEnvironmentCredentialMount) {
            return io.agenticbox.sandbox.manifest.ManifestCopies.cloneManifest(manifest);
        }
        Map<String, String> resolved = manifest.resolveEnvironment(Map.of());
        Map<String, Object> resolvedForValidation = new java.util.LinkedHashMap<>(resolved);
        validateMountEnvironmentCredentialBoundaries(manifest, resolvedForValidation);
        Manifest.Builder builder = manifest.toBuilder();
        for (Map.Entry<String, io.agenticbox.sandbox.manifest.Environment> entry
                : manifest.environment().entrySet()) {
            io.agenticbox.sandbox.manifest.Environment original = entry.getValue();
            String value = resolved.getOrDefault(entry.getKey(), "");
            builder.putEnvironment(entry.getKey(), new io.agenticbox.sandbox.manifest.Environment(
                    value, null, original != null && original.ephemeral(),
                    original == null ? null : original.description()));
        }
        return builder.build();
    }
}
