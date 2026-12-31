package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.workspace.ResolvedSandboxPath;
import io.agenticbox.sandbox.workspace.WorkspacePathPolicy;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;
import io.agenticbox.tools.hosted.LocalEditor;
import java.util.Objects;

/**
 * An {@link Editor} that maps sandbox logical paths onto the host workspace and
 * delegates the actual writes to {@link LocalEditor}.
 *
 * <p>This is the JVM counterpart of the session editor the TypeScript
 * unix-local session builds for {@code createEditor()}: operations arrive with
 * sandbox paths ({@code /workspace/dir/file.txt}); the path policy resolves them
 * (rejecting anything outside the workspace root or an authorized grant) and the
 * resulting workspace-relative path is what reaches disk.</p>
 */
public final class SandboxEditor implements Editor {

    private final WorkspacePathPolicy pathPolicy;
    private final LocalEditor delegate;

    public SandboxEditor(WorkspacePathPolicy pathPolicy, LocalEditor delegate) {
        this.pathPolicy = Objects.requireNonNull(pathPolicy, "pathPolicy");
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public java.util.function.Predicate<String> canAccessPathForEdit() {
        // Mirrors the unix-local editor: a path the write policy can resolve is editable, anything it
        // rejects (outside the workspace root and outside every grant) is not.
        return sandboxPath -> {
            try {
                pathPolicy.resolve(sandboxPath, true);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        };
    }

    @Override
    public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation,
                                       EditorInvocationContext context) {
        return delegate.createFile(new ApplyPatchOperation.CreateFile(
                toWorkspaceRelative(operation.path(), true), operation.diff()), context);
    }

    @Override
    public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation,
                                       EditorInvocationContext context) {
        String moveTo = operation.moveTo() == null
                ? null
                : toWorkspaceRelative(operation.moveTo(), true);
        return delegate.updateFile(new ApplyPatchOperation.UpdateFile(
                toWorkspaceRelative(operation.path(), true), operation.diff(), moveTo), context);
    }

    @Override
    public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation,
                                       EditorInvocationContext context) {
        return delegate.deleteFile(new ApplyPatchOperation.DeleteFile(
                toWorkspaceRelative(operation.path(), true)), context);
    }

    private String toWorkspaceRelative(String sandboxPath, boolean forWrite) {
        ResolvedSandboxPath resolved = pathPolicy.resolve(sandboxPath, forWrite);
        String relative = resolved.workspaceRelativePath();
        if (relative == null) {
            // The policy only returns a grant when the path left the workspace root; LocalEditor is
            // rooted at the workspace, so there is no honest mapping for it.
            throw new io.agenticbox.error.UserError(
                    "Sandbox path \"" + sandboxPath + "\" is outside the workspace root and cannot be "
                            + "edited through the session editor.");
        }
        return relative;
    }
}
