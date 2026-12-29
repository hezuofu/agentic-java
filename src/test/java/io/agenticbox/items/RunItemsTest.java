package io.agenticbox.items;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.types.Content;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

class RunItemsTest {

    private final Agent agent = Agent.builder("test-agent").build();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test void extractAllTextOutputConcatenatesMessageOutputs() {
        RunItemBase first = new RunMessageOutputItem(
                new ModelItem.AssistantMessageItem("completed",
                        List.of(new Content.OutputText("Hello ", null))),
                agent);
        RunItemBase second = new RunMessageOutputItem(
                new ModelItem.AssistantMessageItem("completed",
                        List.of(new Content.OutputText("world", null))),
                agent);
        RunItemBase call = new RunToolCallItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", null, "completed", "{}", null, null),
                agent);

        assertEquals("Hello world", RunItems.extractAllTextOutput(List.of(first, call, second)));
    }

    @Test void extractAllTextOutputIsEmptyForNoMessageOutputs() {
        RunItemBase call = new RunToolCallItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", null, "completed", "{}", null, null),
                agent);
        assertEquals("", RunItems.extractAllTextOutput(List.of(call)));
    }

    @Test void fromJsonDispatchesOnType() {
        RunInputItem input = new RunInputItem(ModelItem.UserMessageItem.ofText("hi"), agent, "in-1");
        RunItemBase rebuilt = RunItems.fromJson(input.toJson(), agent);
        assertInstanceOf(RunInputItem.class, rebuilt);
        assertEquals(input.inputId(), ((RunInputItem) rebuilt).inputId());

        RunToolApprovalItem approval = new RunToolApprovalItem(
                new ModelItem.FunctionCallItem(
                        null, "call-1", "get_weather", "tools", "completed", "{}", null, null),
                agent);
        assertInstanceOf(RunToolApprovalItem.class,
                RunItems.fromJson(approval.toJson(), agent));

        RunCompactionItem compaction = new RunCompactionItem(
                new ModelItem.CompactionItem(null, "encrypted", "model", null), agent);
        assertInstanceOf(RunCompactionItem.class,
                RunItems.fromJson(compaction.toJson(), agent));
    }

    @Test void fromJsonHandoffOutputRequiresBothAgents() {
        ModelItem.FunctionCallResultItem result = ModelItem.FunctionCallResultItem.ofString(
                null, "handoff:target", "call-h", "completed", "");
        RunHandoffOutputItem item = new RunHandoffOutputItem(result, agent, agent);
        assertThrows(IllegalArgumentException.class, () -> RunItems.fromJson(item.toJson(), agent));

        RunHandoffOutputItem rebuilt =
                RunItems.fromJson(item.toJson(), agent, agent);
        assertEquals("handoff_output_item", rebuilt.type());
    }

    @Test void fromJsonRejectsUnknownType() {
        JsonNode node = mapper.createObjectNode().put("type", "no_such_item");
        assertThrows(IllegalArgumentException.class, () -> RunItems.fromJson(node, agent));
    }
}
