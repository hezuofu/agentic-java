package io.agenticbox.model;

/**
 * Replay-safety classification for a failed model request.
 *
 * <p>Mirrors the {@code 'safe' | 'unsafe' | 'unknown'} replay-safety values used by the
 * TypeScript SDK. {@link #UNKNOWN} is the default when the provider supplies no evidence.
 */
public enum ReplaySafety {
    SAFE,
    UNSAFE,
    UNKNOWN;
}
