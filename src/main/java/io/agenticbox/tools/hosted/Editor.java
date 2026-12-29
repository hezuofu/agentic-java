package io.agenticbox.tools.hosted;

/**
 * Host interface responsible for applying V4A diffs on disk, mirroring
 * {@code Editor} in src/editor.ts. This port ships {@link LocalEditor} for
 * local filesystem operations; hosted (cloud/Docker) editors remain behind the
 * SPI.
 */
public interface Editor {
    ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation, EditorInvocationContext context);

    ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation, EditorInvocationContext context);

    ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation, EditorInvocationContext context);
}
