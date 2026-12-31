package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading text and refusals out of an assistant message, as {@code utils/messages.ts} does. */
class OutputMessagesTest {
    private static JsonNode textPart(String value) {
        return Agent.json(Map.of("type", "output_text", "text", value));
    }

    private static JsonNode refusalPart(String value) {
        return Agent.json(Map.of("type", "refusal", "refusal", value));
    }

    /** An assistant message built from content parts. */
    private static JsonNode message(JsonNode... parts) {
        var content = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        for (var part : parts) content.add(part);
        return Agent.json(Map.of("type", "message", "role", "assistant", "content", content));
    }

    @Test
    void textFromJoinsEveryTextPart() {
        assertEquals("Hello world",
                OutputMessages.textFrom(message(textPart("Hello "), textPart("world"))));
    }

    @Test
    void textFromIgnoresNonTextPartsAndReportsNone() {
        assertNull(OutputMessages.textFrom(message(refusalPart("no"))));
        assertEquals("answer", OutputMessages.textFrom(message(refusalPart("no"), textPart("answer"))));
    }

    @Test
    void lastTextFromReadsOnlyTheFinalPart() {
        assertEquals("second",
                OutputMessages.lastTextFrom(message(textPart("first"), textPart("second"))));
        assertNull(OutputMessages.lastTextFrom(message(textPart("only"), refusalPart("no"))));
    }

    @Test
    void refusalFromJoinsEveryRefusalPart() {
        assertEquals("no way",
                OutputMessages.refusalFrom(message(refusalPart("no "), refusalPart("way"))));
        assertNull(OutputMessages.refusalFrom(message(textPart("fine"))));
    }

    @Test
    void aNonMessageNodeCarriesNeitherTextNorRefusal() {
        var content = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        for (var shape : List.of(Agent.json("plain"), Agent.json(Map.of("type", "reasoning")),
                Agent.json(Map.of("type", "message", "role", "user", "content", content)))) {
            assertFalse(OutputMessages.isAssistantMessage(shape), shape.toString());
            assertNull(OutputMessages.textFrom(shape));
            assertNull(OutputMessages.refusalFrom(shape));
        }
    }

    @Test
    void textOfAcceptsBareTextAndMessageText() {
        assertEquals("bare", OutputMessages.textOf(Model.Item.assistant(Agent.json("bare"))));
        assertEquals("part", OutputMessages.textOf(Model.Item.assistant(message(textPart("part")))));
        assertNull(OutputMessages.textOf(Model.Item.assistant(message(refusalPart("no")))));
    }

    @Test
    void refusalInPrefersTextOverRefusalOnTheSameMessage() {
        var refusalOnly = Model.Item.assistant(message(refusalPart("I cannot")));
        var both = Model.Item.assistant(message(textPart("here"), refusalPart("but")));

        assertEquals("I cannot", OutputMessages.refusalIn(List.of(refusalOnly)));
        assertNull(OutputMessages.refusalIn(List.of(both)),
                "a message that also carries text is a completed answer");
        assertNull(OutputMessages.refusalIn(List.of(Model.Item.assistant(Agent.json("text")))));
        assertNull(OutputMessages.refusalIn(List.of()));
    }
}
