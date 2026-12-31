package io.agenticbox.sandbox.permissions;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Normalized permission record, mirroring {@code NormalizedPermissions} /
 * {@code PermissionsValue} in {@code permissions.ts}.
 *
 * <p>{@code sticky} is omitted when it is not set, matching the TypeScript rule that a disabled
 * sticky bit stays out of ordinary permission records; the accessor therefore returns a nullable
 * {@code Boolean}.</p>
 */
public record PermissionsValue(int owner, int group, int other, boolean directory,
                               Boolean sticky) {

    public PermissionsValue {
        Permissions.checkBits(owner, "owner");
        Permissions.checkBits(group, "group");
        Permissions.checkBits(other, "other");
    }

    /** The normalized form of a parsed permission set. */
    public static PermissionsValue of(Permissions permissions) {
        return new PermissionsValue(permissions.owner(), permissions.group(), permissions.other(),
                permissions.directory(), permissions.sticky() ? Boolean.TRUE : null);
    }

    /** Whether the sticky bit is preserved. */
    public boolean stickyBit() {
        return Boolean.TRUE.equals(sticky);
    }

    /** The wire form: {@code sticky} only present when true. */
    public Map<String, Object> toJsonMap() {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("owner", owner);
        node.put("group", group);
        node.put("other", other);
        node.put("directory", directory);
        if (stickyBit()) node.put("sticky", true);
        return node;
    }

    public Permissions toPermissions() {
        return new Permissions(owner, group, other, directory, stickyBit());
    }
}
