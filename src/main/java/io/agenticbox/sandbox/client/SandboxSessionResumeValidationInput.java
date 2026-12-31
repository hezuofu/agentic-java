package io.agenticbox.sandbox.client;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Input for a resume-policy check, mirroring {@code SandboxSessionResumeValidationInput} in
 * {@code client.ts}.
 *
 * <p>TypeScript distinguishes resume from an explicit session state from resume driven by a
 * serialized run state; both carry the same map, but the provenance decides how strictly the
 * backend may treat it.</p>
 */
public sealed interface SandboxSessionResumeValidationInput
        permits SandboxSessionResumeValidationInput.Explicit,
                SandboxSessionResumeValidationInput.FromRunState {

    /** The raw provider state, exactly as it was serialized. */
    Map<String, Object> state();

    /** Resume asked for directly by the caller. */
    record Explicit(Map<String, Object> state) implements SandboxSessionResumeValidationInput {
        public Explicit {
            state = copy(state);
        }
    }

    /** Resume reconstructed from a serialized run state, so the state is untrusted input. */
    record FromRunState(Map<String, Object> state) implements SandboxSessionResumeValidationInput {
        public FromRunState {
            state = copy(state);
        }
    }

    private static Map<String, Object> copy(Map<String, Object> state) {
        if (state == null) throw new IllegalArgumentException("Session state must not be null.");
        Map<String, Object> snapshot = new LinkedHashMap<>();
        state.forEach((key, value) -> {
            if (key == null) throw new IllegalArgumentException("Session state keys must not be null.");
            snapshot.put(key, value);
        });
        return snapshot;
    }
}
