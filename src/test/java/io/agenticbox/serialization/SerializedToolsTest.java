package io.agenticbox.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.types.Aliases;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tool, handoff and output-type wire shapes, mirroring the Serialized* types in model.ts. */
class SerializedToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static Model.ToolSpec spec() {
        return new Model.ToolSpec("lookup", "Looks things up", JSON.createObjectNode()
                .put("type", "object"), true, true, JSON.createObjectNode().put("k", "v"),
                List.of(Model.ToolAllowedCaller.DIRECT, Model.ToolAllowedCaller.PROGRAMMATIC),
                null);
    }

    @Test
    void functionRoundTripKeepsEveryOptionalField() {
        var tool = SerializedTool.Function.of(spec(),
                JSON.createObjectNode().put("type", "object"), "ns", "grouped");

        var json = tool.toJson();
        assertEquals("function", json.get("type").textValue());
        assertEquals("lookup", json.get("name").textValue());
        assertEquals("Looks things up", json.get("description").textValue());
        assertTrue(json.get("strict").booleanValue());
        assertTrue(json.get("deferLoading").booleanValue());
        assertEquals("v", json.get("providerData").get("k").textValue());
        assertEquals("direct", json.get("allowedCallers").get(0).textValue());
        assertEquals("ns", json.get("namespace").textValue());
        assertEquals("grouped", json.get("namespaceDescription").textValue());
        assertTrue(json.has("outputSchema"));

        var parsed = assertInstanceOf(SerializedTool.Function.class, SerializedTool.parse(json));
        assertEquals(tool.allowedCallers(), parsed.allowedCallers());
        assertEquals("ns", parsed.namespace());
        assertEquals(tool.parameters(), parsed.parameters());
    }

    @Test
    void functionOmitsAbsentOptionals() {
        var spec = new Model.ToolSpec("plain", "", JSON.createObjectNode());
        var json = SerializedTool.Function.of(spec, null).toJson();

        assertFalse(json.has("deferLoading"));
        assertFalse(json.has("providerData"));
        assertFalse(json.has("allowedCallers"), "an empty caller list is written as absent");
        assertFalse(json.has("outputSchema"));
        assertFalse(json.has("namespace"));
    }

    @Test
    void computerCarriesEnvironmentAndDimensions() {
        var tool = io.agenticbox.tools.hosted.ComputerTool.computerTool(new FakeComputer());
        var serialized = SerializedTool.Computer.of(tool, new FakeComputer());

        var json = serialized.toJson();

        assertEquals("computer", json.get("type").textValue());
        assertEquals("windows", json.get("environment").textValue());
        assertEquals(1280, json.get("dimensions").get(0).intValue());
        assertEquals(800, json.get("dimensions").get(1).intValue());
        assertInstanceOf(SerializedTool.Computer.class, SerializedTool.parse(json));
    }

    @Test
    void shellAndApplyPatchRoundTrip() {
        var shellTool = new io.agenticbox.tools.hosted.ShellTool("shell",
                new io.agenticbox.tools.hosted.ShellToolEnvironment.ContainerReference("ctr"),
                null, null, null, null);
        var shell = SerializedTool.parse(SerializedTool.Shell.of(shellTool).toJson());
        assertEquals("shell", shell.type());
        assertEquals("shell", shell.name());

        var patchTool = new io.agenticbox.tools.hosted.ApplyPatchTool("apply_patch",
                new NoopEditor(), null, null, null, null);
        var patch = SerializedTool.parse(SerializedTool.ApplyPatch.of(patchTool).toJson());
        assertEquals("apply_patch", patch.type());
    }

    @Test
    void unknownTypesFallBackToHosted() {
        var node = JSON.createObjectNode().put("type", "hosted_mcp").put("name", "mcp");
        node.set("providerData", JSON.createObjectNode().put("server_label", "srv"));

        var parsed = assertInstanceOf(SerializedTool.Hosted.class, SerializedTool.parse(node));

        assertEquals("hosted_mcp", parsed.type());
        assertEquals("srv", parsed.toJson().get("providerData").get("server_label").textValue());
    }

    @Test
    void malformedDefinitionsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> SerializedTool.parse(JSON.createObjectNode().put("name", "x")));
        assertThrows(IllegalArgumentException.class,
                () -> SerializedTool.parse(JSON.createObjectNode().put("type", "function")));
        assertThrows(IllegalArgumentException.class, () -> SerializedTool.parse(null));
        var badCallers = JSON.createObjectNode().put("type", "function").put("name", "x");
        badCallers.set("allowedCallers", JSON.createArrayNode().add(7));
        assertThrows(IllegalArgumentException.class, () -> SerializedTool.parse(badCallers));
    }

    @Test
    void callersRejectUnknownWireValues() {
        assertThrows(IllegalArgumentException.class,
                () -> Model.ToolAllowedCaller.fromWire("neither"));
        assertEquals("programmatic", Model.ToolAllowedCaller.PROGRAMMATIC.wireValue());
    }

    @Test
    void handoffRoundTripUsesTheSpec() {
        var handoff = new Agent.Handoff("transfer", "Hand off to billing", "billing");
        var serialized = SerializedHandoff.of(handoff);

        assertEquals("transfer", serialized.toolName());
        assertEquals("Hand off to billing", serialized.toolDescription());
        assertTrue(serialized.strictJsonSchema());

        var parsed = SerializedHandoff.parse(serialized.toJson());
        assertEquals(serialized.toolName(), parsed.toolName());
        assertEquals(serialized.strictJsonSchema(), parsed.strictJsonSchema());
        assertThrows(IllegalArgumentException.class, () -> SerializedHandoff.parse(null));
        assertThrows(IllegalArgumentException.class,
                () -> SerializedHandoff.parse(JSON.createObjectNode()));
    }

    @Test
    void outputTypeReadsTextAndSchemas() {
        assertInstanceOf(SerializedOutputType.Text.class,
                SerializedOutputType.parse(com.fasterxml.jackson.databind.node.TextNode.valueOf("text")));
        var schema = JSON.createObjectNode().put("type", "object");
        assertEquals(schema, SerializedOutputType.parse(schema).toJson());
        assertEquals(schema, SerializedOutputType.of(schema).toJson());
        assertInstanceOf(SerializedOutputType.Text.class,
                SerializedOutputType.of(Aliases.TextOutput.VALUE));
        assertThrows(IllegalArgumentException.class, () -> SerializedOutputType.parse(null));
        assertThrows(IllegalArgumentException.class,
                () -> SerializedOutputType.parse(com.fasterxml.jackson.databind.node.TextNode.valueOf("json")));
        assertThrows(IllegalArgumentException.class, () -> SerializedOutputType.of(42));
    }

    /** Editor stub: apply-patch serialization never touches the filesystem. */
    private static final class NoopEditor implements io.agenticbox.tools.hosted.Editor {
        @Override
        public io.agenticbox.tools.hosted.ApplyPatchResult createFile(
                io.agenticbox.tools.hosted.ApplyPatchOperation.CreateFile operation,
                io.agenticbox.tools.hosted.EditorInvocationContext context) {
            return null;
        }

        @Override
        public io.agenticbox.tools.hosted.ApplyPatchResult updateFile(
                io.agenticbox.tools.hosted.ApplyPatchOperation.UpdateFile operation,
                io.agenticbox.tools.hosted.EditorInvocationContext context) {
            return null;
        }

        @Override
        public io.agenticbox.tools.hosted.ApplyPatchResult deleteFile(
                io.agenticbox.tools.hosted.ApplyPatchOperation.DeleteFile operation,
                io.agenticbox.tools.hosted.EditorInvocationContext context) {
            return null;
        }
    }

    /** Minimal computer exposing the two optional metadata fields. */
    private static final class FakeComputer implements io.agenticbox.tools.hosted.Computer {
        @Override
        public Environment environment() {
            return Environment.WINDOWS;
        }

        @Override
        public io.agenticbox.tools.hosted.Computer.Dimensions dimensions() {
            return new Dimensions(1280, 800);
        }

        @Override
        public String screenshot(io.agenticbox.tools.hosted.RunContext runContext) {
            return "";
        }

        @Override
        public void click(int x, int y, Button button,
                          io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void doubleClick(int x, int y, io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void scroll(int x, int y, int scrollX, int scrollY,
                           io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void type(String text, io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void wait(io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void move(int x, int y, io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void keypress(List<String> keys, io.agenticbox.tools.hosted.RunContext runContext) {}

        @Override
        public void drag(List<io.agenticbox.tools.hosted.ComputerAction.Point> path,
                         io.agenticbox.tools.hosted.RunContext runContext) {}
    }
}
