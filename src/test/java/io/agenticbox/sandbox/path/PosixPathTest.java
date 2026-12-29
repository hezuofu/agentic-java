package io.agenticbox.sandbox.path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PosixPathTest {

    @Test
    void normalizesAbsolutePaths() {
        assertEquals("/a/b", PosixPath.normalizePosixPath("/a/./b"));
        assertEquals("/b", PosixPath.normalizePosixPath("/a/../b"));
        assertEquals("/", PosixPath.normalizePosixPath("/a/.."));
        assertEquals("/a", PosixPath.normalizePosixPath("/a/"));
    }

    @Test
    void normalizesRelativePaths() {
        assertEquals("a/b", PosixPath.normalizePosixPath("a/./b"));
        assertEquals(".", PosixPath.normalizePosixPath("../.."));
        assertEquals("b", PosixPath.normalizePosixPath("a/../b"));
    }

    @Test
    void detectsParentSegments() {
        assertTrue(PosixPath.hasParentPathSegment("/a/../b"));
        assertFalse(PosixPath.hasParentPathSegment("/a/b"));
        assertTrue(PosixPath.hasEscapingParentPathSegment("../a"));
        assertFalse(PosixPath.hasEscapingParentPathSegment("a/../b"));
    }

    @Test
    void detectsBackslashes() {
        assertTrue(PosixPath.hasBackslashPathSeparator("a\\b"));
        assertFalse(PosixPath.hasBackslashPathSeparator("a/b"));
    }

    @Test
    void containmentChecks() {
        assertTrue(PosixPath.isUnderPosixPath("/workspace/a", "/workspace"));
        assertTrue(PosixPath.isUnderPosixPath("/workspace", "/workspace"));
        assertFalse(PosixPath.isUnderPosixPath("/other/a", "/workspace"));
        assertEquals("a", PosixPath.relativePosixPathWithinRoot("/workspace", "/workspace/a"));
        assertNull(PosixPath.relativePosixPathWithinRoot("/workspace", "/other"));
    }

    @Test
    void dirnameBehavior() {
        assertEquals("/a", PosixPath.posixDirname("/a/b"));
        assertEquals("/", PosixPath.posixDirname("/a"));
        assertEquals("/", PosixPath.posixDirname("/"));
    }
}
