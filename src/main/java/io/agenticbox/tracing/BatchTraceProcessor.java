package io.agenticbox.tracing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Buffers traces and spans and exports them in batches, mirroring
 * {@code BatchTraceProcessor} in {@code packages/agentic/src/tracing/processor.ts}.
 *
 * <p>Behavior:</p>
 * <ul>
 *   <li>Traces are buffered on {@code onTraceStart}; spans on {@code onSpanEnd}.</li>
 *   <li>When the buffer exceeds the export-trigger size an export runs immediately.</li>
 *   <li>A daemon scheduler exports every {@code scheduleDelay} ms.</li>
 *   <li>When the buffer would exceed {@code maxQueueSize} new items are dropped.</li>
 *   <li>{@code shutdown} drains the buffer (best-effort within the timeout).</li>
 * </ul>
 */
public class BatchTraceProcessor implements TracingProcessor {

    /** Mirrors {@code BatchTraceProcessorOptions}. */
    public record Options(int maxQueueSize, int maxBatchSize, long scheduleDelay,
                          double exportTriggerRatio) {
        public static final Options DEFAULT = new Options(1000, 100, 5000, 0.8);

        public Options {
            maxBatchSize = maxBatchSize >= 1 ? Math.floorDiv(maxBatchSize, 1) : 1;
            if (maxQueueSize <= 0) {
                throw new IllegalArgumentException("maxQueueSize must be positive");
            }
            if (scheduleDelay < 0) {
                throw new IllegalArgumentException("scheduleDelay must not be negative");
            }
        }
    }

    private final int maxQueueSize;
    private final int maxBatchSize;
    private final long scheduleDelay;
    private final int exportTriggerSize;
    private final TracingExporter exporter;

    private final List<Object> buffer = new ArrayList<>();
    private final Object lock = new Object();
    private ScheduledExecutorService scheduler;
    private boolean exportInProgress;

    public BatchTraceProcessor(TracingExporter exporter) {
        this(exporter, Options.DEFAULT);
    }

    public BatchTraceProcessor(TracingExporter exporter, Options options) {
        this.exporter = Objects.requireNonNull(exporter, "exporter");
        this.maxQueueSize = options.maxQueueSize();
        this.maxBatchSize = options.maxBatchSize();
        this.scheduleDelay = options.scheduleDelay();
        this.exportTriggerSize = (int) (options.maxQueueSize() * options.exportTriggerRatio());
        start();
    }

    public synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "agentic-trace-batch");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(this::scheduledExport, scheduleDelay, scheduleDelay, TimeUnit.MILLISECONDS);
    }

    private void scheduledExport() {
        try {
            exportBatches(false);
        } catch (RuntimeException e) {
            TracingLog.error("Tracing exporter failed during scheduled export", e);
        }
    }

    private void safeAddItem(Object item) {
        synchronized (lock) {
            if (buffer.size() + 1 > maxQueueSize) {
                TracingLog.error("Dropping trace because buffer is full");
                return;
            }
            buffer.add(item);
            if (buffer.size() > exportTriggerSize) {
                exportBatches(false);
            }
        }
    }

    private void exportBatches(boolean force) {
        List<Object> items;
        synchronized (lock) {
            if (buffer.isEmpty()) {
                return;
            }
            int take = force ? buffer.size() : Math.min(maxBatchSize, buffer.size());
            items = new ArrayList<>(buffer.subList(0, take));
            buffer.subList(0, take).clear();
            exportInProgress = true;
        }
        try {
            for (int i = 0; i < items.size(); i += maxBatchSize) {
                List<Object> batch = items.subList(i, Math.min(i + maxBatchSize, items.size()));
                try {
                    exporter.export(batch);
                } catch (RuntimeException e) {
                    TracingLog.error("Tracing exporter failed to export batch", e);
                }
            }
        } finally {
            synchronized (lock) {
                exportInProgress = false;
            }
        }
    }

    @Override
    public void onTraceStart(Trace trace) {
        safeAddItem(trace);
    }

    @Override
    public void onTraceEnd(Trace trace) {
        // Traces are exported on start; nothing to do on end.
    }

    @Override
    public void onSpanStart(Span<?> span) {
        // Spans are exported on end.
    }

    @Override
    public void onSpanEnd(Span<?> span) {
        safeAddItem(span);
    }

    @Override
    public void shutdown(long timeoutMillis) {
        long deadline = timeoutMillis > 0 ? System.currentTimeMillis() + timeoutMillis : Long.MAX_VALUE;
        while (true) {
            boolean drainNow;
            synchronized (lock) {
                if (buffer.isEmpty() && !exportInProgress) {
                    break;
                }
                // The reference drives the buffer out itself while shutting down. Waiting for the
                // periodic scheduler is not enough: it may already be stopped, which would leave
                // the buffer permanently non-empty and this loop would never finish.
                drainNow = !exportInProgress && !buffer.isEmpty();
            }
            if (drainNow) {
                exportBatches(true);
            }
            if (System.currentTimeMillis() >= deadline) {
                break;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        synchronized (lock) {
            if (!buffer.isEmpty()) {
                exportBatches(true);
            }
        }
        synchronized (this) {
            if (scheduler != null) {
                scheduler.shutdown();
                scheduler = null;
            }
        }
    }

    @Override
    public void forceFlush() {
        synchronized (lock) {
            exportBatches(true);
        }
    }

    /** Number of items currently buffered (for tests). */
    public int bufferedCount() {
        synchronized (lock) {
            return buffer.size();
        }
    }
}
