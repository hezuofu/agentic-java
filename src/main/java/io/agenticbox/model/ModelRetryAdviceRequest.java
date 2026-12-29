package io.agenticbox.model;

import io.agenticbox.Model;
import java.util.Objects;

/** Arguments supplied to a model adapter's optional retry-advice hook. */
public record ModelRetryAdviceRequest(
        Model.Request request,
        Throwable error,
        boolean stream,
        int attempt) {

    public ModelRetryAdviceRequest {
        Objects.requireNonNull(request);
        Objects.requireNonNull(error);
        if (attempt < 1) throw new IllegalArgumentException("attempt must be positive");
    }
}
