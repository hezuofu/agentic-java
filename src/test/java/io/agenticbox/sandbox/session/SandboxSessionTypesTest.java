package io.agenticbox.sandbox.session;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.manifest.Manifest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports the session argument shapes and sandbox session state surface. */
class SandboxSessionTypesTest {

    @Test
    void writeStdinArgsDefaultsToNoCharacters() {
        WriteStdinArgs args = WriteStdinArgs.of(7);
        assertEquals(7, args.sessionId());
        assertNull(args.chars());
        assertFalse(args.hasChars());
    }

    @Test
    void writeStdinArgsKeepsCharactersAndCaps() {
        WriteStdinArgs args = new WriteStdinArgs(1, "ls\n", 250, 4096);
        assertTrue(args.hasChars());
        assertEquals("ls\n", args.chars());
        assertEquals(250, args.yieldTimeMs());
        assertEquals(4096, args.maxOutputTokens());
        assertFalse(new WriteStdinArgs(1, "", null, null).hasChars());
    }

    @Test
    void writeStdinArgsRejectNegativeSessionIds() {
        assertThrows(IllegalArgumentException.class, () -> WriteStdinArgs.of(-1));
    }

    @Test
    void viewImageArgsRequireAPath() {
        assertThrows(IllegalArgumentException.class, () -> ViewImageArgs.of("  "));
        assertEquals("/tmp/a.png", ViewImageArgs.of("/tmp/a.png").path());
        assertEquals("dev", ViewImageArgs.of("/tmp/a.png", "dev").runAs());
    }

    @Test
    void archiveDataKeepsBothForms() {
        WorkspaceArchiveData text = WorkspaceArchiveData.of("{\"version\":1}");
        assertArrayEquals("{\"version\":1}".getBytes(StandardCharsets.UTF_8), text.bytes());
        assertEquals("{\"version\":1}", text.asString());
        assertEquals(text, WorkspaceArchiveData.fromBase64(text.toBase64()));
        assertEquals(text.hashCode(), WorkspaceArchiveData.fromBase64(text.toBase64()).hashCode());
    }

    @Test
    void archiveDataCopiesInputAndOutput() {
        byte[] source = {1, 2, 3};
        WorkspaceArchiveData data = WorkspaceArchiveData.of(source);
        source[0] = 9;
        assertArrayEquals(new byte[] {1, 2, 3}, data.bytes());

        byte[] copy = data.bytes();
        copy[1] = 9;
        assertArrayEquals(new byte[] {1, 2, 3}, data.bytes());
        assertEquals(3, data.length());
        assertFalse(data.isEmpty());
        assertTrue(WorkspaceArchiveData.of(new byte[0]).isEmpty());
    }

    @Test
    void archiveDataRejectsNullAndBadBase64() {
        assertThrows(io.agenticbox.error.UserError.class, () -> WorkspaceArchiveData.of((String) null));
        assertThrows(io.agenticbox.error.UserError.class, () -> WorkspaceArchiveData.fromBase64("%%%"));
    }

    @Test
    void archiveDataComparesByContent() {
        assertNotEquals(WorkspaceArchiveData.of(new byte[] {1}), WorkspaceArchiveData.of(new byte[] {2}));
        assertEquals("WorkspaceArchiveData[1 bytes]", WorkspaceArchiveData.of(new byte[] {1}).toString());
    }

    @Test
    void plainStateExposesManifestAndEmptyOptionals() {
        Manifest manifest = Manifest.builder().build();
        SandboxSessionState state = SandboxSessionState.of(manifest);
        assertSame(manifest, state.manifest());
        assertNull(state.snapshot());
        assertNull(state.workspaceReady());
        assertEquals(Map.of(), state.environment());
        assertEquals(Map.of(), state.exposedPorts());
        assertEquals(Map.of(), state.exposedPorts());
    }

    @Test
    void plainStateCarriesProviderFields() {
        Manifest manifest = Manifest.builder().build();
        SandboxSessionState state = new SandboxSessionState.Plain(
                manifest, null, "fp", "v1", true, Map.of("A", "1"),
                Map.of("8080", new ExposedPortEndpoint("localhost", 8080, false, null, null, null, null)));
        assertEquals("fp", state.snapshotFingerprint());
        assertEquals(Boolean.TRUE, state.workspaceReady());
        assertEquals("1", state.environment().get("A"));
        assertEquals(8080, state.exposedPorts().get("8080").port());
        assertThrows(IllegalArgumentException.class,
                () -> new SandboxSessionState.Plain(null, null, null, null, null, null, null));
    }
}
