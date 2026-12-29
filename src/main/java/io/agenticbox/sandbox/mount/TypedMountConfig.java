package io.agenticbox.sandbox.mount;

import io.agenticbox.sandbox.entries.AzureBlobMountEntry;
import io.agenticbox.sandbox.entries.BoxMountEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.GCSMountEntry;
import io.agenticbox.sandbox.entries.R2MountEntry;
import io.agenticbox.sandbox.entries.S3FilesMountEntry;
import io.agenticbox.sandbox.entries.S3MountEntry;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Derives the provider and normalized config for a typed mount. Mirrors
 * {@code typedMountProviderConfig} in shared/typedMountConfig.ts.
 */
public final class TypedMountConfig {
    private TypedMountConfig() {}

    public record ProviderConfig(String provider, Map<String, Object> config) {
    }

    public static ProviderConfig typedMountProviderConfig(Entry entry) {
        if (entry instanceof S3MountEntry s3) {
            return new ProviderConfig("s3", config(
                    Map.of("bucket", s3.bucket()),
                    Map.of("prefix", s3.prefix(), "region", s3.region(), "endpointUrl", s3.endpointUrl(), "s3Provider", s3.s3Provider())));
        }
        if (entry instanceof GCSMountEntry gcs) {
            return new ProviderConfig("gcs", config(
                    Map.of("bucket", gcs.bucket()),
                    Map.of("prefix", gcs.prefix(), "region", gcs.region(), "endpointUrl", gcs.endpointUrl())));
        }
        if (entry instanceof R2MountEntry r2) {
            return new ProviderConfig("r2", config(
                    Map.of("bucket", r2.bucket()),
                    Map.of("prefix", r2.prefix(), "accountId", r2.accountId(), "customDomain", r2.customDomain())));
        }
        if (entry instanceof AzureBlobMountEntry azure) {
            return new ProviderConfig("azure_blob", config(
                    Map.of("container", azure.container()),
                    Map.of("prefix", azure.prefix(), "account", azure.account(), "accountName", azure.accountName(),
                            "endpoint", azure.endpoint(), "endpointUrl", azure.endpointUrl())));
        }
        if (entry instanceof BoxMountEntry box) {
            return new ProviderConfig("box", config(
                    Map.of(),
                    Map.of("path", box.path(), "boxSubType", box.boxSubType(), "rootFolderId", box.rootFolderId(),
                            "impersonate", box.impersonate(), "ownedBy", box.ownedBy())));
        }
        if (entry instanceof S3FilesMountEntry s3Files) {
            return new ProviderConfig("s3_files", config(
                    Map.of("fileSystemId", s3Files.fileSystemId()),
                    Map.of("subpath", s3Files.subpath(), "mountTargetIp", s3Files.mountTargetIp(),
                            "accessPoint", s3Files.accessPoint(), "region", s3Files.region(),
                            "extraOptions", s3Files.extraOptions())));
        }
        throw new IllegalArgumentException("Not a typed mount: " + entry.type());
    }

    private static Map<String, Object> config(Map<String, String> required, Map<String, Object> optional) {
        Map<String, Object> config = new LinkedHashMap<>(required);
        for (Map.Entry<String, Object> entry : optional.entrySet()) {
            if (entry.getValue() != null) {
                config.put(entry.getKey(), entry.getValue());
            }
        }
        return config;
    }
}
