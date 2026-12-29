package io.agenticbox.sandbox.workspace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxInvalidManifestPathError;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkspacePathPolicyTest {

    private final WorkspacePathPolicy policy =
            WorkspacePathPolicy.fromInit("/workspace", List.of(
                    SandboxPathGrantInit.builder("/data").build()));

    @Test
    void resolvesWithinRoot() {
        ResolvedSandboxPath resolved = policy.resolve("a/b.txt", false);
        assertTrue(resolved.isWithinWorkspaceRoot());
        assertEquals("a/b.txt", resolved.workspaceRelativePath());
    }

    @Test
    void resolvesRootWhenEmpty() {
        ResolvedSandboxPath resolved = policy.resolve("", false);
        assertEquals("/workspace", resolved.path());
        assertEquals("", resolved.workspaceRelativePath());
    }

    @Test
    void resolvesGrantPath() {
        ResolvedSandboxPath resolved = policy.resolve("/data/x.txt", false);
        assertNotNull(resolved.grant());
        assertEquals("/data", resolved.grant().path());
    }

    @Test
    void rejectsEscape() {
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> policy.resolve("/etc/passwd", false));
    }

    @Test
    void rejectsEscapingParent() {
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> policy.resolve("/workspace/../../etc/passwd", false));
    }

    @Test
    void readOnlyGrantRejectsWrite() {
        WorkspacePathPolicy ro = WorkspacePathPolicy.fromInit("/workspace", List.of(
                SandboxPathGrantInit.builder("/ro").readOnly(true).build()));
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> ro.resolve("/ro/x", true));
    }
}
