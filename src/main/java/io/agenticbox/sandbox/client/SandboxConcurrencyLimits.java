package io.agenticbox.sandbox.client;

/**
 * Per-backend concurrency ceilings applied while materializing a manifest.
 * Mirrors {@code SandboxConcurrencyLimits} in {@code client.ts}.
 *
 * <p>Both fields are optional: {@code null} means "no limit declared", which is
 * different from {@code 0} (allow nothing). The TypeScript type carries no
 * validation of its own and neither does this record; the consumers that apply
 * the ceilings are the ones that decide how a {@code null} limit behaves.</p>
 *
 * @param manifestEntries maximum manifest entries materialized in one create
 * @param localDirFiles maximum files copied out of a {@code local_dir} entry
 */
public record SandboxConcurrencyLimits(Integer manifestEntries, Integer localDirFiles) {

    public static final SandboxConcurrencyLimits NONE = new SandboxConcurrencyLimits(null, null);

    /** Convenience for the common {@code {manifestEntries}} shape. */
    public static SandboxConcurrencyLimits manifestEntries(int limit) {
        return new SandboxConcurrencyLimits(limit, null);
    }

    /** Convenience for the common {@code {localDirFiles}} shape. */
    public static SandboxConcurrencyLimits localDirFiles(int limit) {
        return new SandboxConcurrencyLimits(null, limit);
    }

    /** True when neither ceiling is declared, so callers can skip limit plumbing. */
    public boolean isUnbounded() {
        return manifestEntries == null && localDirFiles == null;
    }

    /** Applies {@code other}'s declared ceilings on top of this one. */
    public SandboxConcurrencyLimits overlay(SandboxConcurrencyLimits other) {
        if (other == null) {
            return this;
        }
        return new SandboxConcurrencyLimits(
                other.manifestEntries != null ? other.manifestEntries : manifestEntries,
                other.localDirFiles != null ? other.localDirFiles : localDirFiles);
    }
}
