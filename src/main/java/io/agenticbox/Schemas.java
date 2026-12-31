package io.agenticbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.util.Set;

/**
 * JSON Schema validation of tool inputs and outputs.
 *
 * <p>Public because a caller that invokes a tool outside the run loop must be able to validate
 * the result against the tool's declared output schema, exactly as the loop does.</p>
 */
public final class Schemas {
    private static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final String DIALECT = "https://json-schema.org/draft/2020-12/schema";
    private static final Set<String> REFERENCES = Set.of("$ref", "$dynamicRef", "$recursiveRef");
    private Schemas() {}

    static Schema compile(JsonNode schema) {
        if (schema.isNull()) return null;
        checkLocal(schema);
        return REGISTRY.getSchema(schema);
    }

    private static void checkLocal(JsonNode node) {
        node.properties().forEach(field -> {
            String key = field.getKey();
            JsonNode value = field.getValue();
            if ((REFERENCES.contains(key) && (!value.isTextual() || !value.textValue().startsWith("#")))
                    || key.equals("$id") || (key.equals("$schema") && !DIALECT.equals(value.textValue()))) {
                throw new IllegalArgumentException("Only local JSON Schema references and the default dialect are supported");
            }
        });
        node.forEach(Schemas::checkLocal);
    }

    /** Validates {@code value} against {@code schema}; a null or JSON-null schema accepts anything. */
    public static void validate(JsonNode schema, JsonNode value, String message) {
        Schema compiled = compile(schema);
        if (compiled != null && !compiled.validate(value).isEmpty()) {
            throw new RunException(RunException.Kind.SCHEMA, message);
        }
    }
}
