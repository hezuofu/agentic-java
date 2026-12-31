package io.agenticbox.sandbox.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.sandbox.entries.Entries;
import io.agenticbox.sandbox.entries.FileEntry;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors MaterializeEntryArgs / WorkspaceArchiveOptions object forms in session.ts. */
class SandboxSessionArchiveArgsTest {

    private static final class RecordingMaterializer implements SandboxEntryMaterializer {
        final List<String> calls = new ArrayList<>();

        @Override public void materializeEntry(String path, io.agenticbox.sandbox.entries.Entry entry) {
            calls.add(path + ":" + entry.type());
        }
    }

    @Test
    void materializeEntryArgsDelegatesOnPathAndEntry() {
        RecordingMaterializer materializer = new RecordingMaterializer();
        FileEntry entry = Entries.file("hello");
        materializer.materializeEntry(new MaterializeEntryArgs("/workspace/skills/a.md", entry,
            "alice"));
        assertEquals(List.of("/workspace/skills/a.md:file"), materializer.calls);
    }

    @Test
    void materializeEntryArgsRejectMissingFields() {
        assertThrows(IllegalArgumentException.class,
            () -> new MaterializeEntryArgs(null, Entries.file("x")));
        assertThrows(IllegalArgumentException.class,
            () -> new MaterializeEntryArgs("/workspace/a", null));
    }

    @Test
    void archiveOptionsCarryLimitsAndDefaultToNone() {
        assertEquals(null, WorkspaceArchiveOptions.NONE.archiveLimits());
        assertEquals(null, WorkspaceArchiveOptions.of(null).archiveLimits());

        byte[] snapshot = new byte[] {1, 2, 3};
        SandboxSession session = new SandboxSession() {
            @Override public String backendId() { return "stub"; }

            @Override public SandboxExecResult execCommand(ExecCommandArgs args) { return null; }

            @Override public byte[] readFile(String path, long maxBytes) { return new byte[0]; }

            @Override public void writeFile(String path, byte[] content) { }

            @Override public List<SandboxDirectoryEntry> listDirectory(String path) {
                return List.of();
            }

            @Override public boolean exists(String path) { return false; }

            @Override public byte[] createSnapshot() { return snapshot; }

            @Override public void restoreSnapshot(byte[] data) { }

            @Override public void close() { }
        };

        assertArrayEquals(snapshot, session.createSnapshot(WorkspaceArchiveOptions.NONE));
    }
}
