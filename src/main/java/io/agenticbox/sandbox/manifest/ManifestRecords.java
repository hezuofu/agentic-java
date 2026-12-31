package io.agenticbox.sandbox.manifest;

import io.agenticbox.sandbox.entries.AzureBlobMountEntry;
import io.agenticbox.sandbox.entries.BoxMountEntry;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.GCSMountEntry;
import io.agenticbox.sandbox.entries.GitRepoEntry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.LocalFileEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.R2MountEntry;
import io.agenticbox.sandbox.entries.S3FilesMountEntry;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.mount.LiveMountAuthority;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.permissions.Permissions;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manifest ⇄ persisted-record conversion. Mirrors {@code serializeManifestRecord} and
 * {@code deserializeManifest} in {@code sandboxes/shared/manifestPersistence.ts}.
 *
 * <p>Persistence rules copied from TS:
 *
 * <ul>
 *   <li>mount credentials are stripped before writing (the trusted manifest rebinds them on resume);</li>
 *   <li>host paths of path grants are stripped, because a native host path is machine-specific;</li>
 *   <li>exposure-policy keys are refused on read — only a trusted in-memory manifest may define them;</li>
 *   <li>a manifest read back from a record is marked as persisted topology, so resume later demands a
 *       trusted manifest instead of silently trusting it.</li>
 * </ul>
 *
 * <p>The reverse direction cannot restore everything: in-container credential-exposure acknowledgements
 * live in {@code Manifest} as transient sets and are not serialized, so a deserialized manifest has none
 * of them. That is the conservative direction (nothing is acknowledged), and {@link #fromRecord} says so
 * on the returned object's record via {@link #deserialize} rather than faking the flags.
 */
public final class ManifestRecords {

    private ManifestRecords() {
    }

    /** Serialized manifest plus the logical paths whose credentials were redacted. */
    public record SerializedManifest(Map<String, Object> record, List<String> credentialPaths) {
        public SerializedManifest {
            record = record == null ? Map.of() : Map.copyOf(record);
            credentialPaths = credentialPaths == null ? List.of() : List.copyOf(credentialPaths);
        }
    }

    /** Serializes a manifest, stripping mount credentials and path-grant host paths. */
    public static SerializedManifest serialize(Manifest manifest) {
        if (manifest == null) {
            throw new SandboxMountConfigError("a sandbox manifest is required for persistence", null);
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", manifest.version());
        record.put("root", manifest.root());
        record.put("entries", serializeEntries(manifest.entries()));
        record.put("environment", serializeEnvironment(manifest.environment()));
        record.put("users", serializeUsers(manifest.users()));
        record.put("groups", serializeGroups(manifest.groups()));
        record.put("extraPathGrants", serializeGrants(manifest.extraPathGrants()));
        record.put("remoteMountCommandAllowlist",
            new ArrayList<>(manifest.remoteMountCommandAllowlist()));

        MountCredentialSanitizer.SanitizeResult sanitized = MountCredentialSanitizer.sanitizeRecord(record);
        return new SerializedManifest(sanitized.record(), sanitized.credentialPaths());
    }

    /**
     * Rebuilds a manifest from a persisted record, stripping any credential that slipped through and
     * marking the result as persisted topology.
     */
    public static Manifest deserialize(Map<String, Object> record) {
        MountCredentialSanitizer.SanitizeResult sanitized =
            MountCredentialSanitizer.sanitizeRecord(record == null ? Map.of() : record);
        Map<String, Object> safe = sanitized.record();
        Manifest manifest = Manifest.builder()
            .version(intOf(safe.get("version"), 1))
            .root(stringOf(safe.get("root"), "/workspace"))
            .entries(deserializeEntries(mapOf(safe.get("entries"))))
            .environment(deserializeEnvironment(mapOf(safe.get("environment"))))
            .users(deserializeUsers(listOf(safe.get("users"))))
            .groups(deserializeGroups(listOf(safe.get("groups"))))
            .extraPathGrants(deserializeGrants(listOf(safe.get("extraPathGrants"))))
            .remoteMountCommandAllowlist(stringList(listOf(safe.get("remoteMountCommandAllowlist"))))
            .build();
        LiveMountAuthority.recordPersistedMountTopology(manifest);
        LiveMountAuthority.recordPendingMountCredentialPaths(manifest, sanitized.credentialPaths());
        return manifest;
    }

    // ---------------------------------------------------------------- entries

    static Map<String, Object> serializeEntries(Map<String, Entry> entries) {
        Map<String, Object> record = new LinkedHashMap<>();
        if (entries == null) {
            return record;
        }
        for (Map.Entry<String, Entry> entry : entries.entrySet()) {
            record.put(entry.getKey(), serializeEntry(entry.getValue()));
        }
        return record;
    }

    /**
     * The persisted record form of a single entry.
     *
     * <p>Public because mount security reuses it as the canonical field view of an
     * entry: the credential readers in {@code MountCredentialFields} operate on
     * records, and rebuilding a second, partial map elsewhere would let the two
     * views drift apart.</p>
     */
    public static Map<String, Object> serializeEntry(Entry entry) {
        if (entry == null) {
            throw new SandboxMountConfigError("manifest entries must not be null", null);
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("type", entry.type());
        if (entry.description() != null) {
            record.put("description", entry.description());
        }
        if (entry.ephemeral()) {
            record.put("ephemeral", true);
        }
        if (entry.group() != null) {
            record.put("group", entry.group());
        }
        if (entry instanceof DirEntry dir) {
            record.put("children", serializeEntries(dir.children()));
            return record;
        }
        if (entry instanceof FileEntry file) {
            record.put("content", file.bytes() != null
                    ? serializedBase64Content(file.bytes())
                    : file.content());
            return record;
        }
        if (entry instanceof LocalDirEntry localDir) {
            record.put("src", localDir.src());
            return record;
        }
        if (entry instanceof LocalFileEntry localFile) {
            record.put("src", localFile.src());
            return record;
        }
        if (entry instanceof GitRepoEntry git) {
            putIfNotNull(record, "host", git.host());
            putIfNotNull(record, "repo", git.repo());
            putIfNotNull(record, "ref", git.ref());
            putIfNotNull(record, "subpath", git.subpath());
            return record;
        }
        if (entry instanceof MountEntry mount) {
            putIfNotNull(record, "source", mount.source());
            putIfNotNull(record, "mountPath", mount.mountPath());
            putIfNotNull(record, "readOnly", mount.readOnly());
            putIfNotNull(record, "provider", mount.provider());
            putStrategy(record, mount.mountStrategy());
            if (!mount.config().isEmpty()) {
                record.put("config", new LinkedHashMap<>(mount.config()));
            }
            record.putAll(mount.fields());
            return record;
        }
        putTypedMount(record, entry);
        return record;
    }

    private static void putTypedMount(Map<String, Object> record, Entry entry) {
        String source;
        String mountPath;
        Boolean readOnly;
        MountStrategy strategy;
        if (entry instanceof S3MountEntry s3) {
            source = s3.source(); mountPath = s3.mountPath(); readOnly = s3.readOnly(); strategy = s3.mountStrategy();
            putIfNotNull(record, "bucket", s3.bucket());
            putIfNotNull(record, "prefix", s3.prefix());
            putIfNotNull(record, "region", s3.region());
            putIfNotNull(record, "endpointUrl", s3.endpointUrl());
            putIfNotNull(record, "s3Provider", s3.s3Provider());
            putIfNotNull(record, "accessKeyId", s3.accessKeyId());
            putIfNotNull(record, "secretAccessKey", s3.secretAccessKey());
            putIfNotNull(record, "sessionToken", s3.sessionToken());
        } else if (entry instanceof GCSMountEntry gcs) {
            source = gcs.source(); mountPath = gcs.mountPath(); readOnly = gcs.readOnly(); strategy = gcs.mountStrategy();
            putIfNotNull(record, "bucket", gcs.bucket());
            putIfNotNull(record, "prefix", gcs.prefix());
            putIfNotNull(record, "region", gcs.region());
            putIfNotNull(record, "endpointUrl", gcs.endpointUrl());
            putIfNotNull(record, "accessId", gcs.accessId());
            putIfNotNull(record, "secretAccessKey", gcs.secretAccessKey());
            putIfNotNull(record, "serviceAccountCredentials", gcs.serviceAccountCredentials());
            putIfNotNull(record, "serviceAccountFile", gcs.serviceAccountFile());
            putIfNotNull(record, "accessToken", gcs.accessToken());
        } else if (entry instanceof R2MountEntry r2) {
            source = r2.source(); mountPath = r2.mountPath(); readOnly = r2.readOnly(); strategy = r2.mountStrategy();
            putIfNotNull(record, "bucket", r2.bucket());
            putIfNotNull(record, "prefix", r2.prefix());
            putIfNotNull(record, "accountId", r2.accountId());
            putIfNotNull(record, "customDomain", r2.customDomain());
            putIfNotNull(record, "accessKeyId", r2.accessKeyId());
            putIfNotNull(record, "secretAccessKey", r2.secretAccessKey());
        } else if (entry instanceof AzureBlobMountEntry azure) {
            source = azure.source(); mountPath = azure.mountPath(); readOnly = azure.readOnly(); strategy = azure.mountStrategy();
            putIfNotNull(record, "container", azure.container());
            putIfNotNull(record, "prefix", azure.prefix());
            putIfNotNull(record, "account", azure.account());
            putIfNotNull(record, "accountName", azure.accountName());
            putIfNotNull(record, "endpoint", azure.endpoint());
            putIfNotNull(record, "endpointUrl", azure.endpointUrl());
            putIfNotNull(record, "identityClientId", azure.identityClientId());
            putIfNotNull(record, "accountKey", azure.accountKey());
        } else if (entry instanceof BoxMountEntry box) {
            source = box.source(); mountPath = box.mountPath(); readOnly = box.readOnly(); strategy = box.mountStrategy();
            putIfNotNull(record, "path", box.path());
            putIfNotNull(record, "clientId", box.clientId());
            putIfNotNull(record, "clientSecret", box.clientSecret());
            putIfNotNull(record, "accessToken", box.accessToken());
            putIfNotNull(record, "token", box.token());
            putIfNotNull(record, "boxConfigFile", box.boxConfigFile());
            putIfNotNull(record, "configCredentials", box.configCredentials());
            putIfNotNull(record, "boxSubType", box.boxSubType());
            putIfNotNull(record, "rootFolderId", box.rootFolderId());
            putIfNotNull(record, "impersonate", box.impersonate());
            putIfNotNull(record, "ownedBy", box.ownedBy());
        } else if (entry instanceof S3FilesMountEntry files) {
            source = files.source(); mountPath = files.mountPath(); readOnly = files.readOnly(); strategy = files.mountStrategy();
            putIfNotNull(record, "fileSystemId", files.fileSystemId());
            putIfNotNull(record, "subpath", files.subpath());
            putIfNotNull(record, "mountTargetIp", files.mountTargetIp());
            putIfNotNull(record, "accessPoint", files.accessPoint());
            putIfNotNull(record, "region", files.region());
            if (files.extraOptions() != null && !files.extraOptions().isEmpty()) {
                record.put("extraOptions", new LinkedHashMap<>(files.extraOptions()));
            }
        } else {
            throw new SandboxMountConfigError("unsupported manifest entry type: " + entry.type(), null);
        }
        putIfNotNull(record, "source", source);
        putIfNotNull(record, "mountPath", mountPath);
        putIfNotNull(record, "readOnly", readOnly);
        putStrategy(record, strategy);
    }

    static Map<String, Entry> deserializeEntries(Map<String, Object> record) {
        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            if (!(entry.getValue() instanceof Map<?, ?> raw)) {
                throw new SandboxMountConfigError(
                    "persisted sandbox manifest entries must contain objects: " + entry.getKey(), null);
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> map = (Map<String, Object>) raw;
            entries.put(entry.getKey(), deserializeEntry(map));
        }
        return entries;
    }

    static Entry deserializeEntry(Map<String, Object> record) {
        String type = stringOf(record.get("type"), "");
        EntryCommon common = new EntryCommon(
            record.get("description") instanceof String description ? description : null,
            Boolean.TRUE.equals(record.get("ephemeral")),
            record.get("group") instanceof String group ? group : null,
            Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS);
        return switch (type) {
            case "dir" -> new DirEntry(common, deserializeEntries(mapOf(record.get("children"))));
            case "file" -> deserializeFileContent(common, record.get("content"));
            case "local_dir" -> new LocalDirEntry(common, stringOf(record.get("src"), ""));
            case "local_file" -> new LocalFileEntry(common, stringOf(record.get("src"), ""));
            case "git_repo" -> new GitRepoEntry(common,
                nullableString(record.get("host")), nullableString(record.get("repo")),
                nullableString(record.get("ref")), nullableString(record.get("subpath")));
            case "mount" -> new MountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("provider")), mapOf(record.get("config")), mountFields(record));
            case "s3_mount" -> new S3MountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("bucket")), nullableString(record.get("prefix")),
                nullableString(record.get("region")), nullableString(record.get("endpointUrl")),
                nullableString(record.get("s3Provider")), nullableString(record.get("accessKeyId")),
                nullableString(record.get("secretAccessKey")), nullableString(record.get("sessionToken")));
            case "gcs_mount" -> new GCSMountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("bucket")), nullableString(record.get("prefix")),
                nullableString(record.get("region")), nullableString(record.get("endpointUrl")),
                nullableString(record.get("accessId")), nullableString(record.get("secretAccessKey")),
                nullableString(record.get("serviceAccountCredentials")),
                nullableString(record.get("serviceAccountFile")), nullableString(record.get("accessToken")));
            case "r2_mount" -> new R2MountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("bucket")), nullableString(record.get("prefix")),
                nullableString(record.get("accountId")), nullableString(record.get("customDomain")),
                nullableString(record.get("accessKeyId")), nullableString(record.get("secretAccessKey")));
            case "azure_blob_mount" -> new AzureBlobMountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("container")), nullableString(record.get("prefix")),
                nullableString(record.get("account")), nullableString(record.get("accountName")),
                nullableString(record.get("endpoint")), nullableString(record.get("endpointUrl")),
                nullableString(record.get("identityClientId")), nullableString(record.get("accountKey")));
            case "box_mount" -> new BoxMountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("path")), nullableString(record.get("clientId")),
                nullableString(record.get("clientSecret")), nullableString(record.get("accessToken")),
                nullableString(record.get("token")), nullableString(record.get("boxConfigFile")),
                nullableString(record.get("configCredentials")), nullableString(record.get("boxSubType")),
                nullableString(record.get("rootFolderId")), nullableString(record.get("impersonate")),
                nullableString(record.get("ownedBy")));
            case "s3_files_mount" -> new S3FilesMountEntry(common,
                nullableString(record.get("source")), nullableString(record.get("mountPath")),
                readOnlyOf(record), strategyOf(record.get("mountStrategy")),
                nullableString(record.get("fileSystemId")), nullableString(record.get("subpath")),
                nullableString(record.get("mountTargetIp")), nullableString(record.get("accessPoint")),
                nullableString(record.get("region")), mapOf(record.get("extraOptions")));
            default -> throw new SandboxMountConfigError(
                "unsupported persisted manifest entry type: " + type, null);
        };
    }

    private static Map<String, Object> mountFields(Map<String, Object> record) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            String key = entry.getKey();
            if (key.equals("type") || key.equals("source") || key.equals("mountPath")
                || key.equals("readOnly") || key.equals("mountStrategy") || key.equals("provider")
                || key.equals("config") || key.equals("description") || key.equals("ephemeral")
                || key.equals("group") || key.equals("permissions")) {
                continue;
            }
            fields.put(key, entry.getValue());
        }
        return fields;
    }

    private static void putStrategy(Map<String, Object> record, MountStrategy strategy) {
        if (strategy == null) {
            return;
        }
        Map<String, Object> rendered = new LinkedHashMap<>();
        if (strategy.type() != null) {
            rendered.put("type", strategy.type());
        }
        if (strategy.config() != null) {
            rendered.putAll(strategy.config());
        }
        record.put("mountStrategy", rendered);
    }

    private static MountStrategy strategyOf(Object value) {
        if (!(value instanceof Map<?, ?> raw)) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            map.put(String.valueOf(entry.getKey()), entry.getValue());
        }
        String type = map.get("type") instanceof String text ? text : null;
        map.remove("type");
        return new MountStrategy(type, Map.copyOf(map));
    }

    // ----------------------------------------------------------- environment

    static Map<String, Object> serializeEnvironment(Map<String, Environment> environment) {
        Map<String, Object> record = new LinkedHashMap<>();
        if (environment == null) {
            return record;
        }
        for (Map.Entry<String, Environment> entry : environment.entrySet()) {
            Environment value = entry.getValue();
            if (value instanceof EnvValueReference reference) {
                // A reference is lookup metadata, not a value: persisting it keeps the key and lets a
                // trusted manifest rebind it, without writing anything secret.
                record.put(entry.getKey(), EnvValueReferences.serialize(reference));
                continue;
            }
            if (value.hasResolver()) {
                // A resolver is not a value: persisting the resolved secret would bake a credential
                // into session state, so resolver-backed entries are skipped entirely.
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("value", value.value());
            if (value.ephemeral()) {
                item.put("ephemeral", true);
            }
            if (value.description() != null) {
                item.put("description", value.description());
            }
            record.put(entry.getKey(), item);
        }
        return record;
    }

    static Map<String, Environment> deserializeEnvironment(Map<String, Object> record) {
        Map<String, Environment> environment = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : record.entrySet()) {
            Object raw = entry.getValue();
            if (raw instanceof String text) {
                environment.put(entry.getKey(), Environment.of(text));
            } else if (raw instanceof Map<?, ?> map && EnvValueReferences.isSerializedReference(map)) {
                @SuppressWarnings("unchecked")
                Map<String, Object> reference = (Map<String, Object>) map;
                environment.put(entry.getKey(), new PersistedEnvValueReference(reference));
            } else if (raw instanceof Map<?, ?> map) {
                Object value = map.get("value");
                environment.put(entry.getKey(), new Environment(
                    value instanceof String text ? text : "",
                    null,
                    Boolean.TRUE.equals(map.get("ephemeral")),
                    map.get("description") instanceof String description ? description : null));
            }
        }
        return environment;
    }

    // -------------------------------------------------------- users / groups

    static List<Object> serializeUsers(List<SandboxUser> users) {
        List<Object> record = new ArrayList<>();
        for (SandboxUser user : users) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", user.name());
            if (user.uid() != null) {
                item.put("uid", user.uid());
            }
            if (user.gid() != null) {
                item.put("gid", user.gid());
            }
            if (user.description() != null) {
                item.put("description", user.description());
            }
            record.add(item);
        }
        return record;
    }

    static List<SandboxUser> deserializeUsers(List<Object> records) {
        List<SandboxUser> users = new ArrayList<>();
        for (Object raw : records) {
            if (!(raw instanceof Map<?, ?> map)) {
                continue;
            }
            Object name = map.get("name");
            if (!(name instanceof String text) || text.isBlank()) {
                throw new SandboxMountConfigError("persisted sandbox users require a name", null);
            }
            users.add(new SandboxUser(text, intOrNull(map.get("uid")), intOrNull(map.get("gid")),
                map.get("description") instanceof String description ? description : null));
        }
        return users;
    }

    static List<Object> serializeGroups(List<SandboxGroup> groups) {
        List<Object> record = new ArrayList<>();
        for (SandboxGroup group : groups) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", group.name());
            if (group.gid() != null) {
                item.put("gid", group.gid());
            }
            if (group.description() != null) {
                item.put("description", group.description());
            }
            if (group.users() != null) {
                item.put("users", serializeUsers(group.users()));
            }
            record.add(item);
        }
        return record;
    }

    static List<SandboxGroup> deserializeGroups(List<Object> records) {
        List<SandboxGroup> groups = new ArrayList<>();
        for (Object raw : records) {
            if (!(raw instanceof Map<?, ?> map)) {
                continue;
            }
            Object name = map.get("name");
            if (!(name instanceof String text) || text.isBlank()) {
                throw new SandboxMountConfigError("persisted sandbox groups require a name", null);
            }
            groups.add(new SandboxGroup(text, intOrNull(map.get("gid")),
                map.get("description") instanceof String description ? description : null,
                map.containsKey("users")
                    ? deserializeUsers(listOf(map.get("users")))
                    : null));
        }
        return groups;
    }

    // -------------------------------------------------------- path grants

    /**
     * Serializes grants without their native host path: the host side of a grant is machine-specific and
     * is rebound from current trusted configuration on resume.
     */
    static List<Object> serializeGrants(List<io.agenticbox.sandbox.pathgrants.SandboxPathGrant> grants) {
        List<Object> record = new ArrayList<>();
        for (io.agenticbox.sandbox.pathgrants.SandboxPathGrant grant : grants) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("path", grant.path());
            if (grant.readOnly()) {
                item.put("readOnly", true);
            }
            if (grant.description() != null && !grant.description().isEmpty()) {
                item.put("description", grant.description());
            }
            record.add(item);
        }
        return record;
    }

    static List<SandboxPathGrantInit> deserializeGrants(List<Object> records) {
        List<SandboxPathGrantInit> grants = new ArrayList<>();
        for (Object raw : records) {
            if (!(raw instanceof Map<?, ?> map)) {
                continue;
            }
            Object path = map.get("path");
            if (!(path instanceof String text) || text.isBlank()) {
                throw new SandboxMountConfigError("persisted sandbox path grants require a path", null);
            }
            grants.add(new SandboxPathGrantInit(text, null, Boolean.TRUE.equals(map.get("readOnly")),
                map.get("description") instanceof String description ? description : null));
        }
        return grants;
    }

    // ------------------------------------------------------------- helpers

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        return Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> listOf(Object value) {
        if (value instanceof List<?> list) {
            return (List<Object>) list;
        }
        return List.of();
    }

    private static List<String> stringList(List<Object> values) {
        List<String> result = new ArrayList<>();
        for (Object value : values) {
            if (value instanceof String text) {
                result.add(text);
            }
        }
        return result;
    }

    private static String stringOf(Object value, String fallback) {
        return value instanceof String text ? text : fallback;
    }

    /** Persists binary file content as {@code {type:'base64', data:...}}, as the reference does. */
    private static Map<String, Object> serializedBase64Content(byte[] bytes) {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "base64");
        content.put("data", java.util.Base64.getEncoder().encodeToString(bytes));
        return content;
    }

    /** Reads either a plain text content string or the base64 form back into a file entry. */
    private static FileEntry deserializeFileContent(EntryCommon common, Object value) {
        if (value instanceof String text) {
            return new FileEntry(common, text);
        }
        if (value instanceof Map<?, ?> map && "base64".equals(map.get("type"))
                && map.get("data") instanceof String data) {
            return FileEntry.binary(common, java.util.Base64.getDecoder().decode(data));
        }
        throw new io.agenticbox.error.UserError(
                "Persisted file content must be a string or a base64 object");
    }

    private static String nullableString(Object value) {
        return value instanceof String text ? text : null;
    }

    /** Typed mounts default {@code readOnly} to false, matching the TS entry shape. */
    private static Boolean readOnlyOf(Map<String, Object> record) {
        Object value = record.get("readOnly");
        return value instanceof Boolean flag ? flag : Boolean.FALSE;
    }

    private static int intOf(Object value, int fallback) {
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static Integer intOrNull(Object value) {
        return value instanceof Number number ? number.intValue() : null;
    }

    private static void putIfNotNull(Map<String, Object> record, String key, Object value) {
        if (value != null) {
            record.put(key, value);
        }
    }
}
