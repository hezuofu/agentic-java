package io.agenticbox.sandbox.entries;

import java.util.Set;

/**
 * The provider names {@code entries/types.ts} names explicitly.
 *
 * <p>{@code MountProvider} is an open string union there, so Java keeps the value a plain
 * {@code String} on the entries and exposes only the known set plus a membership test. A
 * provider this set does not list is still valid.</p>
 */
public final class MountProviders {

    public static final String S3 = "s3";
    public static final String GCS = "gcs";
    public static final String R2 = "r2";
    public static final String AZURE_BLOB = "azure_blob";
    public static final String BOX = "box";
    public static final String S3_FILES = "s3_files";

    private static final Set<String> KNOWN = Set.of(S3, GCS, R2, AZURE_BLOB, BOX, S3_FILES);

    private MountProviders() {}

    /** The providers this library knows by name. */
    public static Set<String> known() {
        return KNOWN;
    }

    /** Whether {@code provider} is one of the named providers; unknown providers stay valid. */
    public static boolean isKnown(String provider) {
        return provider != null && KNOWN.contains(provider);
    }
}
