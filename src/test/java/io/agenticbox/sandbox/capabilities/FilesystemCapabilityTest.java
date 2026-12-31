package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports the filesystem capability surface and its workspace-scoped editor. */
class FilesystemCapabilityTest {

    /** Captures what the delegate editor receives. */
    private static final class RecordingEditor implements Editor {
        private final List<String> calls = new ArrayList<>();

        @Override
        public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation,
                                           EditorInvocationContext context) {
            calls.add("create:" + operation.path());
            return new ApplyPatchResult(ApplyPatchResult.Status.COMPLETED, "");
        }

        @Override
        public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation,
                                           EditorInvocationContext context) {
            calls.add("update:" + operation.path() + "->" + operation.moveTo());
            return new ApplyPatchResult(ApplyPatchResult.Status.COMPLETED, "");
        }

        @Override
        public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation,
                                           EditorInvocationContext context) {
            calls.add("delete:" + operation.path());
            return new ApplyPatchResult(ApplyPatchResult.Status.COMPLETED, "");
        }
    }

    /** The smallest session that satisfies the SPI; the capability never reaches it here. */
    private static final SandboxSession SESSION = new SandboxSession() {
        @Override
        public String backendId() {
            return "test";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
            // No resources.
        }
    };

    @Test
    void typeAndFactoryMatchTheReference() {
        assertEquals("filesystem", FilesystemCapability.filesystem().type());
        assertInstanceOf(FilesystemCapability.class, FilesystemCapability.filesystem());
    }

    @Test
    void copyKeepsConfigurationButDropsBindings() {
        SandboxWorkspaceScope scope = SandboxWorkspaceScope.fromCwd("work");
        FilesystemArgs args = FilesystemArgs.of(tools -> tools);
        FilesystemCapability capability = FilesystemCapability.filesystem(args);
        capability.bind(SESSION).bindWorkspaceScope(scope);

        Capability copy = capability.copy();
        assertSame(args, ((FilesystemCapability) copy).args());
        assertInstanceOf(FilesystemCapability.class, copy);
        assertEquals("filesystem", copy.type());
    }

    @Test
    void toolsRequireABoundSessionFirst() {
        SandboxConfigurationErrors.assertThrowsSandboxConfigurationError(
                () -> FilesystemCapability.filesystem().tools());
    }

    @Test
    void toolsReportTheMissingEditorLikeTheReference() {
        FilesystemCapability capability = FilesystemCapability.filesystem();
        capability.bind(SESSION);
        UserError error = assertThrows(UserError.class, capability::tools);
        assertEquals("Filesystem sandbox sessions must provide createEditor().", error.getMessage());
    }

    @Test
    void configureToolsIsAppliedOnlyWhenPresent() {
        List<Object> passThrough = FilesystemArgs.DEFAULT.configure(List.of("a"));
        assertEquals(List.of("a"), passThrough);
        // The pass-through path hands back an unmodifiable snapshot, not the caller's list.
        assertThrows(UnsupportedOperationException.class, () -> passThrough.add("b"));

        FilesystemArgs args = FilesystemArgs.of(tools -> concat(tools, "extra"));
        assertEquals(List.of("a", "extra"), args.configure(List.of("a")));
    }

    @Test
    void scopedEditorAnchorsRelativePaths() {
        RecordingEditor delegate = new RecordingEditor();
        FilesystemCapability capability = FilesystemCapability.filesystem();
        capability.bindWorkspaceScope(SandboxWorkspaceScope.fromCwd("work"));

        Editor editor = capability.scopedEditor(delegate);
        editor.createFile(new ApplyPatchOperation.CreateFile("notes.md", "diff"), null);
        editor.updateFile(new ApplyPatchOperation.UpdateFile("a.md", "diff", "b.md"), null);
        editor.deleteFile(new ApplyPatchOperation.DeleteFile("/abs/gone.md"), null);

        assertEquals(List.of("create:work/notes.md", "update:work/a.md->work/b.md",
                "delete:/abs/gone.md"), delegate.calls);
    }

    @Test
    void scopedEditorReturnsTheDelegateWithoutAScope() {
        RecordingEditor delegate = new RecordingEditor();
        assertSame(delegate, FilesystemCapability.filesystem().scopedEditor(delegate));
        assertSame(delegate, ScopedEditor.of(delegate, SandboxWorkspaceScope.unanchored()));
    }

    @Test
    void unscopedUpdateKeepsANullMoveTo() {
        RecordingEditor delegate = new RecordingEditor();
        Editor editor = ScopedEditor.of(delegate, SandboxWorkspaceScope.fromCwd("work"));
        editor.updateFile(new ApplyPatchOperation.UpdateFile("a.md", "diff", null), null);
        assertEquals(List.of("update:work/a.md->null"), delegate.calls);
        assertTrue(delegate.calls.get(0).endsWith("->null"));
    }

    private static List<Object> concat(List<Object> tools, Object extra) {
        List<Object> result = new ArrayList<>(tools);
        result.add(extra);
        return result;
    }

    /** Small helper keeping the configuration-error assertion readable. */
    private static final class SandboxConfigurationErrors {
        static void assertThrowsSandboxConfigurationError(Runnable action) {
            assertThrows(io.agenticbox.sandbox.error.SandboxConfigurationError.class, action::run);
        }
    }
}
