package io.agenticbox.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Focused construction, validation and JSON round-trip tests for the {@link ModelItem} union. */
class ModelItemTest {

    @Test
    void systemMessageRoundTrips() {
        var item = new ModelItem.SystemMessageItem("You are a helpful agent.");
        assertEquals("system", item.role());
        assertEquals("message", item.type());
        ModelItem parsed = ModelItem.fromJson(item.toJson());
        assertEquals(item, parsed);
        assertEquals(item, MessageItem.fromJson(item.toJson()));
    }

    @Test
    void assistantMessageRoundTrips() {
        var item = new ModelItem.AssistantMessageItem("completed",
                List.of(new Content.OutputText("hello", null)));
        ObjectNode json = item.toJson();
        assertEquals("assistant", json.path("role").asText());
        assertEquals("completed", json.path("status").asText());
        assertEquals(item, ModelItem.fromJson(json));
        assertEquals(item, OutputModelItem.fromJson(json));
    }

    @Test
    void userMessageStringAndContentList() {
        var text = ModelItem.UserMessageItem.ofText("hi user");
        assertEquals("user", text.role());
        assertTrue(text.content().isTextual());
        assertEquals(text, ModelItem.fromJson(text.toJson()));

        var list = ModelItem.UserMessageItem.of(List.of(new Content.InputText("a")));
        assertTrue(list.content().isArray());
        assertEquals(list, ModelItem.fromJson(list.toJson()));
    }

    @Test
    void hostedToolCallWithProgramCallerRoundTrips() {
        var item = new ModelItem.HostedToolCallItem("id-1", "web_search_call", "{\"q\":\"x\"}",
                "completed", "results", new ModelItem.ToolCaller.Program("prog-1"), null);
        assertEquals("hosted_tool_call", item.type());
        ObjectNode json = item.toJson();
        assertEquals("program", json.path("caller").path("type").asText());
        assertEquals(item, ModelItem.fromJson(json));
        assertEquals(item, ToolCallItem.fromJson(json));
    }

    @Test
    void functionCallRoundTrips() {
        var item = new ModelItem.FunctionCallItem(null, "call-1", "get_weather", "tools",
                "in_progress", "{\"city\":\"Paris\"}", ModelItem.ToolCaller.Direct.INSTANCE, null);
        assertEquals("function_call", item.type());
        assertEquals(item, ModelItem.fromJson(item.toJson()));
    }

    @Test
    void programCallAndResultRoundTrips() {
        var call = new ModelItem.ProgramCallItem(null, "p-1", "print('x')", "fp");
        assertEquals(call, ModelItem.fromJson(call.toJson()));

        var result = new ModelItem.ProgramCallResultItem(null, "p-1", "x", "completed");
        assertEquals(result, ModelItem.fromJson(result.toJson()));
    }

    @Test
    void computerUseCallActionRoundTrips() {
        var item = new ModelItem.ComputerUseCallItem(null, "c-1", "in_progress",
                new ModelItem.ComputerAction.Click(10, 20, "left"), List.of(), null);
        ObjectNode json = item.toJson();
        assertEquals("computer_call", json.path("type").asText());
        assertEquals("click", json.path("action").path("type").asText());
        assertEquals(item, ModelItem.fromJson(json));
    }

    @Test
    void computerUseCallRequiresActionOrActions() {
        assertThrows(IllegalArgumentException.class,
                () -> new ModelItem.ComputerUseCallItem(null, "c-2", "in_progress", null, List.of(), null));
        var withActions = new ModelItem.ComputerUseCallItem(null, "c-3", "in_progress", null,
                List.of(new ModelItem.ComputerAction.Wait()), null);
        assertEquals(withActions, ModelItem.fromJson(withActions.toJson()));
    }

    @Test
    void computerCallResultRoundTrips() {
        var output = new Content.ComputerToolOutput("data:image/png;base64,AAA", null);
        var item = new ModelItem.ComputerCallResultItem(null, "c-1", output, null);
        assertEquals("computer_call_result", item.type());
        assertEquals(item, ModelItem.fromJson(item.toJson()));
    }

    @Test
    void shellCallRoundTrips() {
        var action = new ModelItem.ShellAction(List.of("ls", "-la"), 5000, 10000);
        var item = new ModelItem.ShellCallItem(null, "s-1", "in_progress", action,
                ModelItem.ToolCaller.Direct.INSTANCE, null);
        ObjectNode json = item.toJson();
        assertEquals(5000, json.path("action").path("timeoutMs").asInt());
        assertEquals(item, ModelItem.fromJson(json));
    }

    @Test
    void shellCallResultRoundTrips() {
        var content = new ModelItem.ShellCallOutputContent("out", "err", new ModelItem.ShellCallOutcome.Exit(0), null);
        var item = new ModelItem.ShellCallResultItem(null, "s-1", "completed", 100L, List.of(content), null, null);
        assertEquals(item, ModelItem.fromJson(item.toJson()));
    }

    @Test
    void applyPatchCallRoundTrips() {
        var op = new ModelItem.ApplyPatchOperation.CreateFile("a.txt", "+1 line");
        var item = new ModelItem.ApplyPatchCallItem(null, "ap-1", "in_progress", op, null, null);
        assertEquals("apply_patch_call", item.type());
        assertEquals(item, ModelItem.fromJson(item.toJson()));

        var result = new ModelItem.ApplyPatchCallResultItem(null, "ap-1", "completed", "ok", null, null);
        assertEquals(result, ModelItem.fromJson(result.toJson()));
    }

    @Test
    void functionCallResultOutputForms() {
        var text = ModelItem.FunctionCallResultItem.ofString(null, "get_weather", "call-1", "completed", "sunny");
        assertEquals("sunny", text.output().asText());
        assertEquals(text, ModelItem.fromJson(text.toJson()));

        var structured = ModelItem.FunctionCallResultItem.ofStructured(null, "t", "call-2", "completed",
                List.of(new Content.InputText("v")));
        assertTrue(structured.output().isArray());
        assertEquals(structured, ModelItem.fromJson(structured.toJson()));
    }

    @Test
    void reasoningItemRoundTrips() {
        var item = new ModelItem.ReasoningItem(null,
                List.of(new Content.InputText("reasoning text")),
                List.of(new Content.ReasoningText("raw", null)), null);
        assertEquals("reasoning", item.type());
        assertEquals(item, ModelItem.fromJson(item.toJson()));
    }

    @Test
    void compactionItemUsesSnakeCaseWireFields() {
        var item = new ModelItem.CompactionItem("id-1", "encrypted", "agent-1", null);
        ObjectNode json = item.toJson();
        assertEquals("compaction", json.path("type").asText());
        assertEquals("encrypted", json.path("encrypted_content").asText());
        assertEquals("agent-1", json.path("created_by").asText());
        assertEquals(item, ModelItem.fromJson(json));
    }

    @Test
    void unknownItemRoundTrips() {
        var item = new ModelItem.UnknownItem(null, null);
        assertEquals("unknown", item.type());
        assertEquals(item, ModelItem.fromJson(item.toJson()));
    }

    @Test
    void toolSearchCallAndOutputRoundTrips() {
        ObjectNode args = TypesJson.object();
        args.putArray("paths");
        var call = new ModelItem.ToolSearchCallItem(null, "ts-1", "ts_1", "client", args, "completed", null);
        assertEquals("tool_search_call", call.type());
        assertEquals(call, ModelItem.fromJson(call.toJson()));

        ObjectNode tool = TypesJson.object();
        tool.put("name", "get_weather");
        var output = new ModelItem.ToolSearchOutputItem(null, "agent", List.of("mcp-1"), "ts-1", "ts_1",
                "client", "completed", List.of(tool), null);
        assertEquals(output, ModelItem.fromJson(output.toJson()));
    }

    @Test
    void toolCallItemExcludesSearchAndResults() {
        ObjectNode searchJson = new ModelItem.ToolSearchCallItem(null, "ts-1", null, "client",
                TypesJson.object(), null, null).toJson();
        assertThrows(IllegalArgumentException.class, () -> ToolCallItem.fromJson(searchJson));
    }

    @Test
    void outputModelItemExcludesUserMessagesAndComputerResults() {
        assertThrows(IllegalArgumentException.class,
                () -> OutputModelItem.fromJson(ModelItem.UserMessageItem.ofText("x").toJson()));
        var computerResult = new ModelItem.ComputerCallResultItem(null, "c-1",
                new Content.ComputerToolOutput("data", null), null).toJson();
        assertThrows(IllegalArgumentException.class, () -> OutputModelItem.fromJson(computerResult));
    }

    @Test
    void toolReferenceRoundTrips() {
        var ref = new ModelItem.ToolReference("get_weather", "tools");
        assertEquals("tool_reference", ref.type());
        ObjectNode json = ref.toJson();
        assertEquals("get_weather", json.path("functionName").asText());
        assertEquals(ref, ModelItem.ToolReference.fromJson(json));
    }

    @Test
    void invalidStatusRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new ModelItem.FunctionCallItem(null, "c-1", "name", null, "bogus", "", null, null));
    }

    @Test
    void unknownItemTypeRejected() {
        ObjectNode json = TypesJson.object();
        json.put("type", "no_such_item");
        assertThrows(IllegalArgumentException.class, () -> ModelItem.fromJson(json));
    }

    @Test
    void defensiveCopyOfProviderData() {
        ObjectNode providerData = TypesJson.object();
        providerData.put("k", "v");
        var item = new ModelItem.HostedToolCallItem(null, "web_search", null, null, null, null, providerData);
        providerData.put("k", "changed");
        assertEquals("v", item.providerData().path("k").asText());
    }

    @Test
    void scrollActionUsesSnakeCaseScrollFields() {
        var scroll = new ModelItem.ComputerAction.Scroll(1, 2, 3, 4);
        ObjectNode json = scroll.toJson();
        assertEquals(3, json.path("scroll_x").asDouble());
        assertEquals(4, json.path("scroll_y").asDouble());
        assertEquals(scroll, ModelItem.ComputerAction.fromJson(json));
    }
}
