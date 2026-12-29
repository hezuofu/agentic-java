package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HostedPathsTest {
    @TempDir
    Path baseDir;

    @Test
    void resolvesWithinBase() {
        Path resolved = HostedPaths.resolveWithin(baseDir, "a/b/c.txt");
        assertEquals(baseDir.resolve("a/b/c.txt").normalize(), resolved);
    }

    @Test
    void normalizesDotSegmentsInsideBase() {
        Path resolved = HostedPaths.resolveWithin(baseDir, "a/../b.txt");
        assertEquals(baseDir.resolve("b.txt").normalize(), resolved);
    }

    @Test
    void rejectsTraversal() {
        assertThrows(IllegalArgumentException.class,
                () -> HostedPaths.resolveWithin(baseDir, "../escape.txt"));
        assertThrows(IllegalArgumentException.class,
                () -> HostedPaths.resolveWithin(baseDir, "a/../../escape.txt"));
    }

    @Test
    void rejectsBlankPath() {
        assertThrows(IllegalArgumentException.class,
                () -> HostedPaths.resolveWithin(baseDir, "  "));
        assertThrows(IllegalArgumentException.class,
                () -> HostedPaths.resolveWithin(baseDir, null));
    }
}
