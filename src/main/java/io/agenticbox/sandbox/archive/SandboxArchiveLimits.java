package io.agenticbox.sandbox.archive;

/**
 * Optional archive limits. Null fields fall back to defaults. Mirrors
 * {@code SandboxArchiveLimits} in client.ts.
 *
 * @param maxInputBytes maximum encoded archive input size, or null for default
 * @param maxExtractedBytes maximum decoded (base64) extracted size, or null for default
 * @param maxMembers maximum number of archive members, or null for default
 */
public record SandboxArchiveLimits(Long maxInputBytes, Long maxExtractedBytes, Long maxMembers) {

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private Long maxInputBytes;
        private Long maxExtractedBytes;
        private Long maxMembers;

        public Builder maxInputBytes(Long value) {
            this.maxInputBytes = value;
            return this;
        }

        public Builder maxExtractedBytes(Long value) {
            this.maxExtractedBytes = value;
            return this;
        }

        public Builder maxMembers(Long value) {
            this.maxMembers = value;
            return this;
        }

        public SandboxArchiveLimits build() {
            return new SandboxArchiveLimits(maxInputBytes, maxExtractedBytes, maxMembers);
        }
    }
}
