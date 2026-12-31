package io.agenticbox.testing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors the scripted sandbox cases in test/testing. */
class ScriptedSandboxSessionTest {

    private static final ExecCommandArgs ECHO = ExecCommandArgs.builder("echo hi").build();

    @Test
    void consumesStepsInOrderAndRecordsCalls() {
        var exec = SandboxExecResult.builder().stdout("hi\n").exitCode(0).build();
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("execCommand", exec),
                ScriptedSandboxSession.Step.result("readFile", "content".getBytes()),
                ScriptedSandboxSession.Step.result("exists", true)));

        assertEquals("hi\n", session.execCommand(ECHO).stdout());
        assertArrayEquals("content".getBytes(), session.readFile("a.txt", 100));
        assertTrue(session.exists("a.txt"));
        assertEquals(0, session.remainingSteps());
        session.assertComplete();

        assertEquals(List.of("execCommand", "readFile", "exists"),
                session.calls().stream().map(ScriptedSandboxSession.Call::method).toList());
        assertEquals(List.of("a.txt", 100L), session.calls().get(1).args());
    }

    @Test
    void unexpectedMethodFailsWithExpectedMethod() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("readFile", new byte[0])));

        var failure = assertThrows(UnexpectedSandboxCallException.class,
                () -> session.execCommand(ECHO));
        assertEquals("execCommand", failure.actualMethod());
        assertEquals("readFile", failure.expectedMethod());
        assertEquals(1, failure.remainingSteps());
        assertEquals(0, failure.callIndex());
    }

    @Test
    void callWithoutScriptedStepsFails() {
        var session = new ScriptedSandboxSession(List.of());
        var failure = assertThrows(UnexpectedSandboxCallException.class, session::close);
        assertEquals("close", failure.actualMethod());
        assertEquals(null, failure.expectedMethod());
    }

    @Test
    void matcherRejectionRaisesMatcherError() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("exists", false,
                        call -> "missing.txt".equals(call.args().get(0)))));

        var failure = assertThrows(SandboxCallMatcherException.class,
                () -> session.exists("present.txt"));
        assertEquals("exists", failure.method());
        assertEquals(0, failure.callIndex());
    }

    @Test
    void errorStepThrowsScriptedFailure() {
        var boom = new IllegalStateException("sandbox exploded");
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.error("close", boom)));

        var failure = assertThrows(IllegalStateException.class, session::close);
        assertEquals("sandbox exploded", failure.getMessage());
    }

    @Test
    void responderSeesRecordedCall() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.respond("listDirectory",
                        call -> List.of(SandboxDirectoryEntry.of("a.txt",
                                "/workspace/" + call.args().get(0), SandboxDirectoryEntry.Type.FILE)))));

        var entries = session.listDirectory("workspace");
        assertEquals(1, entries.size());
        assertEquals("/workspace/workspace", entries.get(0).path());
    }

    @Test
    void assertCompleteReportsPendingMethods() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("close", null),
                ScriptedSandboxSession.Step.result("readFile", new byte[0])));

        var failure = assertThrows(UnconsumedSandboxStepsException.class, session::assertComplete);
        assertEquals(2, failure.remainingSteps());
        assertEquals(List.of("close", "readFile"), failure.pendingMethods());
    }

    @Test
    void wrongResultTypeSurfacesAsIllegalState() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("exists", "not-a-boolean")));

        var failure = assertThrows(IllegalStateException.class, () -> session.exists("a"));
        assertTrue(failure.getMessage().contains("Boolean"));
    }

    @Test
    void ptySupportIsScripted() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("supportsPty", false)));

        assertFalse(session.supportsPty());
    }

    @Test
    void snapshotResultsRoundTrip() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("createSnapshot", new byte[] {1, 2, 3}),
                ScriptedSandboxSession.Step.result("restoreSnapshot", null),
                ScriptedSandboxSession.Step.result("close", null)));

        assertArrayEquals(new byte[] {1, 2, 3}, session.createSnapshot());
        session.restoreSnapshot(new byte[] {4});
        session.close();
        assertInstanceOf(ScriptedSandboxSession.class, session);
    }

    @Test
    void createEditorIsScriptedAndAllowsNull() {
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("createEditor", null)));

        assertNull(session.createEditor("alice"));
        assertEquals(List.of("createEditor"), session.calls().stream()
                .map(ScriptedSandboxSession.Call::method).toList());
        assertEquals(List.of("alice"), session.calls().get(0).args());
        session.assertComplete();
    }

    @Test
    void viewImageIsScriptedAndRecordsArgs() {
        var image = new io.agenticbox.types.protocol.ToolOutputImage("png".getBytes(), "image/png");
        var args = new io.agenticbox.sandbox.session.ViewImageArgs("/workspace/a.png", "bob");
        var session = new ScriptedSandboxSession(List.of(
                ScriptedSandboxSession.Step.result("viewImage", image)));

        assertSame(image, session.viewImage(args));
        assertEquals(List.of(args), session.calls().get(0).args());
        session.assertComplete();
    }

    @Test
    void unscriptedCreateEditorFailsAsUnexpectedCall() {
        var session = new ScriptedSandboxSession(List.of());
        assertThrows(UnexpectedSandboxCallException.class, () -> session.createEditor("alice"));
        assertEquals(1, session.calls().size());
    }
}
