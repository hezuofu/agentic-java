package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.types.Content;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

class RunMessageOutputItemTest {

    private final Agent agent = Agent.builder("assistant-agent").build();

    private ModelItem.AssistantMessageItem message(List<Content.AssistantContent> content) {
        return new ModelItem.AssistantMessageItem("completed", content);
    }

    @Test void contentConcatenatesOutputTextParts() {
        RunMessageOutputItem item = new RunMessageOutputItem(
                message(List.of(new Content.OutputText("Hello ", null),
                        new Content.OutputText("world", null))),
                agent);
        assertEquals("Hello world", item.content());
    }

    @Test void contentIgnoresNonOutputTextParts() {
        RunMessageOutputItem item = new RunMessageOutputItem(
                message(List.of(new Content.OutputText("only", null),
                        new Content.Refusal("nope", null))),
                agent);
        assertEquals("only", item.content());
    }

    @Test void contentIsEmptyForNoText() {
        RunMessageOutputItem item = new RunMessageOutputItem(message(List.of()), agent);
        assertEquals("", item.content());
    }

    @Test void toJsonContainsTypeRawItemAndAgent() {
        RunMessageOutputItem item = new RunMessageOutputItem(
                message(List.of(new Content.OutputText("hi", null))), agent);
        JsonNode json = item.toJson();
        assertEquals("message_output_item", json.path("type").asText());
        assertEquals("assistant-agent", json.path("agent").path("name").asText());
        assertEquals("message", json.path("rawItem").path("type").asText());
        assertEquals("assistant", json.path("rawItem").path("role").asText());
    }

    @Test void fromJsonRoundTrips() {
        RunMessageOutputItem original = new RunMessageOutputItem(
                message(List.of(new Content.OutputText("hi", null))), agent);
        RunMessageOutputItem rebuilt = RunMessageOutputItem.fromJson(original.toJson(), agent);
        assertEquals(original.content(), rebuilt.content());
        assertEquals(original.rawItem().toJson(), rebuilt.rawItem().toJson());
    }
}
