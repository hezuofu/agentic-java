package io.agenticbox.sandbox.manifest;

import io.agenticbox.sandbox.entries.Entry;

/**
 * A resolved mount target within a manifest. Mirrors {@code ManifestMountTarget}.
 *
 * @param logicalPath manifest-relative logical path of the mount entry
 * @param absolutePath absolute POSIX path of the entry under the manifest root
 * @param entry the mount entry
 * @param mountPath effective mount path (honors the entry's {@code mountPath} override)
 * @param depth depth of the entry in the entries tree
 */
public record ManifestMountTarget(
        String logicalPath,
        String absolutePath,
        Entry entry,
        String mountPath,
        int depth) {
}
