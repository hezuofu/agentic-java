package io.agenticbox.types;

/**
 * Compile-time type aliases from {@code types/aliases.ts} and {@code types/helpers.ts}.
 *
 * <p>Most TypeScript aliases here are purely compile-time (they add no runtime API). Their Java
 * equivalents are documented inline and, where a useful runtime value exists, provided as a
 * concrete class.
 *
 * <ul>
 *   <li>{@code UnknownContext = unknown} &rarr; {@link Object}.</li>
 *   <li>{@code AgentOutputItem} and {@code AgentInputItem} are the {@code ModelItem} union
 *       (aliases.ts lists the same members); use {@link ModelItem}.</li>
 *   <li>{@code ResponseOutputItem = ModelItem} &rarr; {@link ModelItem}.</li>
 *   <li>{@code ResponseStreamEvent = StreamEvent} &rarr;
 *       {@code io.agenticbox.model.StreamEvent} (already ported in the {@code model} package).</li>
 *   <li>{@code JsonSchemaDefinitionEntry = Record<string, any>} &rarr; {@code JsonNode} object.</li>
 *   <li>{@code DeepPartial}, {@code ExtractAgentOutput}, {@code ExtractHandoffOutput},
 *       {@code HandoffsOutput}, {@code ResolveParsedToolParameters},
 *       {@code ResolvedAgentOutput}, {@code SnakeToCamelCase} and {@code Expand} are
 *       compile-time conditional/mapped types with no Java runtime API and are suppressed.</li>
 * </ul>
 */
public final class Aliases {
    private Aliases() {}

    /**
     * The literal {@code 'text'} output type marker ({@code TextOutput = 'text'}).
     */
    public static final class TextOutput {
        public static final String VALUE = "text";

        private TextOutput() {}
    }
}
