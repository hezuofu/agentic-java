package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;

/**
 * Wraps an {@link Editor} so model-supplied paths are anchored to the run's workspace scope,
 * mirroring {@code scopedEditor} in {@code src/sandbox/capabilities/filesystem.ts}.
 *
 * <p>Only the fields the model controls are re-anchored: {@code path} on all three operations and
 * {@code moveTo} on an update. A model that names {@code ../../etc/passwd} therefore reaches the
 * anchored location, not the host directory.</p>
 */
public final class ScopedEditor implements Editor {

    private final Editor delegate;
    private final SandboxWorkspaceScope scope;

    public ScopedEditor(Editor delegate, SandboxWorkspaceScope scope) {
        if (delegate == null) {
            throw new NullPointerException("delegate");
        }
        this.delegate = delegate;
        this.scope = scope == null ? SandboxWorkspaceScope.unanchored() : scope;
    }

    /** Returns {@code editor} unchanged when there is no scope to anchor against. */
    public static Editor of(Editor editor, SandboxWorkspaceScope scope) {
        if (scope == null || scope.cwd() == null) {
            return editor;
        }
        return new ScopedEditor(editor, scope);
    }

    @Override
    public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation,
                                       EditorInvocationContext context) {
        return delegate.createFile(
                new ApplyPatchOperation.CreateFile(anchor(operation.path()), operation.diff()),
                context);
    }

    @Override
    public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation,
                                       EditorInvocationContext context) {
        return delegate.updateFile(
                new ApplyPatchOperation.UpdateFile(
                        anchor(operation.path()),
                        operation.diff(),
                        operation.moveTo() == null ? null : anchor(operation.moveTo())),
                context);
    }

    @Override
    public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation,
                                       EditorInvocationContext context) {
        return delegate.deleteFile(
                new ApplyPatchOperation.DeleteFile(anchor(operation.path())),
                context);
    }

    private String anchor(String path) {
        String anchored = scope.anchor(path);
        return anchored == null ? path : anchored;
    }
}
