package io.agenticbox.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/** Focused construction and JSON round-trip tests for the {@link Content} union. */
class ContentTest {

    @Test
    void outputTextRoundTrips() {
        var item = new Content.OutputText("hello", null);
        assertEquals("output_text", item.type());
        ObjectNode json = item.toJson();
        assertEquals("output_text", json.path("type").asText());
        assertEquals("hello", json.path("text").asText());
        assertEquals(item, Content.fromJson(json));
    }

    @Test
    void refusalRoundTrips() {
        var item = new Content.Refusal("I decline.", null);
        assertEquals("refusal", item.type());
        assertEquals(item, Content.fromJson(item.toJson()));
    }

    @Test
    void reasoningTextRoundTrips() {
        var item = new Content.ReasoningText("thinking…", null);
        assertEquals("reasoning_text", item.type());
        assertEquals(item, Content.fromJson(item.toJson()));
    }

    @Test
    void inputTextWithPromptCacheBreakpointRoundTrips() {
        var item = new Content.InputText("cache this", new Content.PromptCacheBreakpoint("explicit"), null);
        ObjectNode json = item.toJson();
        assertEquals("input_text", json.path("type").asText());
        assertEquals("explicit", json.path("promptCacheBreakpoint").path("mode").asText());
        assertEquals(item, Content.UserContent.fromJson(json));
    }

    @Test
    void inputImageDataAndFileIdFactories() {
        var data = Content.InputImage.ofData("data:image/png;base64,AAA");
        assertTrue(data.image().isTextual());
        assertEquals("input_image", data.type());
        assertEquals(data, Content.fromJson(data.toJson()));

        var fileId = Content.InputImage.ofFileId("file-123");
        assertEquals("file-123", fileId.image().path("id").asText());
        assertEquals(fileId, Content.fromJson(fileId.toJson()));
    }

    @Test
    void inputFileFactories() {
        var byUrl = Content.InputFile.ofUrl("https://example.com/a.txt");
        assertEquals("https://example.com/a.txt", byUrl.file().path("url").asText());
        assertEquals(byUrl, Content.fromJson(byUrl.toJson()));

        var byId = Content.InputFile.ofId("file-456");
        assertEquals("file-456", byId.file().path("id").asText());
        assertEquals(byId, Content.UserContent.fromJson(byId.toJson()));
    }

    @Test
    void audioContentFactories() {
        var data = Content.AudioContent.ofData("base64audio");
        assertEquals("audio", data.type());
        assertEquals(data, Content.fromJson(data.toJson()));

        var byId = Content.AudioContent.ofId("file-audio");
        assertEquals("file-audio", byId.audio().path("id").asText());
    }

    @Test
    void imageContentRoundTrips() {
        var item = new Content.ImageContent("base64image", null);
        assertEquals("image", item.type());
        assertEquals(item, Content.AssistantContent.fromJson(item.toJson()));
    }

    @Test
    void toolOutputTextRoundTrips() {
        var item = new Content.ToolOutputText("result", null);
        assertEquals("text", item.type());
        assertEquals(item, Content.ToolCallOutputContent.fromJson(item.toJson()));
    }

    @Test
    void toolOutputImageReferenceObjectRoundTrips() {
        var item = Content.ToolOutputImage.of(new Content.ImageUrl("https://example.com/img.png"));
        ObjectNode json = item.toJson();
        assertEquals("image", json.path("type").asText());
        assertEquals("https://example.com/img.png", json.path("image").path("url").asText());
        assertEquals(item, Content.ToolCallOutputContent.fromJson(json));
    }

    @Test
    void toolOutputFileReferenceRoundTrips() {
        var item = Content.ToolOutputFileContent.of(new Content.FileData("base64", "text/plain", "out.txt"));
        ObjectNode json = item.toJson();
        assertEquals("file", json.path("type").asText());
        assertEquals("base64", json.path("file").path("data").asText());
        assertEquals(item, Content.ToolCallOutputContent.fromJson(json));
    }

    @Test
    void computerScreenshotRoundTrips() {
        var item = new Content.ComputerToolOutput("data:image/png;base64,AAA", null);
        assertEquals("computer_screenshot", item.type());
        assertEquals(item, Content.fromJson(item.toJson()));
    }

    @Test
    void structuredOutputDispatch() {
        var inputText = new Content.InputText("structured");
        assertEquals(inputText, Content.ToolCallStructuredOutput.fromJson(inputText.toJson()));
    }

    @Test
    void providerDataIsDefensivelyCopied() {
        ObjectNode providerData = TypesJson.object();
        providerData.put("custom", "x");
        var item = new Content.OutputText("hi", providerData);
        providerData.put("custom", "y");
        assertEquals("x", item.providerData().path("custom").asText());
    }

    @Test
    void unknownContentTypeRejected() {
        ObjectNode json = TypesJson.object();
        json.put("type", "no_such_type");
        assertThrows(IllegalArgumentException.class, () -> Content.fromJson(json));
    }

    @Test
    void promptCacheBreakpointDefaultsToExplicit() {
        assertNotNull(Content.PromptCacheBreakpoint.fromJson(TypesJson.object()));
        assertEquals("explicit", new Content.PromptCacheBreakpoint(null).mode());
        JsonNode parsed = Content.PromptCacheBreakpoint.fromJson(TypesJson.object()).toJson();
        assertEquals("explicit", parsed.path("mode").asText());
    }
}
