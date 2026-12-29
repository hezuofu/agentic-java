package io.agenticbox;

import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Cancellation {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    public void cancel() { cancelled.set(true); }
    public boolean isCancelled() { return cancelled.get(); }
    public void check() {
        if (cancelled.get() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Agent run cancelled");
        }
    }
}
