package io.agenticbox.runner;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * A filter that rewrites the model input before a call. Mirrors {@code CallModelInputFilter} in
 * {@code runner/conversation.ts}, including the {@code preserveInputIdentity} flag the TypeScript
 * function object carries.
 *
 * <p>The TypeScript type is a function intersected with an optional property; Java cannot attach a
 * property to a lambda, so this class wraps the function together with the flag.</p>
 */
public final class CallModelInputFilter {

    /** The function part of the filter. */
    @FunctionalInterface
    public interface Apply {
        JsonNode apply(CallModelInputFilterArgs args) throws Exception;
    }

    private final Apply apply;
    private final boolean preserveInputIdentity;

    private CallModelInputFilter(Apply apply, boolean preserveInputIdentity) {
        this.apply = Objects.requireNonNull(apply, "apply");
        this.preserveInputIdentity = preserveInputIdentity;
    }

    /** A filter that lets the SDK hand shallow copies to the function. */
    public static CallModelInputFilter of(Apply apply) {
        return new CallModelInputFilter(apply, false);
    }

    /** A filter that asks the SDK to preserve prepared item identity. */
    public static CallModelInputFilter preservingInputIdentity(Apply apply) {
        return new CallModelInputFilter(apply, true);
    }

    public static CallModelInputFilter of(Apply apply, boolean preserveInputIdentity) {
        return new CallModelInputFilter(apply, preserveInputIdentity);
    }

    /** Runs the filter and returns the model payload it produced. */
    public JsonNode apply(CallModelInputFilterArgs args) throws Exception {
        JsonNode filtered = apply.apply(args);
        if (filtered == null) {
            throw new IllegalArgumentException("Call model input filter must return model data");
        }
        return filtered;
    }

    /** Whether prepared input item identities should be preserved, as documented upstream. */
    public boolean preserveInputIdentity() {
        return preserveInputIdentity;
    }
}
