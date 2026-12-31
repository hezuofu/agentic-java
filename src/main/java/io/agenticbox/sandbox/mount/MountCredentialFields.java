package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.error.SandboxMountConfigError;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Credential field detection, nested field access and environment-credential selection for mount
 * entries. Mirrors the corresponding helpers in {@code sandbox/mountSecurity.ts}
 * ({@code configuredMountCredentialFields}, {@code strategyFieldContainsCredentials},
 * {@code readNestedField / deleteNestedField}, {@code mountCredentialEnvironmentForEntry}).
 */
public final class MountCredentialFields {

    /** Direct credential fields per mount type, flattened. */
    public static final Set<String> DIRECT_CREDENTIAL_FIELDS = Set.of(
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

    /** Nested strategy fields that may carry credentials. */
    public static final List<String> STRATEGY_CREDENTIAL_FIELDS = List.of(
        "mountStrategy.driverOptions",
        "mountStrategy.credentialEnvironment",
        "mountStrategy.pattern.configFilePath",
        "mountStrategy.pattern.args",
        "mountStrategy.pattern.extraArgs",
        "mountStrategy.pattern.command",
        "mountStrategy.pattern.options.extraOptions"
    );

    static final Set<String> INSIDE_SANDBOX_STRATEGIES = Set.of(
        "in_container", "e2b_cloud_bucket", "daytona_cloud_bucket",
        "vercel_cloud_bucket", "blaxel_cloud_bucket"
    );

    static final Set<String> ENVIRONMENT_CREDENTIAL_STRATEGIES = Set.of(
        "in_container", "e2b_cloud_bucket", "daytona_cloud_bucket", "vercel_cloud_bucket"
    );

    static final List<String> S3_MOUNT_ENVIRONMENT_NAMES = List.of(
        "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_SECURITY_TOKEN",
        "AWS_PROFILE", "AWS_SHARED_CREDENTIALS_FILE", "AWS_CONFIG_FILE", "AWS_ROLE_ARN",
        "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI",
        "AWS_CONTAINER_CREDENTIALS_FULL_URI", "AWS_CONTAINER_AUTHORIZATION_TOKEN",
        "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE"
    );

    static final List<String> S3_MOUNT_BROAD_ENVIRONMENT_NAMES = List.of(
        "AWS_PROFILE", "AWS_SHARED_CREDENTIALS_FILE", "AWS_CONFIG_FILE", "AWS_SDK_LOAD_CONFIG",
        "AWS_ROLE_ARN", "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_ROLE_SESSION_NAME",
        "AWS_CONTAINER_CREDENTIALS_RELATIVE_URI", "AWS_CONTAINER_CREDENTIALS_FULL_URI",
        "AWS_CONTAINER_AUTHORIZATION_TOKEN", "AWS_CONTAINER_AUTHORIZATION_TOKEN_FILE"
    );

    static final List<String> GCS_MOUNT_ENVIRONMENT_NAMES = List.of(
        "GOOGLE_APPLICATION_CREDENTIALS", "GOOGLE_CLOUD_PROJECT", "CLOUDSDK_CORE_PROJECT"
    );

    private static final Pattern VFS_CACHE_MODE = Pattern.compile("^--vfs-cache-mode=(.+)$");
    private static final Set<String> VFS_CACHE_MODES = Set.of("off", "minimal", "writes", "full");

    private MountCredentialFields() {}

    /** Credential fields configured on the entry, mirroring {@code configuredMountCredentialFields}. */
    public static List<String> configuredFields(Map<String, Object> entry) {
        Set<String> configured = new TreeSet<>();
        for (String field : DIRECT_CREDENTIAL_FIELDS) {
            if (entry.get(field) != null) {
                configured.add(field);
            }
        }
        for (String field : STRATEGY_CREDENTIAL_FIELDS) {
            Object value = readNestedField(entry, field);
            if (value != null && fieldContainsCredentials(field, value)) {
                configured.add(field);
            }
        }
        Object config = entry.get("config");
        if (config instanceof Map<?, ?> configMap && !configMap.isEmpty()
            && MountAuthorityAnalyzer.mountRecordHasOpaqueConfig(entry)
            && fieldContainsCredentials("config", config)) {
            // 与 TS 的 mountConfigContainsOpaqueFields 一致：`type: mount` 的非空 config 一律算凭据；
            // 类型化挂载只有在 config 出现 provider 拓扑之外的字段时才算（拓扑内的字段是 SDK 自有的）。
            configured.add("config");
        }
        if ("s3_files_mount".equals(stringOf(entry.get("type")))) {
            for (String field : List.of("extraOptions", "config.extraOptions")) {
                Object value = readNestedField(entry, field);
                if (value != null && fieldContainsCredentials(field, value)) {
                    configured.add(field);
                }
            }
        }
        if ("mount".equals(stringOf(entry.get("type")))
            && INSIDE_SANDBOX_STRATEGIES.contains(strategyType(entry))
            && entry.get("source") != null) {
            configured.add("source");
        }
        return List.copyOf(configured);
    }

    /** True when the nested strategy value must be treated as credential bearing. */
    public static boolean fieldContainsCredentials(String field, Object value) {
        if ("mountStrategy.pattern.args".equals(field) || "mountStrategy.pattern.extraArgs".equals(field)) {
            return !isCredentialFreeRcloneArgumentList(value);
        }
        if (value instanceof List<?> list) {
            return !list.isEmpty();
        }
        if (value instanceof Map<?, ?> map) {
            return !map.isEmpty();
        }
        if (value instanceof String text) {
            return !text.isBlank();
        }
        return field.endsWith("configFilePath") || value != null;
    }

    /** rclone arguments that only tune the VFS cache are safe to persist. */
    static boolean isCredentialFreeRcloneArgumentList(Object value) {
        if (!(value instanceof List<?> list)) {
            return false;
        }
        List<String> args = new ArrayList<>(list.size());
        for (Object item : list) {
            if (!(item instanceof String text)) {
                return false;
            }
            args.add(text);
        }
        for (int index = 0; index < args.size(); index++) {
            String argument = args.get(index);
            if ("--vfs-cache-mode".equals(argument)) {
                String mode = index + 1 < args.size() ? args.get(index + 1) : "";
                if (!VFS_CACHE_MODES.contains(mode)) {
                    return false;
                }
                index++;
                continue;
            }
            Matcher matcher = VFS_CACHE_MODE.matcher(argument);
            if (matcher.matches() && VFS_CACHE_MODES.contains(matcher.group(1))) {
                continue;
            }
            return false;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public static Object readNestedField(Map<String, Object> record, String field) {
        Object current = record;
        for (String segment : field.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return null;
            }
            current = ((Map<String, Object>) map).get(segment);
        }
        return current;
    }

    /**
     * Deep mutable copy: nested maps become {@link LinkedHashMap}s and lists become
     * {@link java.util.ArrayList}s. Persisted records arrive from Jackson (mutable) or from callers and
     * fixtures that may hand over {@code Map.of(...)}; redaction deletes keys in place, so it needs a
     * writable tree either way.
     */
    public static Map<String, Object> mutableCopy(Map<?, ?> map) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> item : map.entrySet()) {
            copy.put(String.valueOf(item.getKey()), mutableValue(item.getValue()));
        }
        return copy;
    }

    private static Object mutableValue(Object value) {
        if (value instanceof Map<?, ?> nested) {
            return mutableCopy(nested);
        }
        if (value instanceof List<?> items) {
            List<Object> copy = new ArrayList<>(items.size());
            for (Object item : items) {
                copy.add(mutableValue(item));
            }
            return copy;
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static void deleteNestedField(Map<String, Object> record, String field) {
        String[] segments = field.split("\\.");
        Map<String, Object> current = record;
        for (int i = 0; i < segments.length - 1; i++) {
            Object next = current.get(segments[i]);
            if (!(next instanceof Map<?, ?>)) {
                return;
            }
            current = (Map<String, Object>) next;
        }
        current.remove(segments[segments.length - 1]);
    }

    public static boolean looksLikeMount(Map<String, Object> entry) {
        String type = stringOf(entry.get("type"));
        return "mount".equals(type) || type.endsWith("_mount") || entry.containsKey("mountStrategy");
    }

    public static String strategyType(Map<String, Object> entry) {
        Object strategy = entry.get("mountStrategy");
        if (strategy instanceof Map<?, ?> strategyMap) {
            String type = stringOf(strategyMap.get("type"));
            return type == null || type.isBlank() ? "<unknown>" : type;
        }
        return "<unknown>";
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> strategyPattern(Object mountStrategy) {
        if (!(mountStrategy instanceof Map<?, ?> strategyMap)) {
            return null;
        }
        Object pattern = ((Map<String, Object>) strategyMap).get("pattern");
        if (!(pattern instanceof Map<?, ?> patternMap)) {
            return null;
        }
        return (Map<String, Object>) patternMap;
    }

    /** Mirrors {@code mountUsesRcloneEnvironment}. */
    public static boolean usesRcloneEnvironment(Map<String, Object> entry) {
        String strategyType = strategyType(entry);
        if ("vercel_cloud_bucket".equals(strategyType)) {
            return false;
        }
        if ("e2b_cloud_bucket".equals(strategyType) || "daytona_cloud_bucket".equals(strategyType)) {
            return true;
        }
        Map<String, Object> pattern = strategyPattern(entry.get("mountStrategy"));
        if (pattern != null && pattern.get("type") != null) {
            return "rclone".equals(pattern.get("type"));
        }
        String type = stringOf(entry.get("type"));
        return "in_container".equals(strategyType)
            && ("s3_mount".equals(type) || "r2_mount".equals(type) || "gcs_mount".equals(type)
                || "azure_blob_mount".equals(type) || "box_mount".equals(type));
    }

    /**
     * Environment variables that act as credentials for this entry, mirroring
     * {@code mountCredentialEnvironmentForEntry}. Returns an empty map when the entry is not a mount
     * or its strategy does not consume environment credentials.
     */
    public static Map<String, String> credentialEnvironmentForEntry(
        Map<String, Object> entry, Map<String, String> environment
    ) {
        if (!looksLikeMount(entry)) {
            return Map.of();
        }
        if (!ENVIRONMENT_CREDENTIAL_STRATEGIES.contains(strategyType(entry))) {
            return Map.of();
        }
        Map<String, String> env = environment == null ? Map.of() : environment;
        Set<String> names = new LinkedHashSet<>();
        boolean rclone = usesRcloneEnvironment(entry);
        if (rclone) {
            for (String name : env.keySet()) {
                if ("RCLONE_CONFIG".equals(name) || name.startsWith("RCLONE_CONFIG_")) {
                    names.add(name);
                }
            }
        }
        String type = stringOf(entry.get("type"));
        boolean usesS3Pair = isNonEmpty(entry.get("accessKeyId")) && isNonEmpty(entry.get("secretAccessKey"));
        boolean usesS3Environment = ((!usesS3Pair || rclone)
                && S3_MOUNT_ENVIRONMENT_NAMES.stream().anyMatch(env::containsKey))
            || S3_MOUNT_BROAD_ENVIRONMENT_NAMES.stream().anyMatch(env::containsKey);
        if (("s3_mount".equals(type) || "r2_mount".equals(type) || "s3_files_mount".equals(type))
            && usesS3Environment) {
            List<String> environmentNames = usesS3Pair && !rclone
                ? S3_MOUNT_BROAD_ENVIRONMENT_NAMES
                : S3_MOUNT_ENVIRONMENT_NAMES;
            names.addAll(environmentNames);
        }
        boolean usesGcsEntryCredentials = isNonEmpty(entry.get("accessId"))
            || isNonEmpty(entry.get("serviceAccountCredentials"))
            || isNonEmpty(entry.get("serviceAccountFile"))
            || isNonEmpty(entry.get("accessToken"));
        if ("gcs_mount".equals(type)
            && (!usesGcsEntryCredentials || rclone)
            && env.containsKey("GOOGLE_APPLICATION_CREDENTIALS")) {
            names.addAll(GCS_MOUNT_ENVIRONMENT_NAMES);
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String name : names) {
            if (env.containsKey(name)) {
                result.put(name, env.get(name));
            }
        }
        return result;
    }

    /** Reads environment values from a persisted record form ({@code {value: string}} or plain string). */
    public static Map<String, String> rawEnvironment(Object rawEnvironment) {
        if (!(rawEnvironment instanceof Map<?, ?> envMap)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : envMap.entrySet()) {
            Object value = entry.getValue();
            if (value instanceof String text) {
                result.put(String.valueOf(entry.getKey()), text);
            } else if (value instanceof Map<?, ?> valueMap
                && valueMap.get("value") instanceof String text) {
                result.put(String.valueOf(entry.getKey()), text);
            }
        }
        return result;
    }

    static String stringOf(Object value) {
        return value instanceof String text ? text : "";
    }

    static boolean isNonEmpty(Object value) {
        return value instanceof String text ? !text.isBlank() : value != null;
    }
}
