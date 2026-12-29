package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Manifest iteration and rendered descriptions, mirroring iterEntries/renderManifestDescription. */
class ManifestDescriptionTest {

    private static FileEntry file(String description) {
        return new FileEntry(new EntryCommon(description, false, null,
            io.agenticbox.sandbox.permissions.Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS), "");
    }

    private static DirEntry dir(Map<String, Entry> children, String description) {
        return new DirEntry(new EntryCommon(description, false, null,
            io.agenticbox.sandbox.permissions.Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS), children);
    }

    private static Manifest manifest(Map<String, Entry> entries, String root) {
        return Manifest.builder().root(root).entries(entries).build();
    }

    @Test
    void entriesAreWalkedBreadthFirstWithSortedSiblings() {
        Map<String, Entry> nested = new LinkedHashMap<>();
        nested.put("b.txt", file(null));
        nested.put("a.txt", file(null));
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("z.txt", file(null));
        entries.put("skills", dir(nested, "skills"));

        List<ManifestEntries.IterEntry> walked =
            ManifestEntries.iterEntries(manifest(entries, "/workspace"));

        assertEquals(List.of("skills", "z.txt", "skills/a.txt", "skills/b.txt"),
            walked.stream().map(ManifestEntries.IterEntry::logicalPath).toList());
        assertEquals(List.of(1, 1, 2, 2),
            walked.stream().map(ManifestEntries.IterEntry::depth).toList());
        assertEquals("/workspace/skills/a.txt", walked.get(2).absolutePath());
    }

    @Test
    void theRootSeparatorIsNotDoubled() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("tmp.txt", file(null));
        List<ManifestEntries.IterEntry> walked =
            ManifestEntries.iterEntries(manifest(entries, "/"));
        assertEquals("/tmp.txt", walked.get(0).absolutePath());
    }

    @Test
    void renderedLinesCarryPathAndDescription() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("skills", dir(Map.of("run.sh", file("runs the thing")), "skill dir"));

        ManifestDescription.Rendered rendered =
            ManifestDescription.render(manifest(entries, "/workspace"));

        assertEquals("/workspace\n"
            + "skills/ # /workspace/skills - skill dir\n"
            + "  run.sh # /workspace/skills/run.sh - runs the thing",
            rendered.text());
        assertEquals(2, rendered.renderedPaths());
        assertEquals(2, rendered.totalPaths());
    }

    @Test
    void lineBudgetStopsBeforeTheLineAndReportsTruncation() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("a.txt", file(null));
        entries.put("b.txt", file(null));
        entries.put("c.txt", file(null));

        ManifestDescription.Rendered rendered = ManifestDescription.render(
            manifest(entries, "/workspace"), new ManifestDescription.Options(null, 2, null));

        String text = rendered.text();
        assertTrue(text.contains("... (truncated 2 additional paths)"), text);
        assertTrue(text.contains(
            "Hint: increase depth, maxLines, or maxChars to see more of the manifest layout."), text);
        assertEquals(1, rendered.renderedPaths());
        assertEquals(3, rendered.totalPaths());
    }

    @Test
    void depthBudgetFiltersEntriesOutOfBothCounts() {
        Map<String, Entry> nested = Map.of("deep.txt", file(null));
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("skills", dir(nested, null));

        ManifestDescription.Rendered rendered = ManifestDescription.render(
            manifest(entries, "/workspace"), new ManifestDescription.Options(1, null, null));

        assertEquals(1, rendered.renderedPaths());
        assertEquals(1, rendered.totalPaths());
        assertFalse(rendered.text().contains("deep.txt"), rendered.text());
    }

    @Test
    void charBudgetStopsTheWalkInsteadOfSkipping() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("aaaaaaaaaa.txt", file(null));
        entries.put("b.txt", file(null));

        ManifestDescription.Rendered rendered = ManifestDescription.render(
            manifest(entries, "/workspace"), new ManifestDescription.Options(null, null, 60));

        // The first line fits exactly; the second would overflow, so the walk stops there and the
        // truncation notice has no room left either.
        assertEquals(1, rendered.renderedPaths());
        assertEquals(2, rendered.totalPaths());
        assertTrue(rendered.text().contains("aaaaaaaaaa.txt # /workspace/aaaaaaaaaa.txt"),
            rendered.text());
        assertFalse(rendered.text().contains("b.txt"), rendered.text());
    }

    @Test
    void aTinyBudgetDropsTheNoticesToo() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("a.txt", file(null));

        ManifestDescription.Rendered rendered = ManifestDescription.render(
            manifest(entries, "/workspace"), new ManifestDescription.Options(null, 1, 15));

        assertEquals("/workspace", rendered.text());
        assertEquals(0, rendered.renderedPaths());
        assertEquals(1, rendered.totalPaths());
    }

    @Test
    void emptyManifestsRenderJustTheRoot() {
        ManifestDescription.Rendered rendered = ManifestDescription.render(
            manifest(Map.of(), "/workspace"));
        assertEquals("/workspace", rendered.text());
        assertEquals(0, rendered.renderedPaths());
        assertEquals(0, rendered.totalPaths());
    }

    @Test
    void blankDescriptionsAddNothing() {
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("a.txt", file(""));

        ManifestDescription.Rendered rendered =
            ManifestDescription.render(manifest(entries, "/workspace"));

        assertEquals("/workspace\na.txt # /workspace/a.txt", rendered.text());
    }

    @Test
    void nestedChildNamesAreNormalizedWhenJoined() {
        Map<String, Entry> children = new LinkedHashMap<>();
        children.put("a.txt", file(null));
        Map<String, Entry> entries = new LinkedHashMap<>();
        entries.put("skills", dir(children, null));

        ManifestEntries.IterEntry entry = ManifestEntries.iterEntries(manifest(entries, "/workspace"))
            .get(1);

        assertEquals("skills/a.txt", entry.logicalPath());
        assertEquals("/workspace/skills/a.txt", entry.absolutePath());
    }
}
