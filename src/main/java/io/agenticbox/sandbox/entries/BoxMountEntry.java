package io.agenticbox.sandbox.entries;

/** Box typed mount. Mirrors {@code BoxMount}. */
public record BoxMountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String path,
        String clientId,
        String clientSecret,
        String accessToken,
        String token,
        String boxConfigFile,
        String configCredentials,
        String boxSubType,
        String rootFolderId,
        String impersonate,
        String ownedBy) implements TypedMount {

    @Override
    public String type() {
        return "box_mount";
    }

    @Override
    public String provider() {
        return "box";
    }
}
