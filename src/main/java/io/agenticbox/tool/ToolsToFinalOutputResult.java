package io.agenticbox.tool;

import io.agenticbox.items.RunToolApprovalItem;
import java.util.List;

/**
 * Outcome of {@link ToolUseBehaviors#check}, mirroring {@code ToolsToFinalOutputResult} in
 * {@code agent.ts}.
 *
 * <p>Three states, matching the three TypeScript shapes: keep running, stop with an output, or
 * stop because an approval is pending. {@link #isFinalOutput()} and {@link #isInterrupted()} stay
 * nullable-friendly: a non-final result reports {@code isInterrupted() == null}, exactly like
 * TypeScript's {@code isInterrupted: undefined}.</p>
 */
public sealed interface ToolsToFinalOutputResult
        permits ToolsToFinalOutputResult.NotFinal, ToolsToFinalOutputResult.Final,
                ToolsToFinalOutputResult.Interrupted {

    boolean isFinalOutput();

    /** {@code null} when the result is not an interruption. */
    Boolean isInterrupted();

    /** No final output: the loop continues and the model receives the tool results. */
    record NotFinal() implements ToolsToFinalOutputResult {
        public static final NotFinal INSTANCE = new NotFinal();

        @Override
        public boolean isFinalOutput() {
            return false;
        }

        @Override
        public Boolean isInterrupted() {
            return null;
        }
    }

    /** The run ends here with {@code output}. */
    record Final(String output) implements ToolsToFinalOutputResult {
        public Final {
            if (output == null) throw new IllegalArgumentException("Final output must not be null.");
        }

        @Override
        public boolean isFinalOutput() {
            return true;
        }

        @Override
        public Boolean isInterrupted() {
            return null;
        }
    }

    /** A tool needs approval, so the run pauses with these interruptions. */
    record Interrupted(List<RunToolApprovalItem> interruptions) implements ToolsToFinalOutputResult {
        public Interrupted {
            if (interruptions == null || interruptions.isEmpty()) {
                throw new IllegalArgumentException("An interruption must carry at least one item.");
            }
            interruptions = List.copyOf(interruptions);
        }

        @Override
        public boolean isFinalOutput() {
            return false;
        }

        @Override
        public Boolean isInterrupted() {
            return Boolean.TRUE;
        }
    }
}
