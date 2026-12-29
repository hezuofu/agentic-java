package io.agenticbox.json;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Port of the strict JSON Schema transformation used by {@code packages/agentic/src/utils/strictToolSchema.ts}
 * (entry points {@code toOpenAIStrictToolSchema}, {@code prepareOpenAIStrictToolSchema},
 * {@code assertOpenAIStrictToolSchemaPreservesOpenObjects}, {@code stripStrictNullsForJsonSchema} and
 * {@code isJsonSchemaDepthError}).
 *
 * <p>The transformation converts a JSON Schema into an OpenAI "strict" tool schema:
 * every object gains {@code additionalProperties: false} and a complete {@code required} array, optional
 * properties that disallow {@code null} are wrapped in {@code anyOf: [&lt;schema&gt;, {"type": "null"}]}, and
 * local {@code $ref}/{@code $defs} references are stabilized so the produced schema and the local argument
 * normalizer resolve the same nodes. Physical container depth is limited to 100. Unsupported applicators
 * ({@code allOf}, {@code oneOf}, {@code if}/{@code then}, {@code patternProperties}, ...) are rejected with a
 * {@link UserError}, matching the upstream strict-mode contract.
 */
public final class StrictToolSchema {

    /** Physical schema depth limit (see {@code MAX_JSON_SCHEMA_DEPTH} upstream). */
    public static final int MAX_JSON_SCHEMA_DEPTH = 100;

    private static final JsonNodeFactory NF = JsonNodeFactory.instance;

    private StrictToolSchema() {}

    // --- Public entry points -------------------------------------------------

    /**
     * Returns the strict schema equivalent of {@code schema} without an input normalizer.
     * Equivalent to {@code toOpenAIStrictToolSchema(schema)} in TypeScript.
     */
    public static JsonNode toOpenAIStrictToolSchema(JsonNode schema) {
        return prepareOpenAIStrictToolSchemaInternal(schema, false).schema();
    }

    /**
     * Returns the strict schema plus an input normalizer that strips synthetic {@code null} values from
     * optional JSON Schema fields. Equivalent to {@code prepareOpenAIStrictToolSchema(schema)} in TypeScript.
     */
    public static PreparedStrictToolSchema prepareOpenAIStrictToolSchema(JsonNode schema) {
        return prepareOpenAIStrictToolSchemaInternal(schema, true);
    }

    /**
     * Verifies that converting {@code schema} to strict mode preserves its accepted values (rejects open
     * JSON Schema objects). Equivalent to {@code assertOpenAIStrictToolSchemaPreservesOpenObjects(schema)}.
     */
    public static void assertOpenAIStrictToolSchemaPreservesOpenObjects(JsonNode schema) {
        assertJsonSchemaDepth(schema);
        validateOpenAIStrictJsonSchema(schema, schema, new TraversalState(), true, true, 1);
    }

    /**
     * Strips strict-mode synthetic {@code null} values from {@code value} given the JSON Schema {@code schema}.
     * Equivalent to {@code stripStrictNullsForJsonSchema(schema, value)} in TypeScript.
     */
    public static JsonNode stripStrictNullsForJsonSchema(JsonNode schema, JsonNode value) {
        if (schema == null || !schema.isObject()) {
            return value;
        }
        return prepareOpenAIStrictToolSchema(schema).normalizeInput(value);
    }

    /**
     * Returns {@code true} when {@code error} is the JSON Schema depth-limit error. Equivalent to
     * {@code isJsonSchemaDepthError(error)} in TypeScript.
     */
    public static boolean isJsonSchemaDepthError(Throwable error) {
        return error instanceof JsonSchemaDepthException;
    }

    // --- Prepared schema + normalizer ----------------------------------------

    /** Result of {@link #prepareOpenAIStrictToolSchema(JsonNode)}: a strict schema and its input normalizer. */
    public static final class PreparedStrictToolSchema {
        private final JsonNode schema;
        private final Context context;

        PreparedStrictToolSchema(JsonNode schema, Context context) {
            this.schema = schema;
            this.context = context;
        }

        /** The prepared strict schema. */
        public JsonNode schema() {
            return schema;
        }

        /** Normalizes an input value against the prepared schema (see {@code normalizeInput} upstream). */
        public JsonNode normalizeInput(JsonNode value) {
            return normalizeStrictJsonSchemaValue(schema, value, context);
        }
    }

    // --- Internal state ------------------------------------------------------

    private static final class TraversalState {
        final IdentityHashMap<JsonNode, Boolean> activeSchemas = new IdentityHashMap<>();
        final IdentityHashMap<JsonNode, Integer> visitedDepths = new IdentityHashMap<>();
    }

    private static final class Context {
        final JsonNode originalRoot;
        JsonNode preparedRoot;
        final IdentityHashMap<JsonNode, JsonNode> preparedSchemas;
        final List<ReferenceEntry> references = new ArrayList<>();
        final IdentityHashMap<JsonNode, JsonNode> syntheticNullableSchemas;

        Context(JsonNode originalRoot,
                IdentityHashMap<JsonNode, JsonNode> preparedSchemas,
                IdentityHashMap<JsonNode, JsonNode> syntheticNullableSchemas) {
            this.originalRoot = originalRoot;
            this.preparedSchemas = preparedSchemas;
            this.syntheticNullableSchemas = syntheticNullableSchemas;
        }
    }

    private static final class ReferenceEntry {
        final String originalReference;
        final ObjectNode preparedSchema;

        ReferenceEntry(String originalReference, ObjectNode preparedSchema) {
            this.originalReference = originalReference;
            this.preparedSchema = preparedSchema;
        }
    }

    private static final Set<String> UNSUPPORTED_KEYWORDS = Set.of(
            "$dynamicRef",
            "$recursiveRef",
            "additionalItems",
            "allOf",
            "contains",
            "contentSchema",
            "dependencies",
            "dependentRequired",
            "dependentSchemas",
            "else",
            "if",
            "maxContains",
            "minContains",
            "not",
            "oneOf",
            "patternProperties",
            "prefixItems",
            "propertyNames",
            "then",
            "unevaluatedItems",
            "unevaluatedProperties");

    private static final Set<String> REFERENCE_METADATA_KEYWORDS = Set.of(
            "$anchor",
            "$comment",
            "$defs",
            "$id",
            "$ref",
            "$schema",
            "default",
            "deprecated",
            "description",
            "definitions",
            "examples",
            "readOnly",
            "title",
            "writeOnly");

    private static final Set<String> ANY_OF_METADATA_KEYWORDS;
    static {
        Set<String> set = new HashSet<>(REFERENCE_METADATA_KEYWORDS);
        set.add("anyOf");
        ANY_OF_METADATA_KEYWORDS = Set.copyOf(set);
    }

    // --- Depth -----------------------------------------------------------------

    private static void assertSafeJsonSchemaDepth(int depth) {
        if (depth > MAX_JSON_SCHEMA_DEPTH) {
            throw new JsonSchemaDepthException();
        }
    }

    private static void assertJsonSchemaDepth(JsonNode schema) {
        // Mirrors assertJsonSchemaPhysicalDepth upstream: descends every container child with a visited-depth
        // guard, asserting depth <= MAX_JSON_SCHEMA_DEPTH. JsonPointers implements identical semantics.
        JsonPointers.assertPhysicalDepth(schema, MAX_JSON_SCHEMA_DEPTH);
    }

    private static boolean enterJsonSchemaTraversal(JsonNode schema, TraversalState state, int depth) {
        if (state.activeSchemas.containsKey(schema)) {
            return false;
        }
        Integer visitedDepth = state.visitedDepths.get(schema);
        if (visitedDepth != null && visitedDepth >= depth) {
            return false;
        }
        assertSafeJsonSchemaDepth(depth);
        state.visitedDepths.put(schema, depth);
        state.activeSchemas.put(schema, Boolean.TRUE);
        return true;
    }

    private static void leaveJsonSchemaTraversal(JsonNode schema, TraversalState state) {
        state.activeSchemas.remove(schema);
    }

    // --- Preparation -----------------------------------------------------------

    private static PreparedStrictToolSchema prepareOpenAIStrictToolSchemaInternal(
            JsonNode schema, boolean requireUnambiguousNormalization) {
        assertJsonSchemaDepth(schema);
        validateOpenAIStrictProviderSchema(schema, schema, new TraversalState(), 1);
        validateOpenAIStrictJsonSchema(
                schema, schema, new TraversalState(), requireUnambiguousNormalization, false, 1);
        IdentityHashMap<JsonNode, JsonNode> preparedSchemas = new IdentityHashMap<>();
        IdentityHashMap<JsonNode, JsonNode> syntheticNullableSchemas = new IdentityHashMap<>();
        Context context = new Context(schema, preparedSchemas, syntheticNullableSchemas);
        JsonNode strictSchema = ensureStrictSchemaEntry(schema.deepCopy(), schema, context, true);
        stabilizeLocalJsonSchemaReferences(strictSchema, context);
        context.preparedRoot = strictSchema;
        return new PreparedStrictToolSchema(strictSchema, context);
    }

    // --- Core recursive transformation (ensureStrictSchemaEntry upstream) ------

    private static JsonNode ensureStrictSchemaEntry(
            JsonNode entry, JsonNode originalEntry, Context context, boolean isRoot) {
        if (entry == null || !entry.isObject()) {
            return entry;
        }
        ObjectNode record = (ObjectNode) entry;
        ObjectNode originalRecord =
                originalEntry != null && originalEntry.isObject() ? (ObjectNode) originalEntry : null;
        if (originalRecord != null) {
            JsonNode preparedRecord = context.preparedSchemas.get(originalRecord);
            if (preparedRecord != null) {
                return preparedRecord;
            }
            context.preparedSchemas.put(originalRecord, record);
        }
        if (originalRecord != null && originalRecord.has("$ref") && originalRecord.get("$ref").isTextual()) {
            context.references.add(
                    new ReferenceEntry(originalRecord.get("$ref").asText(), record));
        }

        ObjectNode properties =
                record.has("properties") && record.get("properties").isObject()
                        ? (ObjectNode) record.get("properties")
                        : null;
        ObjectNode originalProperties =
                originalRecord != null
                                && originalRecord.has("properties")
                                && originalRecord.get("properties").isObject()
                        ? (ObjectNode) originalRecord.get("properties")
                        : null;
        boolean hasObjectKeywords = properties != null || record.has("additionalProperties");

        if (record.get("type") == null
                && hasObjectKeywords
                && !isAdditionalPropertiesFalse(record)) {
            throw new UserError(
                    "Cannot convert a typeless open JSON schema to strict mode. Set `type: \"object\"` with `additionalProperties: false`, or disable strict mode.");
        }

        if (!isRoot && record.get("type") == null && properties != null) {
            record.put("type", "object");
        }

        if (schemaConvertsObjectProperties(record) && properties != null) {
            ObjectNode preparedProperties = shallowCopy(properties);
            Set<String> originalRequired = requiredSet(originalRecord);
            List<Map.Entry<String, JsonNode>> entries = entries(properties);
            for (Map.Entry<String, JsonNode> field : entries) {
                String key = field.getKey();
                JsonNode value = field.getValue();
                JsonNode originalValue =
                        originalProperties != null && originalProperties.has(key)
                                ? originalProperties.get(key)
                                : value;
                boolean optional = !originalRequired.contains(key);
                String nullability =
                        optional
                                ? getKnownJsonSchemaNullability(originalValue, context.originalRoot, 1)
                                : null;
                JsonNode normalized = ensureStrictSchemaEntry(value, originalValue, context, false);
                if ("disallows".equals(nullability)) {
                    preparedProperties.set(key, wrapNullableSchema(normalized, context.syntheticNullableSchemas));
                } else {
                    preparedProperties.set(key, normalized);
                }
            }
            record.set("properties", preparedProperties);
            ArrayNode required = arrayNode();
            preparedProperties.fieldNames().forEachRemaining(required::add);
            record.set("required", required);
            record.put("additionalProperties", false);
        }

        for (String key : new String[] {"$defs", "definitions"}) {
            JsonNode nested = record.get(key);
            ObjectNode originalNested =
                    originalRecord != null && originalRecord.get(key) != null && originalRecord.get(key).isObject()
                            ? (ObjectNode) originalRecord.get(key)
                            : null;
            if (nested != null && nested.isObject()) {
                ObjectNode nestedObj = (ObjectNode) nested;
                List<Map.Entry<String, JsonNode>> entries = entries(nestedObj);
                for (Map.Entry<String, JsonNode> field : entries) {
                    JsonNode originalNestedValue =
                            originalNested != null && originalNested.has(field.getKey())
                                    ? originalNested.get(field.getKey())
                                    : field.getValue();
                    nestedObj.set(
                            field.getKey(),
                            ensureStrictSchemaEntry(
                                    field.getValue(), originalNestedValue, context, false));
                }
            }
        }

        JsonNode anyOf = record.get("anyOf");
        if (anyOf != null && anyOf.isArray()) {
            ArrayNode anyOfArr = (ArrayNode) anyOf;
            ArrayNode originalAnyOf =
                    originalRecord != null
                                    && originalRecord.get("anyOf") != null
                                    && originalRecord.get("anyOf").isArray()
                            ? (ArrayNode) originalRecord.get("anyOf")
                            : null;
            ArrayNode newAnyOf = arrayNode();
            for (int i = 0; i < anyOfArr.size(); i++) {
                JsonNode originalBranch =
                        originalAnyOf != null && i < originalAnyOf.size()
                                ? originalAnyOf.get(i)
                                : anyOfArr.get(i);
                newAnyOf.add(ensureStrictSchemaEntry(anyOfArr.get(i), originalBranch, context, false));
            }
            record.set("anyOf", newAnyOf);
        }

        JsonNode items = record.get("items");
        JsonNode originalItems = originalRecord != null ? originalRecord.get("items") : null;
        if (items != null && items.isArray()) {
            ArrayNode itemsArr = (ArrayNode) items;
            ArrayNode originalItemsArr =
                    originalItems != null && originalItems.isArray() ? (ArrayNode) originalItems : null;
            ArrayNode newItems = arrayNode();
            for (int i = 0; i < itemsArr.size(); i++) {
                JsonNode originalItem =
                        originalItemsArr != null && i < originalItemsArr.size()
                                ? originalItemsArr.get(i)
                                : itemsArr.get(i);
                newItems.add(ensureStrictSchemaEntry(itemsArr.get(i), originalItem, context, false));
            }
            record.set("items", newItems);
        } else if (items != null && items.isObject()) {
            record.set("items", ensureStrictSchemaEntry(items, originalItems != null ? originalItems : items, context, false));
        }

        if (record.has("default") && record.get("default").isNull()) {
            record.remove("default");
        }

        return record;
    }

    private static boolean schemaConvertsObjectProperties(ObjectNode schema) {
        JsonNode properties = schema.get("properties");
        JsonNode type = schema.get("type");
        if (properties == null || !properties.isObject()) {
            return false;
        }
        if (type == null) {
            return true;
        }
        if (type.isTextual()) {
            return "object".equals(type.asText());
        }
        if (type.isArray()) {
            for (JsonNode t : type) {
                if (t.isTextual() && "object".equals(t.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    // --- Reference stabilization (stabilizeLocalJsonSchemaReferences upstream) ---

    private static void stabilizeLocalJsonSchemaReferences(JsonNode preparedRoot, Context context) {
        if (preparedRoot == null || !preparedRoot.isObject()) {
            return;
        }
        IdentityHashMap<JsonNode, String> hoistedReferences = new IdentityHashMap<>();
        int nextDefinitionIndex = 0;

        for (ReferenceEntry reference : context.references) {
            String originalReference = reference.originalReference;
            ObjectNode preparedSchema = reference.preparedSchema;
            JsonNode originalTarget =
                    resolveLocalJsonSchemaReference(originalReference, context.originalRoot);
            if (originalTarget == null) {
                continue;
            }

            JsonNode preparedTarget;
            if (originalTarget.isObject()) {
                preparedTarget = context.preparedSchemas.get(originalTarget);
                if (preparedTarget == null) {
                    preparedTarget =
                            ensureStrictSchemaEntry(
                                    originalTarget.deepCopy(), originalTarget, context, false);
                }
            } else {
                preparedTarget = originalTarget;
            }
            JsonNode pointerTarget = resolveLocalJsonSchemaReference(originalReference, preparedRoot);
            if (pointerTarget == preparedTarget) {
                continue;
            }

            String definitionName =
                    originalTarget.isObject() ? hoistedReferences.get(originalTarget) : null;
            if (definitionName == null) {
                JsonNode existingDefinitions = preparedRoot.get("$defs");
                if (existingDefinitions != null && !existingDefinitions.isObject()) {
                    throw new UserError(
                            "Cannot stabilize local JSON schema references because the root `$defs` value is not an object. Use an object-valued `$defs` or disable strict mode.");
                }
                ObjectNode definitions =
                        existingDefinitions != null && existingDefinitions.isObject()
                                ? (ObjectNode) existingDefinitions
                                : null;
                if (definitions == null) {
                    definitions = objectNode();
                    ((ObjectNode) preparedRoot).set("$defs", definitions);
                }
                do {
                    definitionName = "__openai_strict_ref_" + nextDefinitionIndex;
                    nextDefinitionIndex++;
                } while (definitions.has(definitionName));
                definitions.set(definitionName, preparedTarget);
                if (originalTarget.isObject()) {
                    hoistedReferences.put(originalTarget, definitionName);
                }
            }
            preparedSchema.put("$ref", "#/$defs/" + definitionName);
        }
    }

    // --- Nullable wrapping (wrapNullableSchema upstream) -----------------------

    private static JsonNode wrapNullableSchema(
            JsonNode schema, IdentityHashMap<JsonNode, JsonNode> syntheticNullableSchemas) {
        if (schema.isBoolean() && !schema.booleanValue()) {
            ObjectNode nullableSchema = objectNode();
            ArrayNode anyOf = arrayNode();
            anyOf.add(NF.booleanNode(false));
            anyOf.add(objectNode().put("type", "null"));
            nullableSchema.set("anyOf", anyOf);
            syntheticNullableSchemas.put(nullableSchema, schema);
            return nullableSchema;
        }
        if (!schema.isObject()) {
            return schema;
        }
        ObjectNode nullableSchema = objectNode();
        if (schema.has("description") && schema.get("description").isTextual()) {
            nullableSchema.put("description", schema.get("description").asText());
        }
        ArrayNode anyOf = arrayNode();
        anyOf.add(schema);
        anyOf.add(objectNode().put("type", "null"));
        nullableSchema.set("anyOf", anyOf);
        syntheticNullableSchemas.put(nullableSchema, schema);
        return nullableSchema;
    }

    // --- Normalization (normalizeStrictJsonSchemaValue upstream) --------------

    private static JsonNode normalizeStrictJsonSchemaValue(
            JsonNode schema, JsonNode value, Context context) {
        if (value == null || value.isMissingNode()) {
            return MissingNode.getInstance();
        }

        JsonNode currentSchema = schema;
        if (currentSchema != null && currentSchema.isObject()) {
            JsonNode synthetic = context.syntheticNullableSchemas.get(currentSchema);
            if (synthetic != null) {
                if (value.isNull()) {
                    return MissingNode.getInstance();
                }
                currentSchema = synthetic;
            }
        }
        JsonNode resolvedSchema = resolveLocalJsonSchema(currentSchema, context);
        if (resolvedSchema != currentSchema) {
            return normalizeStrictJsonSchemaValue(resolvedSchema, value, context);
        }
        if (value.isNull()) {
            return value;
        }

        if (value.isArray()) {
            JsonNode schemaRecord = currentSchema != null && currentSchema.isObject() ? currentSchema : null;
            JsonNode items = schemaRecord != null ? schemaRecord.get("items") : null;
            if (items != null && items.isArray()) {
                ArrayNode result = arrayNode();
                ArrayNode valueArr = (ArrayNode) value;
                ArrayNode itemsArr = (ArrayNode) items;
                for (int i = 0; i < valueArr.size(); i++) {
                    JsonNode itemSchema =
                            i < itemsArr.size() ? itemsArr.get(i) : MissingNode.getInstance();
                    result.add(normalizeStrictJsonSchemaValue(itemSchema, valueArr.get(i), context));
                }
                return result;
            }
            if (items != null && items.isObject()) {
                ArrayNode result = arrayNode();
                for (JsonNode entry : value) {
                    result.add(normalizeStrictJsonSchemaValue(items, entry, context));
                }
                return result;
            }
            return value;
        }

        if (!value.isObject()
                || currentSchema == null
                || !currentSchema.isObject()
                || !schemaConvertsObjectProperties((ObjectNode) currentSchema)) {
            return value;
        }

        ObjectNode properties =
                currentSchema.has("properties") && currentSchema.get("properties").isObject()
                        ? (ObjectNode) currentSchema.get("properties")
                        : null;
        ObjectNode normalized = shallowCopy((ObjectNode) value);
        if (properties != null) {
            for (Map.Entry<String, JsonNode> field : entries(properties)) {
                String key = field.getKey();
                JsonNode propertySchema = field.getValue();
                JsonNode currentValue = normalized.has(key) ? normalized.get(key) : MissingNode.getInstance();
                JsonNode nextValue = normalizeStrictJsonSchemaValue(propertySchema, currentValue, context);
                if (nextValue.isMissingNode()) {
                    normalized.remove(key);
                } else {
                    normalized.set(key, nextValue);
                }
            }
        }
        return normalized;
    }

    private static JsonNode resolveLocalJsonSchema(JsonNode schema, Context context) {
        JsonNode current = schema;
        Set<String> visitedReferences = new HashSet<>();
        while (current != null
                && current.isObject()
                && current.has("$ref")
                && current.get("$ref").isTextual()) {
            String reference = current.get("$ref").asText();
            if (visitedReferences.contains(reference)) {
                return schema;
            }
            visitedReferences.add(reference);
            JsonNode resolved = JsonPointers.resolve(context.preparedRoot, reference);
            if (resolved == null) {
                return schema;
            }
            current = resolved;
        }
        return current;
    }

    private static JsonNode resolveLocalJsonSchemaReference(String reference, JsonNode rootSchema) {
        return JsonPointers.resolve(rootSchema, reference);
    }

    // --- Nullability (getJsonSchemaNullability upstream) ----------------------

    private static String getKnownJsonSchemaNullability(JsonNode schema, JsonNode rootSchema, int depth) {
        String nullability = getJsonSchemaNullability(schema, rootSchema, new HashSet<>(), depth);
        if ("unknown".equals(nullability)) {
            throw new UserError(
                    "Cannot determine whether an optional JSON Schema property accepts `null`. Make its nullability explicit with a supported schema form, make the property required, or disable strict mode.");
        }
        return nullability;
    }

    private static String getJsonSchemaNullability(
            JsonNode schema, JsonNode rootSchema, Set<String> visitedReferences, int depth) {
        assertSafeJsonSchemaDepth(depth);
        if (schema == null) {
            return "unknown";
        }
        if (schema.isBoolean()) {
            return schema.booleanValue() ? "allows" : "disallows";
        }
        if (!schema.isObject()) {
            return "unknown";
        }
        ObjectNode record = (ObjectNode) schema;

        if (record.has("type")) {
            JsonNode type = record.get("type");
            if (!type.isTextual() && !type.isArray()) {
                return "unknown";
            }
            if (type.isTextual()) {
                if (!"null".equals(type.asText())) {
                    return "disallows";
                }
            } else {
                if (!typeArrayContainsNull((ArrayNode) type)) {
                    return "disallows";
                }
            }
        }

        if (record.has("enum")) {
            JsonNode enumNode = record.get("enum");
            if (!enumNode.isArray()) {
                return "unknown";
            }
            if (!arrayContainsNull((ArrayNode) enumNode)) {
                return "disallows";
            }
        }

        if (record.has("const") && !record.get("const").isNull()) {
            return "disallows";
        }

        if (record.has("$ref")) {
            String referencedNullability =
                    getReferencedJsonSchemaNullability(
                            record.get("$ref"), rootSchema, visitedReferences, depth + 1);
            if (!"allows".equals(referencedNullability)) {
                return referencedNullability;
            }
        }

        if (record.has("anyOf")) {
            JsonNode anyOf = record.get("anyOf");
            if (!anyOf.isArray()) {
                return "unknown";
            }
            boolean anyAllows = false;
            boolean allDisallows = true;
            for (JsonNode branch : anyOf) {
                String entry = getJsonSchemaNullability(branch, rootSchema, visitedReferences, depth + 1);
                if ("allows".equals(entry)) {
                    anyAllows = true;
                } else if (!"disallows".equals(entry)) {
                    allDisallows = false;
                }
            }
            if (anyAllows) {
                return "allows";
            }
            return allDisallows ? "disallows" : "unknown";
        }

        // Strict conversion infers an object type for nested schemas that declare properties.
        if (!record.has("type") && record.has("properties") && record.get("properties").isObject()) {
            return "disallows";
        }

        return "allows";
    }

    private static String getReferencedJsonSchemaNullability(
            JsonNode reference, JsonNode rootSchema, Set<String> visitedReferences, int depth) {
        if (!reference.isTextual() || visitedReferences.contains(reference.asText())) {
            return "unknown";
        }
        JsonNode resolved = JsonPointers.resolve(rootSchema, reference.asText());
        if (resolved == null) {
            return "unknown";
        }
        Set<String> next = new HashSet<>(visitedReferences);
        next.add(reference.asText());
        return getJsonSchemaNullability(resolved, rootSchema, next, depth);
    }

    // --- anyOf branch synthetic-null-stripping check --------------------------

    private static boolean jsonSchemaRequiresSyntheticNullStripping(
            JsonNode schema, JsonNode rootSchema, TraversalState state, int depth) {
        if (schema == null || !schema.isObject() || !enterJsonSchemaTraversal(schema, state, depth)) {
            return false;
        }
        try {
            if (schema.has("$ref") && schema.get("$ref").isTextual()) {
                JsonNode resolved = JsonPointers.resolve(rootSchema, schema.get("$ref").asText());
                return jsonSchemaRequiresSyntheticNullStripping(resolved, rootSchema, state, depth + 1);
            }
            if (schema.has("anyOf") && schema.get("anyOf").isArray()) {
                for (JsonNode branch : schema.get("anyOf")) {
                    if (jsonSchemaRequiresSyntheticNullStripping(branch, rootSchema, state, depth + 1)) {
                        return true;
                    }
                }
                return false;
            }

            ObjectNode record = (ObjectNode) schema;
            ObjectNode properties =
                    schemaConvertsObjectProperties(record) && record.has("properties")
                            ? (ObjectNode) record.get("properties")
                            : null;
            Set<String> required = requiredSet(record);
            if (properties != null) {
                for (Map.Entry<String, JsonNode> field : entries(properties)) {
                    String key = field.getKey();
                    JsonNode propertySchema = field.getValue();
                    if ((!required.contains(key)
                                    && "disallows".equals(
                                            getKnownJsonSchemaNullability(
                                                    propertySchema, rootSchema, depth + 1)))
                            || jsonSchemaRequiresSyntheticNullStripping(
                                    propertySchema, rootSchema, state, depth + 1)) {
                        return true;
                    }
                }
            }

            JsonNode items = record.get("items");
            if (items != null && items.isArray()) {
                for (JsonNode item : items) {
                    if (jsonSchemaRequiresSyntheticNullStripping(item, rootSchema, state, depth + 1)) {
                        return true;
                    }
                }
                return false;
            }
            return jsonSchemaRequiresSyntheticNullStripping(items, rootSchema, state, depth + 1);
        } finally {
            leaveJsonSchemaTraversal(schema, state);
        }
    }

    // --- Validation -----------------------------------------------------------

    private static void validateOpenAIStrictProviderSchema(
            JsonNode schema, JsonNode rootSchema, TraversalState state, int depth) {
        if (schema.isBoolean()) {
            assertSafeJsonSchemaDepth(depth);
            return;
        }
        if (!schema.isObject()) {
            throw new UserError(
                    "Cannot convert a JSON schema containing a non-boolean, non-object schema node to strict mode. Replace the invalid node with a JSON schema object or boolean, or disable strict mode.");
        }
        if (!enterJsonSchemaTraversal(schema, state, depth)) {
            return;
        }

        if (schema != rootSchema && schema.has("$id")) {
            throw new UserError(
                    "Cannot convert a JSON schema with a nested `$id` resource to strict mode because local references are resolved only within the root resource. Remove the nested `$id` or disable strict mode.");
        }

        for (String keyword : UNSUPPORTED_KEYWORDS) {
            if (schema.has(keyword)) {
                throw new UserError(
                        "Cannot convert a JSON schema using unsupported keyword `" + keyword
                                + "` to strict mode. Remove the keyword or disable strict mode.");
            }
        }

        if (schema.has("$ref")) {
            JsonNode refNode = schema.get("$ref");
            if (!refNode.isTextual()) {
                throw new UserError("Cannot convert a JSON schema with a non-string `$ref` to strict mode.");
            }
            JsonNode resolved = JsonPointers.resolve(rootSchema, refNode.asText());
            if (resolved == null) {
                throw new UserError(
                        "Cannot convert unresolved or external JSON schema reference `" + refNode.asText()
                                + "` to strict mode. Use a local reference or disable strict mode.");
            }
            validateOpenAIStrictProviderSchema(resolved, rootSchema, state, depth + 1);
        }

        if (schema.has("anyOf")) {
            JsonNode anyOf = schema.get("anyOf");
            if (!anyOf.isArray() || anyOf.size() == 0) {
                throw new UserError("Cannot convert a JSON schema with an invalid `anyOf` to strict mode.");
            }
            for (JsonNode branch : anyOf) {
                validateOpenAIStrictProviderSchema(branch, rootSchema, state, depth + 1);
            }
        }

        JsonNode properties =
                schema.has("properties") && schema.get("properties").isObject()
                        ? schema.get("properties")
                        : null;
        if (properties != null) {
            for (JsonNode propertySchema : properties) {
                validateOpenAIStrictProviderSchema(propertySchema, rootSchema, state, depth + 1);
            }
        }

        JsonNode items = schema.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                validateOpenAIStrictProviderSchema(item, rootSchema, state, depth + 1);
            }
        } else if (items != null) {
            validateOpenAIStrictProviderSchema(items, rootSchema, state, depth + 1);
        }

        if (schema.has("additionalProperties")) {
            validateOpenAIStrictProviderSchema(schema.get("additionalProperties"), rootSchema, state, depth + 1);
        }

        for (String key : new String[] {"$defs", "definitions"}) {
            JsonNode definitions = schema.get(key);
            if (definitions == null || !definitions.isObject()) {
                continue;
            }
            for (JsonNode definition : definitions) {
                validateOpenAIStrictProviderSchema(definition, rootSchema, state, depth + 1);
            }
        }

        leaveJsonSchemaTraversal(schema, state);
    }

    private static void validateOpenAIStrictJsonSchema(
            JsonNode schema,
            JsonNode rootSchema,
            TraversalState state,
            boolean requireUnambiguousNormalization,
            boolean rejectOpenObjects,
            int depth) {
        if (schema.isBoolean()) {
            assertSafeJsonSchemaDepth(depth);
            return;
        }
        if (!schema.isObject() || !enterJsonSchemaTraversal(schema, state, depth)) {
            return;
        }

        if (schema.has("$ref")) {
            JsonNode refNode = schema.get("$ref");
            if (!refNode.isTextual()) {
                throw new UserError("Cannot convert a JSON schema with a non-string `$ref` to strict mode.");
            }
            String unsupportedSibling = findUnsupportedSibling((ObjectNode) schema, REFERENCE_METADATA_KEYWORDS);
            if (unsupportedSibling != null) {
                throw new UserError(
                        "Cannot convert a JSON schema combining `$ref` with sibling keyword `"
                                + unsupportedSibling
                                + "` to strict mode. Move the constraint into the referenced schema or disable strict mode.");
            }
            JsonNode resolved = JsonPointers.resolve(rootSchema, refNode.asText());
            if (resolved == null) {
                throw new UserError(
                        "Cannot convert unresolved or external JSON schema reference `" + refNode.asText()
                                + "` to strict mode. Use a local reference or disable strict mode.");
            }
            validateOpenAIStrictJsonSchema(
                    resolved, rootSchema, state, requireUnambiguousNormalization, rejectOpenObjects, depth + 1);
        }

        if (schema.has("anyOf")) {
            JsonNode anyOf = schema.get("anyOf");
            if (!anyOf.isArray() || anyOf.size() == 0) {
                throw new UserError("Cannot convert a JSON schema with an invalid `anyOf` to strict mode.");
            }
            String unsupportedSibling = findUnsupportedSibling((ObjectNode) schema, ANY_OF_METADATA_KEYWORDS);
            if (unsupportedSibling != null) {
                throw new UserError(
                        "Cannot convert a JSON schema combining `anyOf` with sibling keyword `"
                                + unsupportedSibling
                                + "` to strict mode. Move the constraint into each branch or disable strict mode.");
            }
            for (JsonNode branch : anyOf) {
                validateOpenAIStrictJsonSchema(
                        branch, rootSchema, state, requireUnambiguousNormalization, rejectOpenObjects, depth + 1);
            }
            if (requireUnambiguousNormalization) {
                for (JsonNode branch : anyOf) {
                    if (jsonSchemaRequiresSyntheticNullStripping(branch, rootSchema, new TraversalState(), depth + 1)) {
                        throw new UserError(
                                "Cannot convert an `anyOf` branch containing optional object properties to strict mode because plain JSON Schema tools do not select a branch during input normalization. Use a Zod schema, make the branch properties required, or disable strict mode.");
                    }
                }
            }
        }

        JsonNode properties =
                schema.has("properties") && schema.get("properties").isObject()
                        ? schema.get("properties")
                        : null;
        boolean hasObjectType = isObjectType(schema);
        boolean hasDeclaredProperties = properties != null && properties.size() > 0;
        if (rejectOpenObjects
                && hasObjectType
                && !isAdditionalPropertiesFalse(schema)
                && (!hasDeclaredProperties || schema.has("additionalProperties"))) {
            throw new UserError(
                    "Cannot convert an open JSON schema object to strict mode without changing its accepted values. Set `additionalProperties: false`, declare at least one property, or disable strict mode.");
        }
        if (schemaConvertsObjectProperties((ObjectNode) schema) && properties != null) {
            Set<String> required = requiredSet((ObjectNode) schema);
            for (Map.Entry<String, JsonNode> field : entries((ObjectNode) properties)) {
                String key = field.getKey();
                JsonNode propertySchema = field.getValue();
                validateOpenAIStrictJsonSchema(
                        propertySchema,
                        rootSchema,
                        state,
                        requireUnambiguousNormalization,
                        rejectOpenObjects,
                        depth + 1);
                if (!required.contains(key)) {
                    getKnownJsonSchemaNullability(propertySchema, rootSchema, depth + 1);
                }
            }
        }

        JsonNode items = schema.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode item : items) {
                validateOpenAIStrictJsonSchema(
                        item, rootSchema, state, requireUnambiguousNormalization, rejectOpenObjects, depth + 1);
            }
        } else if (items != null) {
            validateOpenAIStrictJsonSchema(
                    items, rootSchema, state, requireUnambiguousNormalization, rejectOpenObjects, depth + 1);
        }

        for (String key : new String[] {"$defs", "definitions"}) {
            JsonNode definitions = schema.get(key);
            if (definitions == null || !definitions.isObject()) {
                continue;
            }
            for (JsonNode definition : definitions) {
                validateOpenAIStrictJsonSchema(
                        definition,
                        rootSchema,
                        state,
                        requireUnambiguousNormalization,
                        rejectOpenObjects,
                        depth + 1);
            }
        }

        leaveJsonSchemaTraversal(schema, state);
    }

    // --- Small helpers ---------------------------------------------------------

    private static boolean isAdditionalPropertiesFalse(JsonNode schema) {
        return schema.has("additionalProperties")
                && schema.get("additionalProperties").isBoolean()
                && !schema.get("additionalProperties").booleanValue();
    }

    private static boolean isObjectType(JsonNode schema) {
        JsonNode type = schema.get("type");
        if (type != null && type.isTextual()) {
            return "object".equals(type.asText());
        }
        if (type != null && type.isArray()) {
            for (JsonNode t : type) {
                if (t.isTextual() && "object".equals(t.asText())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String findUnsupportedSibling(ObjectNode schema, Set<String> allowedKeywords) {
        Iterator<String> names = schema.fieldNames();
        while (names.hasNext()) {
            String key = names.next();
            if (!allowedKeywords.contains(key)) {
                return key;
            }
        }
        return null;
    }

    private static Set<String> requiredSet(ObjectNode schema) {
        Set<String> required = new HashSet<>();
        JsonNode req = schema.get("required");
        if (req != null && req.isArray()) {
            for (JsonNode r : req) {
                required.add(r.asText());
            }
        }
        return required;
    }

    private static boolean arrayContainsNull(ArrayNode arr) {
        for (JsonNode n : arr) {
            if (n.isNull()) {
                return true;
            }
        }
        return false;
    }

    private static boolean typeArrayContainsNull(ArrayNode arr) {
        for (JsonNode n : arr) {
            if (n.isTextual() && "null".equals(n.asText())) {
                return true;
            }
        }
        return false;
    }

    private static ObjectNode shallowCopy(ObjectNode source) {
        ObjectNode copy = objectNode();
        source.fields().forEachRemaining(e -> copy.set(e.getKey(), e.getValue()));
        return copy;
    }

    private static List<Map.Entry<String, JsonNode>> entries(ObjectNode node) {
        List<Map.Entry<String, JsonNode>> entries = new ArrayList<>();
        node.fields().forEachRemaining(entries::add);
        return entries;
    }

    private static ObjectNode objectNode() {
        return NF.objectNode();
    }

    private static ArrayNode arrayNode() {
        return NF.arrayNode();
    }
}
