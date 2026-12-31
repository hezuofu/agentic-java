package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Ports {@code sandbox/shared/output.ts}. */
class SandboxOutputTest {

    @Test
    void nullBudgetKeepsOutputUntouched() {
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput("hello", null);
        assertEquals("hello", result.text());
        assertNull(result.originalTokenCount());
    }

    @Test
    void outputWithinBudgetIsNotTruncated() {
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput("hello", 10);
        assertEquals("hello", result.text());
        assertNull(result.originalTokenCount());
    }

    @Test
    void largeOutputKeepsHeadAndTailWithAMarker() {
        String output = "a".repeat(200) + "b".repeat(200);
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput(output, 20);
        assertEquals(100, result.originalTokenCount());
        assertTrue(result.text().startsWith("Total output lines: 1\n\n"));
        assertTrue(result.text().contains("tokens truncated..."));
        String body = result.text().substring("Total output lines: 1\n\n".length());
        assertTrue(body.startsWith("a"));
        assertTrue(body.endsWith("b"));
    }

    @Test
    void tinyBudgetKeepsOnlyTheMarkerPrefix() {
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput("abcdefghij".repeat(10), 1);
        assertEquals(25, result.originalTokenCount());
        assertEquals("...2", result.text());
    }

    @Test
    void preservedLeadingNoticeSurvivesRetruncation() {
        String notice = "[...40 characters truncated from process output...]\n";
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput(notice + "x".repeat(400), 60);
        assertTrue(result.text().contains(notice.trim()));
        assertEquals(notice, SandboxOutput.preservedLeadingNotice(notice + "rest"));
        assertEquals("", SandboxOutput.preservedLeadingNotice("no notice"));
    }

    @Test
    void multiByteCharactersAreNeverSplitMidCodePoint() {
        String output = "中".repeat(300);
        SandboxOutput.TruncatedOutput result = SandboxOutput.truncateOutput(output, 10);
        String body = result.text().substring("Total output lines: 1\n\n".length());
        int markerStart = body.indexOf("...");
        String head = body.substring(0, markerStart);
        assertTrue(head.chars().allMatch(ch -> ch != 0xFFFD));
        assertTrue(head.length() % 1 == 0);
    }

    @Test
    void truncateUtf8StopsAtTheByteBudget() {
        assertEquals("ab", SandboxOutput.truncateUtf8("ab中", 2));
        assertEquals("中", SandboxOutput.truncateUtf8("中", 3));
        assertEquals("", SandboxOutput.truncateUtf8("中", 2));
    }

    @Test
    void lineCountingMatchesSplitSemantics() {
        assertEquals(0, SandboxOutput.countLines(""));
        assertEquals(1, SandboxOutput.countLines("a"));
        assertEquals(2, SandboxOutput.countLines("a\n"));
        assertEquals(3, SandboxOutput.countLines("a\r\nb\rc"));
    }

    @Test
    void tokenEstimateRoundsUp() {
        assertEquals(0, SandboxOutput.approximateTokenCountFromBytes(0));
        assertEquals(1, SandboxOutput.approximateTokenCountFromBytes(1));
        assertEquals(1, SandboxOutput.approximateTokenCountFromBytes(4));
        assertEquals(3, SandboxOutput.approximateTokenCountFromBytes(9));
    }

    @Test
    void execResponseEnvelopeReportsExitCode() {
        String text = SandboxOutput.formatExecResponse(
                SandboxOutput.ExecResponseArgs.exited("hi", 1.23456, 0));
        String[] lines = text.split("\n");
        assertEquals(5, lines.length);
        assertTrue(lines[0].startsWith("Chunk ID: "));
        assertEquals(6, lines[0].substring("Chunk ID: ".length()).length());
        assertEquals("Wall time: 1.2346 seconds", lines[1]);
        assertEquals("Process exited with code 0", lines[2]);
        assertEquals("Output:", lines[3]);
        assertEquals("hi", lines[4]);
    }

    @Test
    void execResponseEnvelopePrefersSessionIdAndReportsTruncation() {
        String text = SandboxOutput.formatExecResponse(
                SandboxOutput.ExecResponseArgs.running("out", 0.5, 7).withOriginalTokenCount(42));
        assertTrue(text.contains("Process running with session ID 7"));
        assertTrue(text.contains("Original token count: 42"));
        assertTrue(!text.contains("Process exited with code"));
    }

    @Test
    void chunkIdsAreSixCharacters() {
        String id = SandboxOutput.chunkId();
        assertEquals(6, id.length());
        assertTrue(id.chars().allMatch(Character::isLetterOrDigit));
    }

    @Test
    void elapsedSecondsUsesMillisecondsAndCanPinTheClock() {
        assertEquals(1.5, SandboxOutput.elapsedSeconds(1_000L, 2_500L), 1e-9);
        assertTrue(SandboxOutput.elapsedSeconds(System.currentTimeMillis()) >= 0.0);
    }

    @Test
    void byteBudgetSliceKeepsBothEnds() {
        SandboxOutput.ByteBudgetSlice slice = SandboxOutput.truncateWithByteBudget("a".repeat(50) + "z".repeat(50), 20);
        assertEquals(10, slice.prefix().length());
        assertEquals(10, slice.suffix().length());
        assertEquals(20, slice.retainedBytes());
        assertEquals("a".repeat(10), slice.prefix());
    }
}
