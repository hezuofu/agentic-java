package io.agenticbox.runner;

import io.agenticbox.Model;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Tool-level usage recorder registry. Mirrors {@code setToolUsageRecorder}, {@code
 * getToolUsageRecorder} and {@code recordToolUsage} from {@code runner/usageTracking.ts}.
 *
 * <p>TypeScript hides the recorder behind {@code Symbol.for('openai.agents.core.toolUsageRecorder')}
 * on the details object, which lets a tool output carry its own recorder across module copies.
 * Java objects cannot be extended that way, so the same association is kept in an identity-keyed
 * weak map: one recorder per details instance, invisible to serialization and to {@code equals}.</p>
 */
public final class ToolUsageRecorder {

    /** Receives the usage one tool call produced. */
    @FunctionalInterface
    public interface Recorder {
        void accept(Model.Usage usage);
    }

    private static final Map<Object, Recorder> RECORDERS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private ToolUsageRecorder() {
    }

    /** Attaches a recorder to a details object; a null recorder keeps the existing one. */
    public static void set(Object details, Recorder recorder) {
        if (recorder == null || details == null) {
            return;
        }
        RECORDERS.put(details, recorder);
    }

    /** The recorder attached to a details object, or {@code null}. */
    public static Recorder get(Object details) {
        if (details == null) {
            return null;
        }
        return RECORDERS.get(details);
    }

    /** Removes the recorder attached to a details object. */
    public static void clear(Object details) {
        if (details != null) {
            RECORDERS.remove(details);
        }
    }

    /** Records usage for a details object, doing nothing when no recorder is attached. */
    public static void recordToolUsage(Object details, Model.Usage usage) {
        Recorder recorder = get(details);
        if (recorder != null) {
            recorder.accept(usage);
        }
    }
}
