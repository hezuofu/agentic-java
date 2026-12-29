package io.agenticbox;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SessionTransactionTest {
    @Test void sameOperationAndTransactionIsIdempotent() {
        var session = new Session.Memory();
        var append = new HistoryTransaction.AppendItems(List.of(Model.Item.user("one")));
        session.applyHistoryTransaction("op-1", append);
        session.applyHistoryTransaction("op-1", append);
        assertEquals(List.of(Model.Item.user("one")), session.getItems());
    }

    @Test void reusingOperationIdForAnotherTransactionDoesNotMutate() {
        var session = new Session.Memory();
        session.applyHistoryTransaction("op-1",
                new HistoryTransaction.AppendItems(List.of(Model.Item.user("one"))));
        var other = new HistoryTransaction.AppendItems(List.of(Model.Item.user("two")));
        assertThrows(IllegalStateException.class, () -> session.applyHistoryTransaction("op-1", other));
        assertEquals(List.of(Model.Item.user("one")), session.getItems());
    }

    @Test void replaceSuffixPreconditionFailureLeavesHistoryUntouched() {
        var session = new Session.Memory("s", List.of(Model.Item.user("one")));
        var replace = new HistoryTransaction.ReplaceSuffix(
                List.of(Model.Item.user("missing")), List.of(Model.Item.user("two")));
        assertThrows(IllegalStateException.class, () -> session.applyHistoryTransaction("op-2", replace));
        assertEquals(List.of(Model.Item.user("one")), session.getItems());
    }
}
