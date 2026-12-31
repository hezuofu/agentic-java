package io.agenticbox.runner;

import io.agenticbox.items.RunItemBase;
import io.agenticbox.state.PendingSessionWrite;
import io.agenticbox.tool.ToolUseBehavior;
import io.agenticbox.tool.ToolUseBehaviors;
import java.util.List;

/**
 * Turns a recorded {@link ToolUseBehaviors.TerminalProducer} into the
 * {@code terminalToolFinalization} a pending session write carries, mirroring
 * {@code capturePendingSessionWriteTerminalFinalization} in {@code src/runState.ts}.
 *
 * <p>The producer names the tool results that ended the run; the capture resolves the selected one
 * to an index in the run's generated-item list so a resume can point at the same item without
 * trusting a re-derived position. Index lookup is by object identity, as the reference's
 * {@code indexOf} is, so only the very item that ended the run matches.</p>
 *
 * <p>Two conditions make the answer "no finalization": the run is not sitting on its final-output
 * step, and a declarative behavior whose selected item is missing from the generated list. A
 * {@code function} behavior is allowed to carry no index, because the resolver chose the output
 * rather than a specific call.</p>
 */
public final class TerminalToolFinalizationCapture {

    private TerminalToolFinalizationCapture() {}

    /** The serialized behavior name, or {@code null} when the behavior cannot own a finalization. */
    public static String behaviorKind(ToolUseBehavior behavior) {
        if (behavior == null) return null;
        String kind = behavior.kind();
        if (ToolUseBehaviors.STOP_ON_FIRST_TOOL.equals(kind)) return "stop_on_first_tool";
        if (ToolUseBehaviors.STOP_AT_TOOL_NAMES.equals(kind)) return "stop_at_tool_names";
        if (ToolUseBehaviors.FUNCTION.equals(kind)) return "function";
        return null;
    }

    /**
     * Captures the finalization for {@code producer}, or {@code null} when the run cannot own one.
     *
     * @param generatedItems the run's generated items, in order; identity decides the index
     * @param finalOutputStep whether the run is on its final-output step
     */
    public static PendingSessionWrite.TerminalToolFinalization capture(
            ToolUseBehaviors.TerminalProducer producer,
            List<? extends RunItemBase> generatedItems,
            boolean finalOutputStep) {
        if (producer == null || !finalOutputStep) return null;
        String behavior = behaviorKind(producer.behavior());
        if (behavior == null) return null;
        int selectedIndex = producer.selectedCallId() == null
                ? -1 : producer.resultCallIds().indexOf(producer.selectedCallId());
        Integer selectedGeneratedItemIndex = null;
        if (selectedIndex >= 0 && selectedIndex < producer.resultItems().size()) {
            selectedGeneratedItemIndex = identityIndexOf(
                    generatedItems, producer.resultItems().get(selectedIndex));
        }
        if (!"function".equals(behavior)
                && (selectedGeneratedItemIndex == null || selectedGeneratedItemIndex < 0)) {
            return null;
        }
        return new PendingSessionWrite.TerminalToolFinalization(behavior, producer.selectedCallId(),
                selectedGeneratedItemIndex == null || selectedGeneratedItemIndex < 0
                        ? null : selectedGeneratedItemIndex,
                producer.finalOutput());
    }

    /** Index of {@code item} by identity, or {@code null} when the list does not hold it. */
    private static Integer identityIndexOf(List<? extends RunItemBase> items, RunItemBase item) {
        if (items == null || item == null) return null;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i) == item) return i;
        }
        return null;
    }
}
