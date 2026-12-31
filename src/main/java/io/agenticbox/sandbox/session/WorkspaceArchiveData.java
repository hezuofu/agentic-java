package io.agenticbox.sandbox.session;

import io.agenticbox.error.UserError;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/**
 * A workspace archive payload. Mirrors {@code WorkspaceArchiveData} in {@code sandbox/session.ts},
 * which is the union {@code string | ArrayBuffer | Uint8Array}.
 *
 * <p>Java has no such union, so this wrapper keeps either form and exposes both views. A
 * {@link String} payload is treated as the archive document itself (the reference's version-1
 * archive is JSON), encoded as UTF-8 bytes. {@link #toBase64()} is provided for backends that
 * transport archives as text.</p>
 */
public final class WorkspaceArchiveData {

    private final byte[] data;

    private WorkspaceArchiveData(byte[] data) {
        this.data = data == null ? new byte[0] : data;
    }

    /** Wraps raw archive bytes (TS {@code ArrayBuffer | Uint8Array}). */
    public static WorkspaceArchiveData of(byte[] data) {
        return new WorkspaceArchiveData(data == null ? null : data.clone());
    }

    /** Wraps an archive document as UTF-8 bytes (TS {@code string}). */
    public static WorkspaceArchiveData of(String document) {
        if (document == null) {
            throw new UserError("Workspace archive data must not be null.");
        }
        return new WorkspaceArchiveData(document.getBytes(StandardCharsets.UTF_8));
    }

    /** Decodes base64 archive text, as produced by {@link #toBase64()}. */
    public static WorkspaceArchiveData fromBase64(String base64) {
        if (base64 == null) {
            throw new UserError("Workspace archive data must not be null.");
        }
        try {
            return new WorkspaceArchiveData(Base64.getDecoder().decode(base64));
        } catch (IllegalArgumentException ex) {
            throw new UserError("Invalid base64 workspace archive data.");
        }
    }

    /** Defensive copy of the archive bytes. */
    public byte[] bytes() {
        return data.clone();
    }

    /** Archive size in bytes. */
    public int length() {
        return data.length;
    }

    public boolean isEmpty() {
        return data.length == 0;
    }

    /** The archive as UTF-8 text, matching the reference's {@code string} form. */
    public String asString() {
        return new String(data, StandardCharsets.UTF_8);
    }

    /** The archive as base64 text. */
    public String toBase64() {
        return Base64.getEncoder().encodeToString(data);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof WorkspaceArchiveData that && Arrays.equals(data, that.data);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(data);
    }

    @Override
    public String toString() {
        return "WorkspaceArchiveData[" + data.length + " bytes]";
    }
}
