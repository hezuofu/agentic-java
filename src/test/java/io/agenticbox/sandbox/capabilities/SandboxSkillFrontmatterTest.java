package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** SKILL.md frontmatter parsing, including the YAML subset the sandbox relies on. */
class SandboxSkillFrontmatterTest {

    @Test
    void documentsWithoutFrontmatterYieldNothing() {
        assertTrue(SandboxSkillFrontmatter.parse("# Just a heading\n\nbody").isEmpty());
        assertTrue(SandboxSkillFrontmatter.parse("").isEmpty());
    }

    @Test
    void unterminatedFrontmatterIsIgnored() {
        assertTrue(SandboxSkillFrontmatter.parse("---\nname: foo\n").isEmpty());
    }

    @Test
    void plainValuesAndCommentsAreRead() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: pdf-tools\n# a comment line\ndescription: Work with PDFs\n---\nbody\n");

        assertEquals("pdf-tools", metadata.get("name"));
        assertEquals("Work with PDFs", metadata.get("description"));
    }

    @Test
    void quotedValuesAreUnquoted() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: \"quoted name\"\ndescription: 'single quoted'\n---\n");

        assertEquals("quoted name", metadata.get("name"));
        assertEquals("single quoted", metadata.get("description"));
    }

    @Test
    void literalBlockScalarsKeepNewlines() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\ndescription: |\n  first line\n  second line\n---\n");

        assertEquals("first line\nsecond line", metadata.get("description"));
    }

    @Test
    void foldedBlockScalarsJoinWithSpaces() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\ndescription: >\n  first line\n  second line\n---\n");

        assertEquals("first line second line", metadata.get("description"));
    }

    @Test
    void foldedBlocksKeepBlankLineBreaks() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\ndescription: >\n  para one\n\n  para two\n---\n");

        assertEquals("para one\npara two", metadata.get("description"));
    }

    @Test
    void moreIndentedContinuationKeepsItsLineBreaks() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\ndescription: >\n  intro\n    code line\n---\n");

        assertEquals("intro\n  code line", metadata.get("description"));
    }

    @Test
    void explicitIndentationIndicatorIsHonored() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\ndescription: |2\n    indented text\n---\n");

        // The final value is trimmed, like TS, so the indicator only decides how much indent is\n        // sliced off the raw lines.\n        assertEquals("indented text", metadata.get("description"));
    }

    @Test
    void nestedKeysAreIgnored() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\nmetadata:\n  nested: value\n---\n");

        assertEquals("tool", metadata.get("name"));
        assertTrue(metadata.containsKey("metadata"));
        assertFalse(metadata.containsKey("nested"), metadata.toString());
    }

    @Test
    void wrappedDescriptionContinuationIsFolded() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\ndescription:\n  Use this skill for\n  multi-step PDF work.\n---\n");

        assertEquals("Use this skill for multi-step PDF work.", metadata.get("description"));
    }

    @Test
    void emptyValueForKeyWithoutBodyIsBlank() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\ncompatibility:\n---\n");

        assertEquals("", metadata.get("compatibility"));
    }

    @Test
    void aDeeperIndentedDelimiterIsTreatedAsContinuationText() {
        // Matches TS: only a delimiter at or above the first line's indent ends the frontmatter, so
        // an indented "---" becomes part of the previous plain scalar.
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\nname: tool\n  ---\ndescription: kept\n---\n");

        assertEquals("tool ---", metadata.get("name"));
        assertEquals("kept", metadata.get("description"));
    }

    @Test
    void commentsInsideAPlainContinuationAreSkipped() {
        Map<String, String> metadata = SandboxSkillFrontmatter.parse(
            "---\ndescription:\n  first part\n  # not description text\n  second part\n---\n");

        assertEquals("first part second part", metadata.get("description"));
    }
}
