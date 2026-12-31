package io.agenticbox.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.config.Config;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Ports {@code src/logger.ts} behaviour, including the redaction flags. */
class LoggingTest {

    /** Captures the rendered calls so redaction can be asserted without a log backend. */
    private static final class RecordingLog implements Log {
        private final String namespace;
        private final List<String> entries = new ArrayList<>();
        private boolean dontLogModelData;
        private boolean dontLogToolData;

        RecordingLog(String namespace) {
            this.namespace = namespace;
        }

        RecordingLog withFlags(boolean model, boolean tool) {
            this.dontLogModelData = model;
            this.dontLogToolData = tool;
            return this;
        }

        @Override
        public String namespace() {
            return namespace;
        }

        @Override
        public boolean dontLogModelData() {
            return dontLogModelData;
        }

        @Override
        public boolean dontLogToolData() {
            return dontLogToolData;
        }

        @Override
        public void debug(String message, Object... args) {
            entries.add("debug:" + message + "/" + args.length + "/" + render(args));
        }

        @Override
        public void error(String message, Object... args) {
            entries.add("error:" + message + "/" + args.length + "/" + render(args));
        }

        @Override
        public void warn(String message, Object... args) {
            entries.add("warn:" + message + "/" + args.length + "/" + render(args));
        }

        private static String render(Object... args) {
            StringBuilder sb = new StringBuilder();
            for (Object arg : args) {
                if (!sb.isEmpty()) {
                    sb.append('|');
                }
                sb.append(arg);
            }
            return sb.toString();
        }
    }

    @AfterEach
    void clearOverride() {
        Config.resetSensitiveDataLoggingEnabled();
    }

    @Test
    void getLoggerBindsTheNamespaceAndDefaultsToTheGlobalOne() {
        assertEquals("custom", Loggers.getLogger("custom").namespace());
        assertEquals(Loggers.DEFAULT_NAMESPACE, Loggers.getLogger().namespace());
        assertEquals(Loggers.DEFAULT_NAMESPACE, Loggers.getLogger("").namespace());
        assertEquals("openai-agents:core", Loggers.LOGGER.namespace());
    }

    @Test
    void safeErrorTypeFollowsJavaScriptTypeof() {
        assertEquals("object", Loggers.getSafeErrorType(null));
        assertEquals("object", Loggers.getSafeErrorType(new IllegalStateException("boom")));
        assertEquals("string", Loggers.getSafeErrorType("text"));
        assertEquals("number", Loggers.getSafeErrorType(42));
        assertEquals("boolean", Loggers.getSafeErrorType(true));
        assertEquals("function", Loggers.getSafeErrorType((Runnable) () -> {}));
    }

    @Test
    void toolErrorForwardsErrorAndDetailsWhenLoggingIsAllowed() {
        RecordingLog log = new RecordingLog("t").withFlags(false, false);
        SensitiveLogging.logToolActionError(log, "run failed", new IllegalStateException("boom"), "extra");
        assertEquals(1, log.entries.size());
        assertTrue(log.entries.get(0).startsWith("error:run failed/2/"));
        assertTrue(log.entries.get(0).contains("extra"));
    }

    @Test
    void toolErrorRedactsToTheErrorTypeWhenToolDataIsHidden() {
        RecordingLog log = new RecordingLog("t").withFlags(false, true);
        SensitiveLogging.logToolActionError(log, "run failed", new IllegalStateException("boom"), "extra");
        assertEquals("error:run failed/1/object", log.entries.get(0));
    }

    @Test
    void modelErrorUsesTheModelFlagOnly() {
        RecordingLog log = new RecordingLog("t").withFlags(true, false);
        SensitiveLogging.logModelActionError(log, "model failed", "secret");
        assertEquals("error:model failed/1/string", log.entries.get(0));
    }

    @Test
    void combinedActionsRedactWhenEitherFlagIsSet() {
        RecordingLog log = new RecordingLog("t").withFlags(false, true);
        SensitiveLogging.logModelAndToolActionWarning(log, "both", "payload");
        assertEquals("warn:both/1/string", log.entries.get(0));

        RecordingLog clean = new RecordingLog("t").withFlags(false, false);
        SensitiveLogging.logModelAndToolActionError(clean, "both", "payload", "d1");
        assertEquals("error:both/2/payload|d1", clean.entries.get(0));
    }

    @Test
    void debugVariantKeepsTheLevel() {
        RecordingLog log = new RecordingLog("t").withFlags(false, false);
        SensitiveLogging.logToolActionDebug(log, "trace", "err");
        assertEquals("debug:trace/1/err", log.entries.get(0));
    }

    @Test
    void programmaticOverrideBeatsTheEnvironmentFlags() {
        Config.resetSensitiveDataLoggingEnabled();
        Config.setSensitiveDataLoggingEnabled(true);
        assertEquals(false, Config.dontLogModelData());
        assertEquals(false, Config.dontLogToolData());

        Config.setSensitiveDataLoggingEnabled(false);
        assertTrue(Config.dontLogModelData());
        // Clearing the override hands control back to the environment flags.
        Config.resetSensitiveDataLoggingEnabled();
        assertEquals(Config.isEnabled("OPENAI_AGENTS_DONT_LOG_MODEL_DATA", true),
                Config.dontLogModelData());
    }

    @Test
    void nonBooleanOverrideClearsAndThrows() {
        Config.setSensitiveDataLoggingEnabled(true);
        try {
            Config.setSensitiveDataLoggingEnabled(null);
            throw new AssertionError("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(Config.dontLogModelData(), "override must be cleared before throwing");
        }
    }

    @Test
    void tracingDisabledHonoursTheTestEnvironment() {
        // On the JVM there is no browser, so only NODE_ENV and the env flag can disable tracing.
        boolean nodeTest = "test".equalsIgnoreCase(System.getenv("NODE_ENV"));
        boolean flag = Config.isEnabled("OPENAI_AGENTS_DISABLE_TRACING");
        assertEquals(nodeTest || flag, Config.tracingDisabled());
        assertEquals(false, Config.isBrowserEnvironment());
    }
}
