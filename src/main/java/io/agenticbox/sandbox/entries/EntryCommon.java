package io.agenticbox.sandbox.entries;

import io.agenticbox.sandbox.permissions.Permissions;

/** Common manifest entry fields. */
public record EntryCommon(String description, boolean ephemeral, String group, Permissions permissions) {

    public static EntryCommon empty() {
        return new EntryCommon(null, false, null, Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS);
    }
}
