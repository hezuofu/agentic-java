package io.agenticbox.sandbox.entries;

/**
 * A typed mount with SDK-known provider semantics. Mirrors the {@code TypedMount}
 * union in entries/types.ts.
 */
public sealed interface TypedMount extends Entry permits S3MountEntry, GCSMountEntry, R2MountEntry,
        AzureBlobMountEntry, BoxMountEntry, S3FilesMountEntry {
    String mountPath();

    Boolean readOnly();

    MountStrategy mountStrategy();

    String provider();
}
