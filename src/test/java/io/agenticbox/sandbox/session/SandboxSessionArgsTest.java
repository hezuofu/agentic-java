package io.agenticbox.sandbox.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors the object-form ReadFileArgs/ListDirectoryArgs entry points in session.ts. */
class SandboxSessionArgsTest {

    /** Minimal session recording the positional calls the overloads delegate to. */
    private static final class RecordingSession implements SandboxSession {
        final List<String> calls = new ArrayList<>();

        @Override public String backendId() { return "recording"; }

        @Override public SandboxExecResult execCommand(ExecCommandArgs args) { return null; }

        @Override public byte[] readFile(String path, long maxBytes) {
            calls.add("readFile:" + path + ":" + maxBytes);
            return "body".getBytes(StandardCharsets.UTF_8);
        }

        @Override public void writeFile(String path, byte[] content) { }

        @Override public List<SandboxDirectoryEntry> listDirectory(String path) {
            calls.add("listDirectory:" + path);
            return List.of();
        }

        @Override public boolean exists(String path) { return false; }

        @Override public byte[] createSnapshot() { return new byte[0]; }

        @Override public void restoreSnapshot(byte[] data) { }

        @Override public void close() { }
    }

    @Test
    void readFileArgsDelegatesAndNullMaxBytesMeansUnbounded() {
        RecordingSession session = new RecordingSession();
        assertArrayEquals("body".getBytes(StandardCharsets.UTF_8),
            session.readFile(new ReadFileArgs("/workspace/a.txt")));
        assertEquals(List.of("readFile:/workspace/a.txt:" + Long.MAX_VALUE), session.calls);

        session.calls.clear();
        session.readFile(new ReadFileArgs("/workspace/a.txt", "alice", 16L));
        assertEquals(List.of("readFile:/workspace/a.txt:16"), session.calls);
    }

    @Test
    void listDirectoryArgsDelegatesOnPath() {
        RecordingSession session = new RecordingSession();
        session.listDirectory(new ListDirectoryArgs("/workspace"));
        assertEquals(List.of("listDirectory:/workspace"), session.calls);
    }

    @Test
    void argsRejectAMissingPath() {
        assertThrows(IllegalArgumentException.class, () -> new ReadFileArgs(null));
        assertThrows(IllegalArgumentException.class, () -> new ListDirectoryArgs(null));
    }
}
