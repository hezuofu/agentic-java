package io.agenticbox.sandbox.entries;

/** Azure Blob typed mount. Mirrors {@code AzureBlobMount}. */
public record AzureBlobMountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String container,
        String prefix,
        String account,
        String accountName,
        String endpoint,
        String endpointUrl,
        String identityClientId,
        String accountKey) implements TypedMount {

    @Override
    public String type() {
        return "azure_blob_mount";
    }

    @Override
    public String provider() {
        return "azure_blob";
    }
}
