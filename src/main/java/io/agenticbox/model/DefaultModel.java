package io.agenticbox.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.config.Config;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Default model resolution, mirroring {@code src/defaultModel.ts}.
 *
 * <p>Two families of questions live here: which model name is the default (the
 * {@code OPENAI_DEFAULT_MODEL} environment variable, else {@value #DEFAULT_MODEL}), and whether a
 * model belongs to the GPT-5-and-newer reasoning family. The chat aliases
 * ({@code gpt-5.*-chat-latest}) belong to the family name-wise but reject
 * {@code reasoning.effort}, so they are excluded before anything else is decided.</p>
 */
public final class DefaultModel {
    private DefaultModel() {}

    /** The environment variable that overrides the default model name. */
    public static final String OPENAI_DEFAULT_MODEL_ENV_VARIABLE_NAME = "OPENAI_DEFAULT_MODEL";

    /** The model used when the environment variable is unset or empty. */
    public static final String DEFAULT_MODEL = "gpt-5.6-luna";

    private static final List<Pattern> GPT_5_CHAT_MODEL_PATTERNS = List.of(
            Pattern.compile("^gpt-5-chat-latest$"),
            Pattern.compile("^gpt-5\\.1-chat-latest$"),
            Pattern.compile("^gpt-5\\.2-chat-latest$"),
            Pattern.compile("^gpt-5\\.3-chat-latest$"));

    private static final Pattern GPT_VERSION = Pattern.compile("^gpt-(\\d+)(?:\\.\\d+)?(?:-|$)");

    /** The per-model reasoning effort defaults; the first matching pattern wins. */
    private static final List<ReasoningDefault> REASONING_DEFAULTS = List.of(
            new ReasoningDefault("^gpt-6-astra$", "low"),
            new ReasoningDefault("^gpt-5(?:-\\d{4}-\\d{2}-\\d{2})?$", "low"),
            new ReasoningDefault("^gpt-5\\.1(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.2(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.2-pro(?:-\\d{4}-\\d{2}-\\d{2})?$", "medium"),
            new ReasoningDefault("^gpt-5\\.2-codex$", "low"),
            new ReasoningDefault("^gpt-5\\.3-codex$", "none"),
            new ReasoningDefault("^gpt-5\\.4(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.4-pro(?:-\\d{4}-\\d{2}-\\d{2})?$", "medium"),
            new ReasoningDefault("^gpt-5\\.4-mini(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.4-nano(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.5(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.6$", "none"),
            new ReasoningDefault("^gpt-5\\.6-sol(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.6-terra(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"),
            new ReasoningDefault("^gpt-5\\.6-luna(?:-\\d{4}-\\d{2}-\\d{2})?$", "none"));

    /** Whether {@code modelName} needs {@code reasoning} settings, i.e. is a non-chat GPT-5 model. */
    public static boolean gpt5ReasoningSettingsRequired(String modelName) {
        if (modelName == null || isChatAlias(modelName)) {
            return false;
        }
        return modelName.startsWith("gpt-5");
    }

    /**
     * Whether {@code modelName} belongs to the GPT-5-and-newer settings family. Unlike
     * {@link #gpt5ReasoningSettingsRequired(String)} this only requires a {@code gpt-<n>} prefix
     * with {@code n >= 5}, so unreleased variants are still recognised.
     */
    public static boolean isGpt5OrNewerReasoningModel(String modelName) {
        if (modelName == null || isChatAlias(modelName)) {
            return false;
        }
        var matcher = GPT_VERSION.matcher(modelName);
        if (!matcher.find()) {
            return false;
        }
        return Long.parseLong(matcher.group(1)) >= 5;
    }

    /** Whether the default model belongs to the GPT-5-and-newer family. */
    public static boolean isGpt5OrNewerDefault() {
        return isGpt5OrNewerReasoningModel(getDefaultModel());
    }

    /** Whether the default model needs reasoning settings. */
    public static boolean isGpt5Default() {
        return gpt5ReasoningSettingsRequired(getDefaultModel());
    }

    /**
     * The default model name: {@code OPENAI_DEFAULT_MODEL} lowercased, or
     * {@value #DEFAULT_MODEL}. An empty variable counts as unset.
     */
    public static String getDefaultModel() {
        String configured = Config.loadEnv().get(OPENAI_DEFAULT_MODEL_ENV_VARIABLE_NAME);
        if (configured == null || configured.isEmpty()) {
            return DEFAULT_MODEL;
        }
        return configured.toLowerCase(Locale.ROOT);
    }

    /**
     * The default settings for {@code model} (or for {@link #getDefaultModel()} when null).
     *
     * <p>GPT-5-and-newer models always get {@code text.verbosity=low}; a known variant also gets
     * its default {@code reasoning.effort}. Anything else gets an empty settings object, matching
     * the legacy default.</p>
     */
    public static ModelSettings getDefaultModelSettings(String model) {
        String effective = model == null ? getDefaultModel() : model;
        if (!isGpt5OrNewerReasoningModel(effective)) {
            return ModelSettings.builder().build();
        }
        ObjectNode text = JsonNodeFactory.instance.objectNode();
        text.put("verbosity", "low");
        ModelSettings.Builder builder = ModelSettings.builder().text(text);
        String effort = getDefaultReasoningEffort(effective);
        if (effort != null) {
            ObjectNode reasoning = JsonNodeFactory.instance.objectNode();
            reasoning.put("effort", effort);
            builder.reasoning(reasoning);
        }
        return builder.build();
    }

    /** The model-specific default reasoning effort, or {@code null} when none is known. */
    public static String getDefaultReasoningEffort(String modelName) {
        if (modelName == null) {
            return null;
        }
        for (ReasoningDefault entry : REASONING_DEFAULTS) {
            if (entry.pattern().matcher(modelName).find()) {
                return entry.effort();
            }
        }
        return null;
    }

    private static boolean isChatAlias(String modelName) {
        for (Pattern pattern : GPT_5_CHAT_MODEL_PATTERNS) {
            if (pattern.matcher(modelName).find()) {
                return true;
            }
        }
        return false;
    }

    /** A {@code (pattern, effort)} pair from the TypeScript default table. */
    public record ReasoningDefault(Pattern pattern, String effort) {
        public ReasoningDefault(String pattern, String effort) {
            this(Pattern.compile(pattern), effort);
        }
    }

    /** Exposed for callers that need the raw JSON form of {@link #getDefaultModelSettings(String)}. */
    public static JsonNode defaultModelSettingsJson(String model) {
        return getDefaultModelSettings(model).toJson();
    }
}
