package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.List;
import org.junit.jupiter.api.Test;

class MessagesInlineDataTest {

    @Test
    void getOutputTextFromCompactTextItem() {
        var response = new Model.Response(List.of(
                Model.Item.assistant(Agent.json("hello"))), new Model.Usage(1, 1, 1));
        assertEquals("hello", Messages.getOutputText(response));
    }

    @Test
    void extractStructuredOutputTextAndRefusal() {
        var node = JsonNodeFactory.instance.objectNode();
        node.put("type", "message");
        node.put("role", "assistant");
        node.put("id", "item-1");
        var content = node.putArray("content");
        var refusal = content.addObject();
        refusal.put("type", "refusal");
        refusal.put("refusal", "no");
        var text1 = content.addObject();
        text1.put("type", "output_text");
        text1.put("text", "a");
        var text2 = content.addObject();
        text2.put("type", "output_text");
        text2.put("text", "b");
        var item = Model.Item.assistant(node);

        assertEquals("ab", Messages.getTextFromOutputMessage(item));
        assertEquals("b", Messages.getLastTextFromOutputMessage(item));
        assertEquals("no", Messages.getRefusalFromOutputMessage(item));
    }

    @Test
    void nonAssistantItemsReturnNull() {
        assertNull(Messages.getTextFromOutputMessage(Model.Item.user("hi")));
        assertNull(Messages.getRefusalFromOutputMessage(Model.Item.user("hi")));
    }

    @Test
    void getOutputTextExcludesCommentary() {
        var commentary = JsonNodeFactory.instance.objectNode();
        commentary.put("phase", "commentary");
        commentary.put("content", JsonNodeFactory.instance.arrayNode().add(
                JsonNodeFactory.instance.objectNode().put("type", "output_text").put("text", "aside")));
        var response = new Model.Response(List.of(
                Model.Item.assistant(Agent.json("main")),
                Model.Item.assistant(commentary)), new Model.Usage(1, 0, 0));

        assertEquals("aside", Messages.getOutputText(response));
        assertEquals("main", Messages.getOutputText(response, true));
    }

    @Test
    void inlineMediaType() {
        var withMedia = JsonNodeFactory.instance.objectNode().put("mediaType", "image/png");
        var withMime = JsonNodeFactory.instance.objectNode().put("mimeType", "image/jpeg");
        assertEquals("image/png", InlineData.getInlineMediaType(withMedia));
        assertEquals("image/jpeg", InlineData.getInlineMediaType(withMime));
        assertNull(InlineData.getInlineMediaType(JsonNodeFactory.instance.objectNode()));
    }

    @Test
    void formatInlineData() {
        assertEquals("data:image/png;base64,QQ==",
                InlineData.formatInlineData(new byte[]{65}, "image/png"));
        assertEquals("QQ==", InlineData.formatInlineData(new byte[]{65}, null));
        assertEquals("data:already;base64,QQ==",
                InlineData.formatInlineData("data:already;base64,QQ==", "image/png"));
        assertEquals("QQ==", InlineData.formatInlineData("QQ==", ""));
    }

    @Test
    void normalizeCustomData() {
        assertNull(ToolOutputCustomData.normalize(null));
        assertNull(ToolOutputCustomData.normalize(JsonNodeFactory.instance.nullNode()));
        assertNull(ToolOutputCustomData.normalize(JsonNodeFactory.instance.objectNode()));
        assertThrows(UserError.class,
                () -> ToolOutputCustomData.normalize(JsonNodeFactory.instance.arrayNode().add(1)));
        var value = JsonNodeFactory.instance.objectNode().put("k", "v");
        var normalized = ToolOutputCustomData.normalize(value);
        assertEquals("v", normalized.get("k").asText());
        assertNotSame(value, normalized);
    }

    @Test
    void maybeExtractCustomData() {
        assertNull(ToolOutputCustomData.maybeExtract(null));
        assertEquals(1, ToolOutputCustomData.maybeExtract(
                () -> JsonNodeFactory.instance.objectNode().put("a", 1)).get("a").asInt());
        assertNull(ToolOutputCustomData.maybeExtract(JsonNodeFactory.instance::objectNode));
    }

    @Test
    void functionToolApprovalInputIsDetached() {
        var value = JsonNodeFactory.instance.objectNode().put("secret", "x");
        var copy = (com.fasterxml.jackson.databind.node.ObjectNode)
                FunctionToolApproval.getFunctionToolApprovalInput(value);
        assertNotSame(value, copy);
        copy.put("secret", "y");
        assertEquals("x", value.get("secret").asText());
        assertNull(FunctionToolApproval.getFunctionToolApprovalInput(null));
    }

    @Test
    void functionToolApprovalInputErrorMessage() {
        var error = new FunctionToolApproval.FunctionToolApprovalInputError();
        assertInstanceOf(UserError.class, error);
        assertTrue(error.getMessage().contains("copyable plain normalized input"));
    }
}
