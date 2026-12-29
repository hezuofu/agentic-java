package io.agenticbox.model;

/**
 * Whether the run loop asked the model adapter to emit trace spans for a
 * request. Mirrors {@code ModelTracing} in {@code model.ts}, which TypeScript
 * models as the union {@code boolean | 'enabled_without_data'}.
 *
 * <p>Java has no union type, so the three states become an enum:
 * {@link #DISABLED} for {@code false}, {@link #ENABLED} for {@code true} and
 * {@link #ENABLED_WITHOUT_DATA} for {@code 'enabled_without_data'} (spans are
 * emitted but sensitive payloads stay redacted).</p>
 */
public enum ModelTracing {

    /** {@code false}: the adapter must not emit spans. */
    DISABLED,

    /** {@code true}: spans are emitted with the payloads the caller supplied. */
    ENABLED,

    /** {@code 'enabled_without_data'}: spans are emitted but payloads are redacted. */
    ENABLED_WITHOUT_DATA;

    /** True for both enabled states; adapters use this to skip all span work. */
    public boolean isEnabled() {
        return this != DISABLED;
    }

    /** True only when payloads may be attached to the spans. */
    public boolean includesData() {
        return this == ENABLED;
    }

    /** The TypeScript wire value: {@code false}, {@code true} or the mode string. */
    public Object toJson() {
        return switch (this) {
            case DISABLED -> Boolean.FALSE;
            case ENABLED -> Boolean.TRUE;
            case ENABLED_WITHOUT_DATA -> "enabled_without_data";
        };
    }

    /**
     * Parses the TypeScript union: booleans map to the two boolean states and
     * {@code "enabled_without_data"} to {@link #ENABLED_WITHOUT_DATA}.
     *
     * @throws IllegalArgumentException for {@code null} or any other value
     */
    public static ModelTracing fromValue(Object value) {
        if (value instanceof Boolean flag) {
            return flag ? ENABLED : DISABLED;
        }
        if ("enabled_without_data".equals(value)) {
            return ENABLED_WITHOUT_DATA;
        }
        throw new IllegalArgumentException(
            "Model tracing must be a boolean or 'enabled_without_data', got " + value);
    }
}
