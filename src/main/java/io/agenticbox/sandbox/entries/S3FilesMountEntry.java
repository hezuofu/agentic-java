package io.agenticbox.sandbox.entries;

/** AWS S3 Express / S3 Files typed mount. Mirrors {@code S3FilesMount}. */
public record S3FilesMountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String fileSystemId,
        String subpath,
        String mountTargetIp,
        String accessPoint,
        String region,
        java.util.Map<String, Object> extraOptions) implements TypedMount {

    @Override
    public String type() {
        return "s3_files_mount";
    }

    @Override
    public String provider() {
        return "s3_files";
    }
}
