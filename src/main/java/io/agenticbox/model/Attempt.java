package io.agenticbox.model;

/**
 * A single synchronous attempt at a model call (or any retryable operation).
 *
 * <p>Checked exceptions are deliberately permitted so a provider or transport
 * failure is surfaced naturally to {@link ModelRetry}.
 */
@FunctionalInterface
public interface Attempt<T> {
    T run() throws Exception;
}
