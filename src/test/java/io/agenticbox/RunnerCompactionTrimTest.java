package io.agenticbox;

import static io.agenticbox.Agent.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.runner.CompactionItemValidationError;
import io.agenticbox.types.ModelItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A stored compaction item is the boundary of the payload: everything before the last one is
 * already summarised and must not be sent again, and one without its opaque payload cannot be
 * persisted at all.
 */
class RunnerCompactionTrimTest {
    private static Model.Item compaction(String encryptedContent) {
        return new Model.Item(Model.Kind.OTHER, null, null,
                json(Map.of("type", "compaction", "encrypted_content", encryptedContent)));
    }

    private static Runner runner(List<Model.Request> requests) {
        var agent = Agent.builder("writer").model(request -> {
            requests.add(request);
            return Model.Response.text("done");
        }).build();
        return new Runner(List.of(agent));
    }

    @Test
    void thePayloadStartsAtTheLastStoredCompactionItem() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(
                Model.Item.user("old"), Model.Item.user("also old"), compaction("first"),
                Model.Item.user("mid"), compaction("second")));

        assertInstanceOf(Runner.Completed.class, runner(requests).run("writer",
                List.of(Model.Item.user("now")),
                new Runner.Options(10, session, null, null)));

        var sent = requests.get(0).history();
        assertEquals(2, sent.size(), "only the last window goes to the model: " + sent);
        assertEquals(Model.Kind.OTHER, sent.get(0).kind());
        assertEquals("second", sent.get(0).data().path("encrypted_content").asText());
        assertEquals("now", sent.get(1).data().asText());
    }

    @Test
    void aHistoryWithoutACompactionItemIsSentWhole() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(Model.Item.user("old")));

        assertInstanceOf(Runner.Completed.class, runner(requests).run("writer",
                List.of(Model.Item.user("now")),
                new Runner.Options(10, session, null, null)));

        var sent = requests.get(0).history();
        assertEquals(2, sent.size(), "nothing is trimmed: " + sent);
        assertEquals("old", sent.get(0).data().asText());
    }

    @Test
    void aCompactionItemWithoutItsPayloadStopsTheRun() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(compaction(" ")));

        assertThrows(CompactionItemValidationError.class, () -> runner(requests).run("writer",
                List.of(Model.Item.user("now")),
                new Runner.Options(10, session, null, null)));
        assertEquals(List.of(), requests, "nothing reaches the model");
    }

    @Test
    void anEarlierCompactionItemWithoutItsPayloadIsIgnoredOnceTrimmed() {
        var requests = new ArrayList<Model.Request>();
        var session = new Session.Memory("s", List.of(
                compaction(""), Model.Item.user("mid"), compaction("valid")));

        assertInstanceOf(Runner.Completed.class, runner(requests).run("writer",
                List.of(Model.Item.user("now")),
                new Runner.Options(10, session, null, null)));

        var sent = requests.get(0).history();
        assertEquals(2, sent.size(), "the blank row sits before the boundary: " + sent);
        assertInstanceOf(ModelItem.CompactionItem.class,
                io.agenticbox.runner.ItemBridge.toProtocol(sent.get(0)));
    }
}
