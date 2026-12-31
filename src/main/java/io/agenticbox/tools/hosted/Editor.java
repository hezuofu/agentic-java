package io.agenticbox.tools.hosted;

/**
 * Host interface responsible for applying V4A diffs on disk, mirroring
 * {@code Editor} in src/editor.ts. This port ships {@link LocalEditor} for
 * local filesystem operations; hosted (cloud/Docker) editors remain behind the
 * SPI.
 */
public interface Editor {
    /**
     * Optional pre-flight check mirroring the optional
     * {@code canAccessPathForEdit?(path): boolean} method of the reference {@code Editor} interface:
     * returns whether this editor is allowed to edit the given sandbox path.
     *
     * <p>The reference decides "unsupported" by testing whether the method exists, which the JVM
     * cannot do on an interface with a default. Returning {@code null} carries that meaning here: no
     * editor-access predicate, so callers must not advertise path-based edit access.</p>
     */
    default java.util.function.Predicate<String> canAccessPathForEdit() {
        return null;
    }

    ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation, EditorInvocationContext context);

    ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation, EditorInvocationContext context);

    ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation, EditorInvocationContext context);
}
