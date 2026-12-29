package io.agenticbox.sandbox.entries;

/** S3 typed mount. Mirrors {@code S3Mount} in entries/types.ts. */
public record S3MountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String bucket,
        String prefix,
        String region,
        String endpointUrl,
        String s3Provider,
        String accessKeyId,
        String secretAccessKey,
        String sessionToken) implements TypedMount {

    @Override
    public String type() {
        return "s3_mount";
    }

    @Override
    public String provider() {
        return "s3";
    }
}
