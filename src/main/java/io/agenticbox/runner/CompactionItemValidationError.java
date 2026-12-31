package io.agenticbox.runner;

import io.agenticbox.error.UserError;

/**
 * Raised when an input compaction item is missing its encrypted content. Mirrors
 * {@code CompactionItemValidationError} in {@code runner/items.ts}.
 */
public final class CompactionItemValidationError extends UserError {

    /** The message the reference raises. */
    public static final String MISSING_ENCRYPTED_CONTENT_MESSAGE =
            "Compaction item missing encrypted_content";

    public CompactionItemValidationError() {
        this(MISSING_ENCRYPTED_CONTENT_MESSAGE);
    }

    public CompactionItemValidationError(String message) {
        super(message);
    }
}
