package io.agenticbox.model;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelRetryNormalizedErrorTest {

    static class StatusException extends Exception {
        public final int statusCode;
        StatusException(int statusCode) {
            super("http error");
            this.statusCode = statusCode;
        }
    }

    static class CodeException extends Exception {
        CodeException() {
            super("code error");
        }
        public String code() {
            return "ECONNRESET";
        }
    }

    static class HeadersException extends Exception {
        public final Map<String, String> responseHeaders;
        HeadersException(Map<String, String> responseHeaders) {
            super("http error");
            this.responseHeaders = responseHeaders;
        }
    }

    static class AbortedException extends Exception {
        AbortedException() {
            super("The operation was aborted.");
        }
    }

    @Test
    void messageBasedNetworkClassification() {
        ModelRetryNormalizedError normalized = ModelRetryNormalizedError.extract(new IOException("fetch failed"));
        assertTrue(normalized.isNetworkError());
        assertFalse(normalized.isAbort());
        assertNull(normalized.statusCode());
        assertNull(normalized.errorCode());
    }

    @Test
    void networkExceptionClassClassification() {
        assertTrue(ModelRetryNormalizedError.extract(new ConnectException("refused")).isNetworkError());
        assertTrue(ModelRetryNormalizedError.extract(new SocketTimeoutException("timed out")).isNetworkError());
    }

    @Test
    void causeChainWalkFindsNestedNetworkError() {
        IOException outer = new IOException("outer failure", new SocketTimeoutException("nested"));
        ModelRetryNormalizedError normalized = ModelRetryNormalizedError.extract(outer);
        assertTrue(normalized.isNetworkError());
    }

    @Test
    void errorCodeAndStatusAreExtracted() {
        ModelRetryNormalizedError codeError = ModelRetryNormalizedError.extract(new CodeException());
        assertEquals("ECONNRESET", codeError.errorCode());
        assertTrue(codeError.isNetworkError());

        ModelRetryNormalizedError statusError = ModelRetryNormalizedError.extract(new StatusException(429));
        assertEquals(429, statusError.statusCode());
        assertFalse(statusError.isNetworkError());
    }

    @Test
    void abortLikeErrorsAreClassifiedAsAborts() {
        assertTrue(ModelRetryNormalizedError.extract(new CancellationException("cancelled")).isAbort());
        assertTrue(ModelRetryNormalizedError.extract(new AbortedException()).isAbort());
        assertTrue(ModelRetryNormalizedError.extract(
                new IOException("wrapped", new CancellationException("abort"))).isAbort());
    }

    @Test
    void retryAfterMsHeaderIsParsed() {
        HeadersException error = new HeadersException(Map.of("Retry-After-Ms", "150"));
        assertEquals(150L, ModelRetryNormalizedError.extract(error).retryAfterMs());
    }

    @Test
    void retryAfterSecondsHeaderIsParsed() {
        HeadersException error = new HeadersException(Map.of("retry-after", "2"));
        assertEquals(2000L, ModelRetryNormalizedError.extract(error).retryAfterMs());
    }

    @Test
    void retryAfterHttpDateHeaderIsParsed() {
        HeadersException error = new HeadersException(Map.of("retry-after", "Mon, 21 Oct 2030 07:28:00 GMT"));
        Long retryAfterMs = ModelRetryNormalizedError.extract(error).retryAfterMs();
        assertTrue(retryAfterMs != null && retryAfterMs > 0, "expected a future retry-after delay");
    }

    @Test
    void nestedResponseHeadersAreExtracted() {
        IOException error = new IOException("wrapped", new HeadersException(Map.of("retry-after-ms", "75")));
        assertEquals(75L, ModelRetryNormalizedError.extract(error).retryAfterMs());
    }

    @Test
    void withAbortSignalForcesAbort() {
        ModelRetryNormalizedError normalized = ModelRetryNormalizedError.of(429, null, "rate_limit", false, false);
        assertTrue(normalized.withAbortSignal(true).isAbort());
        assertFalse(normalized.withAbortSignal(false).isAbort());
    }

    @Test
    void statusCodeAndRetryAfterValidation() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ModelRetryNormalizedError.of(-1, null, null, false, false));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> ModelRetryNormalizedError.of(null, -5L, null, false, false));
    }
}
