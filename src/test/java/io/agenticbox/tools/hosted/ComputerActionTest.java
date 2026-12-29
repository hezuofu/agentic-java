package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.tools.hosted.Computer.Button;
import java.util.List;
import org.junit.jupiter.api.Test;

class ComputerActionTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void parsesEveryActionType() {
        assertEquals(new ComputerAction.Screenshot(), ComputerAction.fromJson(json("{\"type\":\"screenshot\"}")));
        assertEquals(new ComputerAction.Click(1, 2, Button.LEFT),
                ComputerAction.fromJson(json("{\"type\":\"click\",\"x\":1,\"y\":2,\"button\":\"left\"}")));
        assertEquals(new ComputerAction.DoubleClick(3, 4),
                ComputerAction.fromJson(json("{\"type\":\"double_click\",\"x\":3,\"y\":4}")));
        assertEquals(new ComputerAction.Scroll(1, 2, 3, 4),
                ComputerAction.fromJson(json("{\"type\":\"scroll\",\"x\":1,\"y\":2,\"scroll_x\":3,\"scroll_y\":4}")));
        assertEquals(new ComputerAction.Type("hi"),
                ComputerAction.fromJson(json("{\"type\":\"type\",\"text\":\"hi\"}")));
        assertEquals(new ComputerAction.Wait(), ComputerAction.fromJson(json("{\"type\":\"wait\"}")));
        assertEquals(new ComputerAction.Move(5, 6),
                ComputerAction.fromJson(json("{\"type\":\"move\",\"x\":5,\"y\":6}")));
        assertEquals(new ComputerAction.Keypress(List.of("enter", "a")),
                ComputerAction.fromJson(json("{\"type\":\"keypress\",\"keys\":[\"enter\",\"a\"]}")));
        assertEquals(new ComputerAction.Drag(List.of(new ComputerAction.Point(1, 2), new ComputerAction.Point(3, 4))),
                ComputerAction.fromJson(json("{\"type\":\"drag\",\"path\":[{\"x\":1,\"y\":2},{\"x\":3,\"y\":4}]}")));
    }

    @Test
    void toJsonRoundTrips() {
        ComputerAction[] actions = {
                new ComputerAction.Screenshot(),
                new ComputerAction.Click(10, 20, Button.WHEEL),
                new ComputerAction.DoubleClick(3, 4),
                new ComputerAction.Scroll(1, 2, 3, 4),
                new ComputerAction.Type("hi"),
                new ComputerAction.Wait(),
                new ComputerAction.Move(5, 6),
                new ComputerAction.Keypress(List.of("ctrl", "c")),
                new ComputerAction.Drag(List.of(new ComputerAction.Point(1, 2), new ComputerAction.Point(3, 4))),
        };
        for (ComputerAction action : actions) {
            assertEquals(action, ComputerAction.fromJson(action.toJson()));
        }
    }

    @Test
    void unknownTypeThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ComputerAction.fromJson(json("{\"type\":\"nope\"}")));
    }

    @Test
    void missingFieldThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> ComputerAction.fromJson(json("{\"type\":\"click\",\"x\":1}")));
    }
}
