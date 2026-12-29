package io.agenticbox.tracing;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.PrintStream;
import java.util.List;

/**
 * Prints traces and spans to the console, mirroring {@code ConsoleSpanExporter}.
 * Honors the global tracing-disabled flag and the sensitive-data redaction
 * switch. When redaction is on, only a placeholder line is printed and payloads
 * are never serialized.
 */
public class ConsoleSpanExporter implements TracingExporter {
    private final PrintStream out;

    public ConsoleSpanExporter() {
        this(System.out);
    }

    public ConsoleSpanExporter(PrintStream out) {
        this.out = out;
    }

    @Override
    public void export(List<?> items) {
        if (TracingConfig.disabled()) {
            TracingLog.debug("Tracing is disabled. Skipping export");
            return;
        }

        int skipped = 0;
        for (Object item : items) {
            if (SensitiveData.redacted()) {
                out.println(item instanceof Trace
                        ? "[Exporter] Export trace. Trace data is redacted."
                        : "[Exporter] Export span. Span data is redacted.");
                continue;
            }
            if (item instanceof Trace trace) {
                out.println("[Exporter] Export trace traceId=" + trace.traceId() + " name=" + trace.name()
                        + (trace.groupId() != null ? " groupId=" + trace.groupId() : ""));
            } else if (item instanceof Span<?> span) {
                String serialized;
                try {
                    JsonNode json = span.toJson();
                    if (json == null) {
                        skipped++;
                        continue;
                    }
                    serialized = json.toString();
                } catch (RuntimeException e) {
                    skipped++;
                    continue;
                }
                out.println("[Exporter] Export span: " + serialized);
            }
        }

        if (skipped > 0) {
            TracingLog.warn("[non-fatal] Tracing: skipped " + skipped + " of " + items.size()
                    + " items during serialization.");
        }
    }
}
