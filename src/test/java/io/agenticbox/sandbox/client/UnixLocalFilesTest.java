package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Covers the unix-local host file access guard and the {@code fileIOProtection} policy surface. */
class UnixLocalFilesTest {

    @TempDir
    Path workspace;

    @TempDir
    Path otherWorkspace;

    @Test
    void oneGuardPerWorkspace() {
        UnixLocalFiles first = UnixLocalFiles.forWorkspace(workspace, LocalFileIoProtection.AUTO);
        UnixLocalFiles again = UnixLocalFiles.forWorkspace(workspace, LocalFileIoProtection.AUTO);
        UnixLocalFiles elsewhere =
                UnixLocalFiles.forWorkspace(otherWorkspace, LocalFileIoProtection.AUTO);

        assertSame(first, again);
        assertEquals(LocalFileIoProtection.AUTO, first.protection());
        assertNotNull(elsewhere);
        assertEquals(false, first == elsewhere);
    }

    @Test
    void nullProtectionDefaultsToRequired() {
        UnixLocalFiles files = UnixLocalFiles.forWorkspace(workspace, null);
        assertEquals(LocalFileIoProtection.REQUIRED, files.protection());
    }

    @Test
    void offIsRejected() {
        assertThrows(UserError.class,
                () -> UnixLocalFiles.forWorkspace(workspace, LocalFileIoProtection.OFF));
    }

    @Test
    void accessIsReentrant() {
        UnixLocalFiles files = UnixLocalFiles.forWorkspace(workspace, LocalFileIoProtection.REQUIRED);
        AtomicBoolean inner = new AtomicBoolean();
        String value = files.withFileAccess(() -> files.withFileAccess(() -> {
            inner.set(true);
            return "done";
        }));
        assertEquals("done", value);
        assertEquals(true, inner.get());
    }

    @Test
    void clientRefusesToCreateWithProtectionOff() {
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder()
                        .fileIOProtection(LocalFileIoProtection.OFF)
                        .workspaceBaseDir(otherWorkspace)
                        .build());
        assertThrows(UserError.class,
                () -> client.createWithState(SandboxClientCreateArgs.of(Manifest.create())));
    }
}
