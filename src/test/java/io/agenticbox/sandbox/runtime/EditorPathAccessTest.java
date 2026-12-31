package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.capabilities.FilesystemCapability;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxEditor;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.workspace.WorkspacePathPolicy;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.LocalEditor;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Covers {@code resolveEditorPathAccess} from {@code agentPreparation.ts} and the optional
 * {@code Editor.canAccessPathForEdit()} hook it hangs off.
 */
class EditorPathAccessTest {

    @TempDir
    Path tempDir;

    /** Reports exactly which paths the write policy accepts. */
    @Test
    void sandboxEditorAllowsOnlyWritablePaths() {
        WorkspacePathPolicy policy = WorkspacePathPolicy.fromInit("/workspace", List.of(
                SandboxPathGrantInit.builder("/data").build(),
                SandboxPathGrantInit.builder("/ro").readOnly(true).build()));
        Editor editor = new SandboxEditor(policy, new LocalEditor(tempDir));
        Predicate<String> canEdit = editor.canAccessPathForEdit();
        assertNotNull(canEdit);

        assertTrue(canEdit.test("notes.txt"));
        assertTrue(canEdit.test("/workspace/dir/notes.txt"));
        assertTrue(canEdit.test("/data/upload.csv"));
        // Escaping the root, a read-only grant, and an unrelated absolute path are all refused.
        assertFalse(canEdit.test("/workspace/../../etc/passwd"));
        assertFalse(canEdit.test("/etc/passwd"));
        assertFalse(canEdit.test("/ro/x.txt"));
    }

    /** A session that renders no editor reports "unsupported" rather than "nothing is editable". */
    @Test
    void sessionWithoutEditorYieldsNoPredicate() {
        assertNull(SandboxAgentPreparation.resolveEditorPathAccess(new EditorlessSession(), null));
        assertNull(SandboxAgentPreparation.resolveEditorPathAccess((SandboxSession) null, "root"));
    }

    /** Only a bound filesystem capability asks for editor access, mirroring the reference gate. */
    @Test
    void editorAccessRequiresFilesystemCapability() {
        SandboxSession session = new FakeSession(new SandboxEditor(
                WorkspacePathPolicy.fromInit("/workspace", List.of()), new LocalEditor(tempDir)));

        assertNull(SandboxAgentPreparation.resolveEditorPathAccess(Set.of("skills"), session, null));
        assertNull(SandboxAgentPreparation.resolveEditorPathAccess(null, session, null));

        Predicate<String> canEdit = SandboxAgentPreparation.resolveEditorPathAccess(
                Set.of(FilesystemCapability.TYPE), session, "sandbox");
        assertNotNull(canEdit);
        assertTrue(canEdit.test("a.txt"));
        assertFalse(canEdit.test("/etc/passwd"));
    }

    /** An editor that does not override the hook still reports "unsupported". */
    @Test
    void editorWithoutHookYieldsNoPredicate() {
        Editor plain = new Editor() {
            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult createFile(
                    io.agenticbox.tools.hosted.ApplyPatchOperation.CreateFile operation,
                    io.agenticbox.tools.hosted.EditorInvocationContext context) {
                return null;
            }

            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult updateFile(
                    io.agenticbox.tools.hosted.ApplyPatchOperation.UpdateFile operation,
                    io.agenticbox.tools.hosted.EditorInvocationContext context) {
                return null;
            }

            @Override
            public io.agenticbox.tools.hosted.ApplyPatchResult deleteFile(
                    io.agenticbox.tools.hosted.ApplyPatchOperation.DeleteFile operation,
                    io.agenticbox.tools.hosted.EditorInvocationContext context) {
                return null;
            }
        };
        assertNull(SandboxAgentPreparation.resolveEditorPathAccess(new FakeSession(plain), null));
    }

    private static final class EditorlessSession implements SandboxSession {
        @Override
        public String backendId() {
            return "editorless";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void close() {
            // nothing to release
        }
    }

    private static final class FakeSession implements SandboxSession {
        private final Editor editor;

        FakeSession(Editor editor) {
            this.editor = editor;
        }

        @Override
        public String backendId() {
            return "fake";
        }

        @Override
        public Editor createEditor(String runAs) {
            return editor;
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException("not needed");
        }

        @Override
        public void close() {
            // nothing to release
        }
    }
}
