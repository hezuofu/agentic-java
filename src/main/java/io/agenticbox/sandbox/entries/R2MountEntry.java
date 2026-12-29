package io.agenticbox.sandbox.entries;

/** Cloudflare R2 typed mount. Mirrors {@code R2Mount}. */
public record R2MountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String bucket,
        String prefix,
        String accountId,
        String customDomain,
        String accessKeyId,
        String secretAccessKey) implements TypedMount {

    @Override
    public String type() {
        return "r2_mount";
    }

    @Override
    public String provider() {
        return "r2";
    }
}
