package io.agenticbox.sandbox.entries;

/** GCS typed mount. Mirrors {@code GCSMount} in entries/types.ts. */
public record GCSMountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String bucket,
        String prefix,
        String region,
        String endpointUrl,
        String accessId,
        String secretAccessKey,
        String serviceAccountCredentials,
        String serviceAccountFile,
        String accessToken) implements TypedMount {

    @Override
    public String type() {
        return "gcs_mount";
    }

    @Override
    public String provider() {
        return "gcs";
    }
}
