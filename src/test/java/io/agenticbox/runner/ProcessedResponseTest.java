package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Mirrors ProcessedResponse.hasToolsOrApprovalsToRun() in runner/modelOutputs.ts. */
class ProcessedResponseTest {

    private static ProcessedResponse empty() {
        return new ProcessedResponse(List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of());
    }

    private static io.agenticbox.types.ModelItem.FunctionCallItem call(String name) {
        return new io.agenticbox.types.ModelItem.FunctionCallItem("c1", "c1", name, null, null,
            "{}", null, null);
    }

    @Test
    void handoffsAloneMeanThereIsWorkToRun() {
        Agent.Handoff handoff = io.agenticbox.handoff.Handoffs.defaultHandoff(
            Agent.builder("billing").build(), null);
        ProcessedResponse response = new ProcessedResponse(List.of(),
            List.of(new ProcessedResponse.HandoffRun(call("transfer_to_billing"), handoff)),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            false, false);

        assertTrue(response.hasToolsOrApprovalsToRun());
    }

    @Test
    void unresolvedFunctionsAndPendingApprovalsCountAsWork() {
        ProcessedResponse notFound = new ProcessedResponse(List.of(), List.of(), List.of(),
            List.of(new ProcessedResponse.FunctionNotFound(call("lookup"), "lookup",
                "not_loaded")),
            List.of(), List.of(), List.of(), List.of(), List.of(), false, false);
        assertTrue(notFound.hasToolsOrApprovalsToRun());

        ProcessedResponse generatedSearch = new ProcessedResponse(List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
            false, true);
        assertTrue(generatedSearch.hasToolsOrApprovalsToRun());
    }

    @Test
    void theLegacySixListShapeHasNoWorkAndNoExtraFields() {
        ProcessedResponse response = empty();
        assertFalse(response.hasToolsOrApprovalsToRun());
        assertTrue(response.handoffs().isEmpty());
        assertTrue(response.functionToolsNotFound().isEmpty());
        assertTrue(response.mcpApprovalRequests().isEmpty());
    }
}
