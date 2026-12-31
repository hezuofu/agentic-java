package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.tools.hosted.ApplyPatchOperation;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Parser parity for the {@code apply_patch} function tool, mirroring filesystem.ts. */
class FilesystemPatchParserTest {

    private static FilesystemPatchParser.Ok ok(FilesystemPatchParser.Result result) {
        return assertInstanceOf(FilesystemPatchParser.Ok.class, result);
    }

    private static String error(FilesystemPatchParser.Result result) {
        return assertInstanceOf(FilesystemPatchParser.Failure.class, result).error();
    }

    @Test
    void parsesFreeformAddUpdateDelete() {
        String patch = String.join("\n",
                "*** Begin Patch",
                "*** Add File: a.txt",
                "+hello",
                "+world",
                "*** Update File: b.txt",
                "-old",
                "+new",
                "*** Delete File: c.txt",
                "*** End Patch");
        List<ApplyPatchOperation> operations = ok(FilesystemPatchParser.parseInput(patch)).operations();
        assertEquals(3, operations.size());
        ApplyPatchOperation.CreateFile create = assertInstanceOf(
                ApplyPatchOperation.CreateFile.class, operations.get(0));
        assertEquals("a.txt", create.path());
        assertEquals("+hello\n+world\n", create.diff());
        ApplyPatchOperation.UpdateFile update = assertInstanceOf(
                ApplyPatchOperation.UpdateFile.class, operations.get(1));
        assertEquals("b.txt", update.path());
        assertEquals("-old\n+new\n", update.diff());
        assertTrue(update.moveTo() == null);
        assertInstanceOf(ApplyPatchOperation.DeleteFile.class, operations.get(2));
    }

    @Test
    void parsesUpdateWithMoveToAndNoDiff() {
        String patch = String.join("\n",
                "*** Begin Patch",
                "*** Update File: old/name.txt",
                "*** Move to: new/name.txt",
                "*** End Patch");
        ApplyPatchOperation.UpdateFile update = assertInstanceOf(
                ApplyPatchOperation.UpdateFile.class,
                ok(FilesystemPatchParser.parseInput(patch)).operations().get(0));
        assertEquals("old/name.txt", update.path());
        assertEquals("new/name.txt", update.moveTo());
        assertEquals("", update.diff());
    }

    @Test
    void toleratesLeadingWhitespaceBeforeBeginPatch() {
        String patch = "\n  *** Begin Patch\n*** Add File: x\n+y\n*** End Patch\n";
        assertEquals(1, ok(FilesystemPatchParser.parseInput(patch)).operations().size());
    }

    @Test
    void parsesStructuredPayloadShapes() {
        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "{\"patch\":\"*** Begin Patch\\n*** Delete File: a.txt\\n*** End Patch\"}"))
                .operations().size());

        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "{\"command\":[\"apply_patch\",\"*** Begin Patch\\n*** Delete File: a.txt\\n"
                        + "*** End Patch\"]}")).operations().size());

        List<ApplyPatchOperation> fromArray = ok(FilesystemPatchParser.parseInput(
                "[{\"type\":\"delete_file\",\"path\":\"a.txt\"},"
                        + "{\"type\":\"delete_file\",\"path\":\"b.txt\"}]")).operations();
        assertEquals(2, fromArray.size());

        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "{\"operations\":[{\"type\":\"delete_file\",\"path\":\"a.txt\"}]}")).operations()
                .size());

        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "{\"operation\":{\"type\":\"delete_file\",\"path\":\"a.txt\"}}")).operations()
                .size());

        // A bare operation object is the last resort.
        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "{\"type\":\"delete_file\",\"path\":\"a.txt\"}")).operations().size());

        // A bare JSON string patch.
        assertEquals(1, ok(FilesystemPatchParser.parseInput(
                "\"*** Begin Patch\\n*** Delete File: a.txt\\n*** End Patch\"")).operations()
                .size());
    }

    @Test
    void reportsVerbatimParseErrors() {
        assertEquals("apply_patch input must start with \"*** Begin Patch\".",
                error(FilesystemPatchParser.parseInput("{\"patch\":\"*** Add File: a.txt\"}")));

        assertEquals("apply_patch input must end with \"*** End Patch\".",
                error(FilesystemPatchParser.parseInput("*** Begin Patch\n*** Delete File: a.txt")));

        assertEquals("Invalid apply_patch file operation header: nope",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\nnope\n*** End Patch")));

        assertEquals("Missing path in apply_patch header: *** Add File: ",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\n*** Add File: \n+x\n*** End Patch")));

        assertEquals("Invalid Add File line: -x",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\n*** Add File: a\n-x\n*** End Patch")));

        assertEquals("Add File patch for a must include at least one + line.",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\n*** Add File: a\n*** End Patch")));

        assertEquals("Delete File patch for a must not include a diff.",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\n*** Delete File: a\n+x\n*** End Patch")));

        assertEquals("Update File patch for a must include a hunk.",
                error(FilesystemPatchParser.parseInput(
                        "*** Begin Patch\n*** Update File: a\n*** End Patch")));

        assertEquals("apply_patch input must include at least one file operation.",
                error(FilesystemPatchParser.parseInput("*** Begin Patch\n*** End Patch")));

        assertEquals("apply_patch input must include an operation.",
                error(FilesystemPatchParser.parseInput("[]")));

        assertEquals("apply_patch input must be an object or array.",
                error(FilesystemPatchParser.parseInput("5")));

        assertTrue(error(FilesystemPatchParser.parseInput("{not json"))
                .startsWith("Invalid apply_patch JSON: "));

        assertTrue(error(FilesystemPatchParser.parseInput("{\"type\":\"rename_file\"}"))
                .startsWith("Invalid apply_patch operation: "));
    }
}

