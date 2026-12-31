package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.ViewImageArgs;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;
import io.agenticbox.tools.hosted.LocalEditor;
import io.agenticbox.types.protocol.ToolOutputImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tool construction, transport selection and execution for the filesystem capability. */
class FilesystemCapabilityToolsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final byte[] PNG = {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00};

    /** Session stub: only the editor and view-image hooks are real. */
    private static final class StubSession implements SandboxSession {
        private final Editor editor;
        private final ToolOutputImage image;
        private final RuntimeException imageFailure;

        StubSession(Editor editor, ToolOutputImage image, RuntimeException imageFailure) {
            this.editor = editor;
            this.image = image;
            this.imageFailure = imageFailure;
        }

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Editor createEditor(String runAs) {
            return editor;
        }

        @Override
        public ToolOutputImage viewImage(ViewImageArgs args) {
            if (imageFailure != null) {
                throw imageFailure;
            }
            return image;
        }

        @Override
        public void close() {
        }
    }

    /** Session without editor or image support. */
    private static final class BareSession implements SandboxSession {
        @Override
        public String backendId() {
            return "bare";
        }

        @Override
        public SandboxExecResult execCommand(ExecCommandArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public byte[] readFile(String path, long maxBytes) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeFile(String path, byte[] content) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SandboxDirectoryEntry> listDirectory(String path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String path) {
            return false;
        }

        @Override
        public byte[] createSnapshot() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void restoreSnapshot(byte[] data) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }

    /** A model class the transport probe treats as Chat Completions. */
    private static final class ChatCompletionsModel {
    }

    private static Agent.Tool toolNamed(List<Object> tools, String name) {
        for (Object tool : tools) {
            if (tool instanceof Agent.Tool agentTool && agentTool.spec().name().equals(name)) {
                return agentTool;
            }
        }
        throw new AssertionError("missing Agent.Tool: " + name);
    }

    private static JsonNode run(Agent.Tool tool, String arguments) throws Exception {
        return tool.handler().run(new Agent.Context("run", "agent", "call", null),
                MAPPER.readTree(arguments));
    }

    @Test
    void requiresAnEditorFromTheSession() {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new BareSession());
        UserError error = assertThrows(UserError.class, capability::tools);
        assertEquals(FilesystemCapability.MISSING_EDITOR_MESSAGE, error.getMessage());
    }

    @Test
    void buildsViewImageAndHostedApplyPatchForStructuredModels(@TempDir Path root) {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root),
                new ToolOutputImage(PNG, "image/png"), null));
        capability.bindModel("structured", new Object());

        List<Object> tools = capability.tools();
        assertEquals(2, tools.size());
        Agent.Tool viewImage = (Agent.Tool) tools.get(0);
        assertEquals("view_image", viewImage.spec().name());
        assertEquals(FilesystemCapability.VIEW_IMAGE_STRUCTURED_DESCRIPTION,
                viewImage.spec().description());
        assertInstanceOf(ApplyPatchTool.class, tools.get(1));
    }

    @Test
    void fallsBackToTextAndFunctionToolsForChatCompletions(@TempDir Path root) {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root),
                new ToolOutputImage(PNG, "image/png"), null));
        capability.bindModel("chat", new ChatCompletionsModel());

        List<Object> tools = capability.tools();
        Agent.Tool viewImage = (Agent.Tool) tools.get(0);
        assertEquals(FilesystemCapability.VIEW_IMAGE_TEXT_DESCRIPTION,
                viewImage.spec().description());
        Agent.Tool applyPatch = assertInstanceOf(Agent.Tool.class, tools.get(1));
        assertFalse(applyPatch.spec().strict());
        assertNotNull(applyPatch.spec().inputSchema().get("properties").get("patch"));
    }

    @Test
    void viewImageReturnsStructuredImageForStructuredModels(@TempDir Path root) throws Exception {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root),
                new ToolOutputImage(PNG, "image/png"), null));
        capability.bindModel("structured", new Object());

        JsonNode output = run(toolNamed(capability.tools(), "view_image"),
                "{\"path\": \"/workspace/a.png\"}");
        assertEquals("image", output.path("type").asText());
        assertEquals("image/png", output.path("image").path("mediaType").asText());
        assertEquals(new ToolOutputImage(PNG, "image/png").toJson().toString(), output.toString());
    }

    @Test
    void viewImageReturnsDataUrlForChatCompletions(@TempDir Path root) throws Exception {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root),
                new ToolOutputImage(PNG, "image/png"), null));
        capability.bindModel("chat", new ChatCompletionsModel());

        JsonNode output = run(toolNamed(capability.tools(), "view_image"), "{\"path\": \"a.png\"}");
        assertTrue(output.isTextual());
        assertTrue(output.asText().startsWith("data:image/png;base64,"), output.asText());
    }

    @Test
    void viewImageFailureBecomesActionableText(@TempDir Path root) {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root), null,
                new UserError("Image file not found: a.png")));
        capability.bindModel("chat", new ChatCompletionsModel());

        assertEquals("image path `a.png` was not found",
                FilesystemCapability.renderImageForTextTransport(
                        capability.viewImage(capability.session(), "a.png")));
    }

    @Test
    void mapsEveryImageViewErrorShape() {
        assertMapping("Image file not found: p", "image path `p` was not found");
        assertMapping("Image path is not a file: p", "image path `p` is not a file");
        assertMapping("Image file exceeds the 10 MB limit: p",
                "image path `p` exceeded the allowed size of 10MB; resize or compress the image "
                        + "and try again");
        assertMapping("Unsupported image format for view_image: p",
                "image path `p` is not a supported image file");
        assertMapping("something else", "unable to read image at `p`: UserError");
    }

    private static void assertMapping(String message, String expected) {
        assertEquals(expected,
                FilesystemCapability.renderViewImageError("p", new UserError(message)));
    }

    @Test
    void missingViewImageSupportIsReportedNotFaked() {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new BareSession());
        assertEquals("unable to read image at `a.png`: UserError",
                FilesystemCapability.renderImageForTextTransport(
                        capability.viewImage(capability.session(), "a.png")));
    }

    @Test
    void applyPatchFunctionToolCreatesAFile(@TempDir Path root) throws Exception {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root), null, null));
        capability.bindModel("chat", new ChatCompletionsModel());

        Agent.Tool tool = toolNamed(capability.tools(), "apply_patch");
        JsonNode output = run(tool, MAPPER.writeValueAsString(
                "*** Begin Patch\n*** Add File: notes/a.txt\n+hello\n*** End Patch"));
        assertEquals("Created file notes/a.txt", output.asText());
        assertEquals("hello", Files.readString(root.resolve("notes/a.txt")));
    }

    @Test
    void applyPatchFunctionToolReturnsParseErrors(@TempDir Path root) throws Exception {
        FilesystemCapability capability = new FilesystemCapability();
        capability.bind(new StubSession(new LocalEditor(root), null, null));
        capability.bindModel("chat", new ChatCompletionsModel());

        // A plain string that is not JSON and not a freeform patch fails as JSON, like the reference.
        assertTrue(run(toolNamed(capability.tools(), "apply_patch"),
                MAPPER.writeValueAsString("nope")).asText().startsWith("Invalid apply_patch JSON: "));
    }

    @Test
    void applyPatchOutputsAreJoinedAndFailuresAreText() {
        Editor editor = new Editor() {
            @Override
            public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation,
                                               EditorInvocationContext context) {
                return ApplyPatchResult.completed("created " + operation.path());
            }

            @Override
            public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation,
                                               EditorInvocationContext context) {
                return ApplyPatchResult.failed("no such hunk");
            }

            @Override
            public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation,
                                               EditorInvocationContext context) {
                throw new IllegalStateException("boom");
            }
        };
        assertEquals("created a\nPatch failed: no such hunk\nFailed to apply patch: boom",
                FilesystemCapability.applyPatchOperations(editor, List.of(
                        new ApplyPatchOperation.CreateFile("a", "+x\n"),
                        new ApplyPatchOperation.UpdateFile("b", "-y\n", null),
                        new ApplyPatchOperation.DeleteFile("c")), null));
    }

    @Test
    void noOutputsStillReportSuccess() {
        Editor editor = new Editor() {
            @Override
            public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation,
                                               EditorInvocationContext context) {
                return null;
            }

            @Override
            public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation,
                                               EditorInvocationContext context) {
                return null;
            }

            @Override
            public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation,
                                               EditorInvocationContext context) {
                return null;
            }
        };
        assertEquals("Patch applied.", FilesystemCapability.applyPatchOperations(
                editor, List.of(new ApplyPatchOperation.DeleteFile("c")), null));
    }

    @Test
    void configureToolsSeesTheBuiltTools(@TempDir Path root) {
        FilesystemCapability capability = new FilesystemCapability(
                FilesystemArgs.of(tools -> tools.subList(0, 1)));
        capability.bind(new StubSession(new LocalEditor(root), null, null));
        assertEquals(1, capability.tools().size());
    }
}

