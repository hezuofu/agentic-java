package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxWorkspaceArchiveReadError;
import io.agenticbox.sandbox.error.SandboxWorkspaceReadNotFoundError;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports {@code sandbox/shared/pathProbe.ts}. */
class SandboxPathProbeTest {

    private static SandboxPathProbe.SandboxPathProbeResult exit(int status) {
        return SandboxPathProbe.SandboxPathProbeResult.exit(status);
    }

    @Test
    void directSuccessNeedsNoFallback() {
        List<String> commands = new ArrayList<>();
        boolean exists = SandboxPathProbe.probeSandboxPathExists(
                new SandboxPathProbe.SandboxPathProbeOptions("/workspace/x", command -> {
                    commands.add(command);
                    return exit(0);
                }, null));
        assertTrue(exists);
        assertEquals(List.of("test -e '/workspace/x'"), commands);
    }

    @Test
    void missingPathDiagnosticMeansNotFound() {
        boolean exists = SandboxPathProbe.probeSandboxPathExists(
                new SandboxPathProbe.SandboxPathProbeOptions("/workspace/x", command ->
                        new SandboxPathProbe.SandboxPathProbeResult(1, "", "", null, false, null)
                                .withOutput("", "find: /workspace/x: No such file or directory"), null));
        assertFalse(exists);
    }

    @Test
    void silentStatusOneTriggersSymlinkFallbackAndMissing() {
        List<String> commands = new ArrayList<>();
        SandboxPathProbe.CommandRunner runner = command -> {
            commands.add(command);
            return exit(1);
        };
        boolean exists = SandboxPathProbe.probeSandboxPathExists(
                SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", runner));
        assertFalse(exists);
        assertEquals(2, commands.size());
        assertTrue(commands.get(1).contains("OPENAI_AGENTS_READ_PATH_PROBE_V1"));
        assertTrue(commands.get(1).startsWith("test -e '/workspace/x' || (path='/workspace/x';"));
    }

    @Test
    void fallbackSuccessMeansPresent() {
        List<String> commands = new ArrayList<>();
        SandboxPathProbe.CommandRunner runner = command -> {
            commands.add(command);
            return commands.size() == 1 ? exit(1) : exit(0);
        };
        assertTrue(SandboxPathProbe.probeSandboxPathExists(
                SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", runner)));
    }

    @Test
    void unexpectedStatusRaisesArchiveReadError() {
        SandboxWorkspaceArchiveReadError error = assertThrows(SandboxWorkspaceArchiveReadError.class, () ->
                SandboxPathProbe.probeSandboxPathExists(
                        SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", command -> exit(2))));
        assertTrue(error.getMessage().startsWith("Failed to determine whether sandbox path exists: /workspace/x"));
        assertEquals("/workspace/x", error.details().get("path"));
        assertEquals(2, error.details().get("status"));
        assertEquals(false, error.details().get("timedOut"));
    }

    @Test
    void customErrorFactoryWins() {
        IllegalStateException error = assertThrows(IllegalStateException.class, () ->
                SandboxPathProbe.probeSandboxPathExists(
                        SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", command -> exit(2))
                                .withCreateError(result -> new IllegalStateException("boom"))));
        assertEquals("boom", error.getMessage());
    }

    @Test
    void processFailureIsNeverTreatedAsMissing() {
        SandboxPathProbe.SandboxPathProbeResult timedOut =
                new SandboxPathProbe.SandboxPathProbeResult(1, "", "", null, true, null);
        assertThrows(SandboxWorkspaceArchiveReadError.class, () ->
                SandboxPathProbe.probeSandboxPathExists(
                        SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", command -> timedOut)));
    }

    @Test
    void directoryProbeReturnsFalseForSilentStatusOne() {
        List<String> commands = new ArrayList<>();
        SandboxPathProbe.CommandRunner runner = command -> {
            commands.add(command);
            return exit(commands.size() == 1 ? 0 : 1);
        };
        assertFalse(SandboxPathProbe.probeSandboxDirectoryExists(
                SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", runner)));
        assertEquals("test -d '/workspace/x' && test -x '/workspace/x'", commands.get(1));
    }

    @Test
    void directoryProbeReturnsFalseWhenPathMissing() {
        assertFalse(SandboxPathProbe.probeSandboxDirectoryExists(
                SandboxPathProbe.SandboxPathProbeOptions.of("/workspace/x", command ->
                        new SandboxPathProbe.SandboxPathProbeResult(1, "", "", null, false, null)
                                .withOutput("", "find: /workspace/x: No such file or directory"))));
    }

    @Test
    void notFoundClassificationCoversBothErrorShapes() {
        assertTrue(SandboxPathProbe.isSandboxPathNotFoundError(
                new SandboxWorkspaceReadNotFoundError("nope", Map.of("path", "/x"))));
        assertTrue(SandboxPathProbe.isSandboxPathNotFoundError(
                new SandboxWorkspaceArchiveReadError("nope", Map.of("code", "ENOENT"))));
        assertTrue(SandboxPathProbe.isSandboxPathNotFoundError(
                new SandboxWorkspaceArchiveReadError("nope", Map.of("code", "workspace_read_not_found"))));
        assertFalse(SandboxPathProbe.isSandboxPathNotFoundError(new RuntimeException("other")));
        assertFalse(SandboxPathProbe.isSandboxPathNotFoundError(null));
    }

    @Test
    void diagnosticsMatchTheProbedPathOnly() {
        assertTrue(SandboxPathProbe.isMissingPathDiagnostic(
                "ls: /workspace/x: No such file or directory", "/workspace/x"));
        assertTrue(SandboxPathProbe.isMissingPathDiagnostic("/workspace/x does not exist", "/workspace/x"));
        assertTrue(SandboxPathProbe.isMissingPathDiagnostic("missing file: /workspace/x", "/workspace/x"));
        assertFalse(SandboxPathProbe.isMissingPathDiagnostic(
                "/workspace/y: No such file or directory", "/workspace/x"));
        assertFalse(SandboxPathProbe.isMissingPathDiagnostic("permission denied", "/workspace/x"));
    }

    @Test
    void shellQuoteWrapsSingleQuotes() {
        assertEquals("'plain'", SandboxPathProbe.shellQuote("plain"));
        assertEquals("'a'\"'\"'b'", SandboxPathProbe.shellQuote("a'b"));
    }

    @Test
    void probeScriptKeepsTheDocumentedHeader() {
        String script = SandboxPathProbe.readPathProbeScript();
        assertTrue(script.contains("OPENAI_AGENTS_READ_PATH_PROBE_V1"));
        assertTrue(script.contains("resolve_probe_path"));
        assertTrue(script.contains("lookup_retries"));
        assertTrue(script.strip().endsWith("done"));
    }
}
