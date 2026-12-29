package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.entries.AzureBlobMountEntry;
import io.agenticbox.sandbox.entries.BoxMountEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.GCSMountEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.entries.R2MountEntry;
import io.agenticbox.sandbox.entries.S3FilesMountEntry;
import io.agenticbox.sandbox.entries.S3MountEntry;
import io.agenticbox.sandbox.entries.TypedMount;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Renders a typed mount entry as the record shape the credential analysis in this package works on.
 *
 * <p>The TS module manipulates mounts as plain objects, so every credential helper
 * ({@code configuredMountCredentialFields}, {@code mountCredentialEnvironmentForEntry}, the mount
 * signatures) reads fields by name. The JVM side models mounts as records with getters instead, so the
 * live-authority layer needs this one-way projection to reuse those helpers. Keys follow the TS entry
 * shape so the two sides produce identical signatures.
 */
public final class MountEntryRecords {

    private MountEntryRecords() {
    }

    /** Returns true when the entry is a mount this class can project. */
    public static boolean isMount(Entry entry) {
        return entry instanceof MountEntry || entry instanceof TypedMount;
    }

    /**
     * Projects a mount entry into its record form. Returns an empty map for non-mount entries.
     */
    public static Map<String, Object> toRecord(Entry entry) {
        Map<String, Object> record = new LinkedHashMap<>();
        if (!isMount(entry)) {
            return record;
        }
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

        if (entry instanceof MountEntry mount) {
            putIfNotNull(record, "source", mount.source());
            putIfNotNull(record, "mountPath", mount.mountPath());
            putIfNotNull(record, "readOnly", mount.readOnly());
            putMountStrategy(record, mount.mountStrategy());
            putIfNotNull(record, "provider", mount.provider());
            if (!mount.config().isEmpty()) {
                record.put("config", new LinkedHashMap<>(mount.config()));
            }
            for (Map.Entry<String, Object> field : mount.fields().entrySet()) {
                if (field.getValue() != null) {
                    record.put(field.getKey(), field.getValue());
                }
            }
            return record;
        }

        TypedMount mount = (TypedMount) entry;
        putIfNotNull(record, "source", sourceOf(mount));
        putIfNotNull(record, "mountPath", mount.mountPath());
        putIfNotNull(record, "readOnly", mount.readOnly());
        putMountStrategy(record, mount.mountStrategy());
        // `provider` is derived from the entry type for typed mounts and is not part of their record
        // shape, so it is deliberately not emitted here: emitting it would make a persisted record
        // (which has no `provider` key) look like a topology mismatch on resume.
        putTypedFields(record, mount);
        return record;
    }

    private static String sourceOf(TypedMount mount) {
        if (mount instanceof S3MountEntry s3) {
            return s3.source();
        }
        if (mount instanceof GCSMountEntry gcs) {
            return gcs.source();
        }
        if (mount instanceof R2MountEntry r2) {
            return r2.source();
        }
        if (mount instanceof AzureBlobMountEntry azure) {
            return azure.source();
        }
        if (mount instanceof BoxMountEntry box) {
            return box.source();
        }
        if (mount instanceof S3FilesMountEntry files) {
            return files.source();
        }
        return null;
    }

    private static void putTypedFields(Map<String, Object> record, TypedMount mount) {
        if (mount instanceof S3MountEntry s3) {
            putIfNotNull(record, "bucket", s3.bucket());
            putIfNotNull(record, "prefix", s3.prefix());
            putIfNotNull(record, "region", s3.region());
            putIfNotNull(record, "endpointUrl", s3.endpointUrl());
            putIfNotNull(record, "s3Provider", s3.s3Provider());
            putIfNotNull(record, "accessKeyId", s3.accessKeyId());
            putIfNotNull(record, "secretAccessKey", s3.secretAccessKey());
            putIfNotNull(record, "sessionToken", s3.sessionToken());
            return;
        }
        if (mount instanceof GCSMountEntry gcs) {
            putIfNotNull(record, "bucket", gcs.bucket());
            putIfNotNull(record, "prefix", gcs.prefix());
            putIfNotNull(record, "region", gcs.region());
            putIfNotNull(record, "endpointUrl", gcs.endpointUrl());
            putIfNotNull(record, "accessId", gcs.accessId());
            putIfNotNull(record, "secretAccessKey", gcs.secretAccessKey());
            putIfNotNull(record, "serviceAccountCredentials", gcs.serviceAccountCredentials());
            putIfNotNull(record, "serviceAccountFile", gcs.serviceAccountFile());
            putIfNotNull(record, "accessToken", gcs.accessToken());
            return;
        }
        if (mount instanceof R2MountEntry r2) {
            putIfNotNull(record, "bucket", r2.bucket());
            putIfNotNull(record, "prefix", r2.prefix());
            putIfNotNull(record, "accountId", r2.accountId());
            putIfNotNull(record, "customDomain", r2.customDomain());
            putIfNotNull(record, "accessKeyId", r2.accessKeyId());
            putIfNotNull(record, "secretAccessKey", r2.secretAccessKey());
            return;
        }
        if (mount instanceof AzureBlobMountEntry azure) {
            putIfNotNull(record, "container", azure.container());
            putIfNotNull(record, "prefix", azure.prefix());
            putIfNotNull(record, "account", azure.account());
            putIfNotNull(record, "accountName", azure.accountName());
            putIfNotNull(record, "endpoint", azure.endpoint());
            putIfNotNull(record, "endpointUrl", azure.endpointUrl());
            putIfNotNull(record, "identityClientId", azure.identityClientId());
            putIfNotNull(record, "accountKey", azure.accountKey());
            return;
        }
        if (mount instanceof BoxMountEntry box) {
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
            return;
        }
        if (mount instanceof S3FilesMountEntry files) {
            putIfNotNull(record, "fileSystemId", files.fileSystemId());
            putIfNotNull(record, "subpath", files.subpath());
            putIfNotNull(record, "mountTargetIp", files.mountTargetIp());
            putIfNotNull(record, "accessPoint", files.accessPoint());
            putIfNotNull(record, "region", files.region());
            if (files.extraOptions() != null && !files.extraOptions().isEmpty()) {
                record.put("extraOptions", new LinkedHashMap<>(files.extraOptions()));
            }
        }
    }

    /** Renders a strategy as {@code {type, ...config}}, the shape the TS helpers read. */
    private static void putMountStrategy(Map<String, Object> record, MountStrategy strategy) {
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

    private static void putIfNotNull(Map<String, Object> record, String key, Object value) {
        if (value != null) {
            record.put(key, value);
        }
    }
}
