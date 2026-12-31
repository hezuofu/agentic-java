package io.agenticbox.sandbox.capabilities;

/**
 * Transport capability probes for capability tool selection, mirroring
 * {@code src/sandbox/capabilities/transport.ts}.
 *
 * <p>The TypeScript original infers the transport from the model instance's constructor name;
 * the JVM port does the same with the runtime class name, so a Chat Completions adapter is
 * detected without a dedicated interface. An absent model instance means "no structured tool
 * output", which makes the capability fall back to the text/function forms, exactly like the
 * reference does for an unbound model.</p>
 */
public final class Transport {

    private Transport() {
    }

    /** True when the model can carry compacted responses (anything but Chat Completions). */
    public static boolean supportsResponsesCompactionTransport(Object modelInstance) {
        if (modelInstance == null) {
            return true;
        }
        return !modelName(modelInstance).contains("ChatCompletions");
    }

    /** Hosted {@code apply_patch} needs the same structured output support as {@code view_image}. */
    public static boolean supportsApplyPatchTransport(Object modelInstance) {
        return supportsStructuredToolOutputTransport(modelInstance);
    }

    /** True when the model can carry structured tool output (image payloads and hosted patches). */
    public static boolean supportsStructuredToolOutputTransport(Object modelInstance) {
        if (modelInstance == null) {
            return false;
        }
        return !modelName(modelInstance).contains("ChatCompletions");
    }

    private static String modelName(Object modelInstance) {
        return modelInstance.getClass().getSimpleName();
    }
}
