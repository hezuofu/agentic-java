package io.agenticbox.json;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Port of {@code packages/agentic/test/utils/strictToolSchema.test.ts}. */
class StrictToolSchemaTest {

    private final ObjectMapper json = new ObjectMapper();

    // --- Builders --------------------------------------------------------------

    private ObjectNode object() {
        return json.createObjectNode();
    }

    private ArrayNode array() {
        return json.createArrayNode();
    }

    private JsonNode node(String source) throws Exception {
        return json.readTree(source);
    }

    private ObjectNode createNestedObjectSchema(int depth) {
        ObjectNode root = object();
        root.put("type", "object");
        root.set("properties", object());
        root.set("required", array());
        ObjectNode current = root;
        for (int i = 0; i < depth; i++) {
            ObjectNode child = object();
            child.put("type", "object");
            child.set("properties", object());
            child.set("required", array());
            ((ObjectNode) current.get("properties")).set("child", child);
            current = child;
        }
        return root;
    }

    private ObjectNode createChainedReferenceSchema(int depth) {
        ObjectNode definitions = object();
        for (int i = 0; i < depth; i++) {
            ObjectNode ref = object();
            ref.put("$ref", "#/$defs/level" + (i + 1));
            definitions.set("level" + i, ref);
        }
        ObjectNode terminal = object();
        terminal.put("type", "string");
        definitions.set("level" + depth, terminal);

        ObjectNode root = object();
        root.put("type", "object");
        ObjectNode properties = object();
        ObjectNode value = object();
        value.put("$ref", "#/$defs/level0");
        properties.set("value", value);
        root.set("properties", properties);
        ArrayNode required = array();
        required.add("value");
        root.set("required", required);
        root.set("$defs", definitions);
        return root;
    }

    private ObjectNode createSegmentedReferenceSchema(int segmentCount, int segmentLength, boolean includeOptionalProperty) {
        ObjectNode definitions = object();
        ObjectNode terminal = object();
        terminal.put("type", "string");
        definitions.set("terminal", terminal);
        ObjectNode properties = object();
        ArrayNode required = array();
        String previousReference = "#/$defs/terminal";

        for (int segment = 0; segment < segmentCount; segment++) {
            for (int index = 0; index < segmentLength; index++) {
                String name = "segment" + segment + "_" + index;
                String nextReference =
                        index + 1 < segmentLength
                                ? "#/$defs/segment" + segment + "_" + (index + 1)
                                : previousReference;
                ObjectNode ref = object();
                ref.put("$ref", nextReference);
                definitions.set(name, ref);
            }
            previousReference = "#/$defs/segment" + segment + "_0";
            ObjectNode checkpoint = object();
            checkpoint.put("$ref", previousReference);
            properties.set("checkpoint" + segment, checkpoint);
            required.add("checkpoint" + segment);
        }

        if (includeOptionalProperty) {
            ObjectNode optional = object();
            optional.put("$ref", previousReference);
            properties.set("optional", optional);
        }

        ObjectNode root = object();
        root.put("type", "object");
        root.set("properties", properties);
        root.set("required", required);
        root.set("$defs", definitions);
        return root;
    }

    private ObjectNode createRecursiveDefinitionSchema() {
        try {
            return (ObjectNode) node(
                    "{\"type\":\"object\","
                            + "\"properties\":{\"root\":{\"$ref\":\"#/$defs/node\"}},"
                            + "\"required\":[\"root\"],"
                            + "\"additionalProperties\":false,"
                            + "\"$defs\":{\"node\":{\"type\":\"object\","
                            + "\"properties\":{\"value\":{\"type\":\"string\"},\"children\":{\"type\":\"array\",\"items\":{\"$ref\":\"#/$defs/node\"}}},"
                            + "\"required\":[\"value\",\"children\"],"
                            + "\"additionalProperties\":false}}}");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode createWideRecursiveDefinitionSchema(int definitionCount) {
        ObjectNode definitions = object();
        for (int i = 0; i < definitionCount; i++) {
            ObjectNode ref = object();
            ref.put("$ref", "#");
            definitions.set("node" + i, ref);
        }
        ObjectNode root = object();
        root.put("type", "object");
        root.set("properties", object());
        root.set("required", array());
        root.put("additionalProperties", false);
        root.set("$defs", definitions);
        return root;
    }

    private ObjectNode createCyclicReferenceSchema(int length) {
        ObjectNode definitions = object();
        for (int i = 0; i < length; i++) {
            ObjectNode ref = object();
            ref.put("$ref", "#/$defs/node" + ((i + 1) % length));
            definitions.set("node" + i, ref);
        }
        ObjectNode root = object();
        root.put("type", "object");
        ObjectNode properties = object();
        ObjectNode value = object();
        value.put("$ref", "#/$defs/node0");
        properties.set("value", value);
        root.set("properties", properties);
        ArrayNode required = array();
        required.add("value");
        root.set("required", required);
        root.set("$defs", definitions);
        return root;
    }

    private ObjectNode createHybridRecursiveReferenceSchema() {
        try {
            return (ObjectNode) node(
                    "{\"type\":\"object\","
                            + "\"properties\":{\"alternate\":{\"$ref\":\"#/$defs/b0\"},\"checkpoint\":{\"$ref\":\"#/$defs/recursive\"}},"
                            + "\"required\":[\"checkpoint\",\"alternate\"],"
                            + "\"additionalProperties\":false,"
                            + "\"$defs\":{\"terminal\":{\"type\":\"string\"}}}");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private ObjectNode createHybridWithTailsAndChains() throws Exception {
        // Rebuild the hybrid schema with its tail/a/b definitions in Java.
        ObjectNode definitions = object();
        ObjectNode terminal = object();
        terminal.put("type", "string");
        definitions.set("terminal", terminal);
        for (int i = 0; i < 20; i++) {
            ObjectNode ref = object();
            ref.put("$ref", i < 19 ? "#/$defs/tail" + (i + 1) : "#/$defs/terminal");
            definitions.set("tail" + i, ref);
        }
        for (String prefix : new String[] {"a", "b"}) {
            for (int i = 0; i < 80; i++) {
                ObjectNode ref = object();
                ref.put("$ref", i < 79 ? "#/$defs/" + prefix + (i + 1) : "#/$defs/shared");
                definitions.set(prefix + i, ref);
            }
        }
        ObjectNode shared = object();
        shared.put("$ref", "#/$defs/recursive");
        definitions.set("shared", shared);
        ObjectNode recursive = object();
        ArrayNode anyOf = array();
        ObjectNode a0 = object();
        a0.put("$ref", "#/$defs/a0");
        ObjectNode tail0 = object();
        tail0.put("$ref", "#/$defs/tail0");
        anyOf.add(a0);
        anyOf.add(tail0);
        recursive.set("anyOf", anyOf);
        definitions.set("recursive", recursive);

        ObjectNode root = object();
        root.put("type", "object");
        ObjectNode properties = object();
        ObjectNode alternate = object();
        alternate.put("$ref", "#/$defs/b0");
        ObjectNode checkpoint = object();
        checkpoint.put("$ref", "#/$defs/recursive");
        properties.set("alternate", alternate);
        properties.set("checkpoint", checkpoint);
        root.set("properties", properties);
        ArrayNode required = array();
        required.add("checkpoint");
        required.add("alternate");
        root.set("required", required);
        root.put("additionalProperties", false);
        root.set("$defs", definitions);
        return root;
    }

    private UserError captureError(ThrowingRunnable runnable) {
        try {
            runnable.run();
            return null;
        } catch (Exception error) {
            if (error instanceof UserError) {
                return (UserError) error;
            }
            throw new RuntimeException("Unexpected non-UserError thrown", error);
        }
    }

    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final String SCHEMA_DEPTH_ERROR =
            "JSON schema is too deeply nested to process safely. Simplify or flatten the schema, or disable strict mode.";

    private void expectSchemaDepthError(UserError error) {
        assertTrue(error instanceof JsonSchemaDepthException, "expected JsonSchemaDepthException but got " + error);
        assertEquals(SCHEMA_DEPTH_ERROR, error.getMessage());
    }

    // --- Depth tests -----------------------------------------------------------

    @Test
    void rejectsSchemasThatExceedTheSafeContainerDepth() throws Exception {
        ObjectNode input = createNestedObjectSchema(1000);
        JsonNode original = input.deepCopy();

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(input));

        expectSchemaDepthError(error);
        assertEquals(original, input);
    }

    @Test
    void rejectsSchemasThatExceedTheSafeLocalReferenceDepth() throws Exception {
        ObjectNode input = createChainedReferenceSchema(1000);
        JsonNode original = input.deepCopy();

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(input));

        expectSchemaDepthError(error);
        assertEquals(original, input);
    }

    @Test
    void rejectsSharedReferenceSuffixesReachedBeyondTheSafeDepth() throws Exception {
        ObjectNode input = createSegmentedReferenceSchema(100, 60, true);
        JsonNode original = input.deepCopy();

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(input));

        expectSchemaDepthError(error);
        assertEquals(original, input);
    }

    @Test
    void rejectsRequiredOnlySharedReferenceSuffixesReachedBeyondTheSafeDepth() throws Exception {
        ObjectNode input = createSegmentedReferenceSchema(2, 60, false);
        JsonNode original = input.deepCopy();

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(input));

        expectSchemaDepthError(error);
        assertEquals(original, input);
    }

    @Test
    void enforcesTheSafeLocalReferenceDepthBoundary() throws Exception {
        assertDoesNotThrow(() -> StrictToolSchema.toOpenAIStrictToolSchema(createChainedReferenceSchema(97)));

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(createChainedReferenceSchema(98)));
        expectSchemaDepthError(error);
    }

    @Test
    void preservesDirectRootRecursionAtTheSafeDepthBoundary() throws Exception {
        ObjectNode accepted = createChainedReferenceSchema(97);
        ObjectNode level97 = object();
        level97.put("$ref", "#");
        ((ObjectNode) accepted.get("$defs")).set("level97", level97);
        assertDoesNotThrow(() -> StrictToolSchema.toOpenAIStrictToolSchema(accepted));

        ObjectNode rejected = createChainedReferenceSchema(98);
        ObjectNode level98 = object();
        level98.put("$ref", "#");
        ((ObjectNode) rejected.get("$defs")).set("level98", level98);
        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(rejected));
        expectSchemaDepthError(error);
    }

    @Test
    void preservesRecursiveLocalDefinitionsWithoutMutatingTheInput() throws Exception {
        ObjectNode input = createRecursiveDefinitionSchema();
        JsonNode original = input.deepCopy();

        JsonNode result = StrictToolSchema.toOpenAIStrictToolSchema(input);

        assertEquals(node("{\"$ref\":\"#/$defs/node\"}"), result.path("properties").path("root"));
        assertEquals(node("{\"$ref\":\"#/$defs/node\"}"), result.path("$defs").path("node").path("properties").path("children").path("items"));
        assertEquals(original, input);
    }

    @Test
    void preservesWideShallowRecursiveDefinitionsWithoutMutatingTheInput() throws Exception {
        ObjectNode input = createWideRecursiveDefinitionSchema(100);
        JsonNode original = input.deepCopy();

        JsonNode result = StrictToolSchema.toOpenAIStrictToolSchema(input);

        assertEquals(node("{\"$ref\":\"#\"}"), result.path("$defs").path("node0"));
        assertEquals(node("{\"$ref\":\"#\"}"), result.path("$defs").path("node99"));
        assertEquals(original, input);
    }

    @Test
    void enforcesTheSafeDepthBoundaryForRecursiveComponents() throws Exception {
        assertDoesNotThrow(() -> StrictToolSchema.toOpenAIStrictToolSchema(createCyclicReferenceSchema(98)));

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(createCyclicReferenceSchema(99)));
        expectSchemaDepthError(error);
    }

    @Test
    void rejectsOverDepthPathsLeavingRecursiveComponents() throws Exception {
        ObjectNode input = createHybridWithTailsAndChains();

        UserError error = captureError(() -> StrictToolSchema.toOpenAIStrictToolSchema(input));

        expectSchemaDepthError(error);
    }

    @Test
    void continuesToConvertReasonablyNestedSchemasWithoutMutation() throws Exception {
        ObjectNode input = createNestedObjectSchema(10);
        JsonNode original = input.deepCopy();

        JsonNode result = StrictToolSchema.toOpenAIStrictToolSchema(input);

        assertEquals(false, result.path("additionalProperties").asBoolean());
        assertFalse(input.has("additionalProperties"));
        assertFalse(input.path("properties").path("child").has("additionalProperties"));
        assertEquals(original, input);
    }

    // --- Conversion ------------------------------------------------------------

    @Test
    void convertsNestedJsonSchemasIntoOpenAiStrictCompatibleSchemas() throws Exception {
        ObjectNode input = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"requiredName\":{\"type\":\"string\",\"default\":null},"
                        + "\"optionalCount\":{\"type\":\"number\",\"description\":\"Optional count\"},"
                        + "\"alreadyNullable\":{\"type\":[\"string\",\"null\"]},"
                        + "\"tuple\":{\"type\":\"array\",\"items\":[{\"type\":\"object\",\"properties\":{\"nestedOptional\":{\"type\":\"string\"}},\"required\":[]}]},"
                        + "\"union\":{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}},\"required\":[\"value\"]}]},"
                        + "\"referenced\":{\"$ref\":\"#/$defs/reference\"}"
                        + "},"
                        + "\"additionalProperties\":true,"
                        + "\"required\":[\"requiredName\"],"
                        + "\"$defs\":{\"reference\":{\"type\":\"object\",\"properties\":{\"optionalRef\":{\"type\":\"boolean\"}},\"required\":[]}},"
                        + "\"definitions\":{\"legacy\":{\"type\":\"object\",\"properties\":{\"optionalLegacy\":{\"type\":\"integer\"}},\"required\":[]}}}");

        JsonNode result = StrictToolSchema.toOpenAIStrictToolSchema(input);

        JsonNode expected = node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"requiredName\":{\"type\":\"string\"},"
                        + "\"optionalCount\":{\"description\":\"Optional count\",\"anyOf\":[{\"type\":\"number\",\"description\":\"Optional count\"},{\"type\":\"null\"}]},"
                        + "\"alreadyNullable\":{\"type\":[\"string\",\"null\"]},"
                        + "\"tuple\":{\"anyOf\":[{\"type\":\"array\",\"items\":[{\"type\":\"object\",\"properties\":{\"nestedOptional\":{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]}},\"required\":[\"nestedOptional\"],\"additionalProperties\":false}]},{\"type\":\"null\"}]},"
                        + "\"union\":{\"anyOf\":[{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}},\"required\":[\"value\"],\"additionalProperties\":false}]},{\"type\":\"null\"}]},"
                        + "\"referenced\":{\"anyOf\":[{\"$ref\":\"#/$defs/reference\"},{\"type\":\"null\"}]}"
                        + "},"
                        + "\"required\":[\"requiredName\",\"optionalCount\",\"alreadyNullable\",\"tuple\",\"union\",\"referenced\"],"
                        + "\"additionalProperties\":false,"
                        + "\"$defs\":{\"reference\":{\"type\":\"object\",\"properties\":{\"optionalRef\":{\"anyOf\":[{\"type\":\"boolean\"},{\"type\":\"null\"}]}},\"required\":[\"optionalRef\"],\"additionalProperties\":false}},"
                        + "\"definitions\":{\"legacy\":{\"type\":\"object\",\"properties\":{\"optionalLegacy\":{\"anyOf\":[{\"type\":\"integer\"},{\"type\":\"null\"}]}},\"required\":[\"optionalLegacy\"],\"additionalProperties\":false}}}");
        assertEquals(expected, result);
    }

    @Test
    void infersClosedTypelessNestedObjectsWithoutMutatingTheInput() throws Exception {
        ObjectNode input = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"nested\":{\"properties\":{\"value\":{\"type\":\"string\",\"description\":\"Nested value\"}},\"required\":[],\"additionalProperties\":false},"
                        + "\"union\":{\"anyOf\":[{\"properties\":{\"count\":{\"type\":\"number\"}},\"required\":[\"count\"],\"additionalProperties\":false}]}"
                        + "},"
                        + "\"required\":[\"nested\",\"union\"],"
                        + "\"additionalProperties\":false}");
        JsonNode original = input.deepCopy();

        JsonNode result = StrictToolSchema.toOpenAIStrictToolSchema(input);

        JsonNode expected = node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"nested\":{\"type\":\"object\",\"properties\":{\"value\":{\"description\":\"Nested value\",\"anyOf\":[{\"type\":\"string\",\"description\":\"Nested value\"},{\"type\":\"null\"}]}},\"required\":[\"value\"],\"additionalProperties\":false},"
                        + "\"union\":{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"count\":{\"type\":\"number\"}},\"required\":[\"count\"],\"additionalProperties\":false}]}"
                        + "},"
                        + "\"required\":[\"nested\",\"union\"],"
                        + "\"additionalProperties\":false}");
        assertEquals(expected, result);
        assertFalse(input.path("properties").path("nested").has("type"));
        assertEquals(0, input.path("properties").path("nested").path("required").size());
        assertEquals(original, input);
    }

    @Test
    void preservesOptionalityForInferredClosedObjects() throws Exception {
        ObjectNode input = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"nested\":{\"properties\":{\"value\":{\"type\":\"string\"}},\"required\":[],\"additionalProperties\":false}},"
                        + "\"required\":[],"
                        + "\"additionalProperties\":false}");

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(input);

        JsonNode expected = node(
                "{\"anyOf\":[{\"type\":\"object\",\"properties\":{\"value\":{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]}},\"required\":[\"value\"],\"additionalProperties\":false},{\"type\":\"null\"}]}");
        assertEquals(expected, prepared.schema().path("properties").path("nested"));
        assertEquals(node("{}"), prepared.normalizeInput(node("{\"nested\":null}")));
    }

    @Test
    void rejectsTypelessOpenObjectSchemasInsteadOfNarrowingThem() throws Exception {
        ObjectNode input = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"open\":{\"properties\":{\"value\":{\"type\":\"string\"}}}},"
                        + "\"required\":[\"open\"],"
                        + "\"additionalProperties\":false}");

        UserError error = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(input));
        assertTrue(error.getMessage().contains("Cannot convert a typeless open JSON schema to strict mode."));
    }

    // --- Normalization ---------------------------------------------------------

    @Test
    void stripsStrictNullsFromOptionalJsonSchemaObjectAndArrayFields() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"required\":{\"type\":\"string\"},"
                        + "\"optional\":{\"type\":\"number\"},"
                        + "\"nullableOptional\":{\"anyOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]},"
                        + "\"tuple\":{\"type\":\"array\",\"items\":[{\"type\":\"string\"},{\"type\":\"number\"}]},"
                        + "\"list\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"optionalChild\":{\"type\":\"boolean\"}},\"required\":[]}},"
                        + "\"nullableObject\":{\"type\":[\"object\",\"null\"],\"properties\":{\"optionalChild\":{\"type\":\"boolean\"}},\"required\":[]}"
                        + "},"
                        + "\"required\":[\"required\",\"tuple\",\"list\",\"nullableObject\"]}");

        JsonNode value = node(
                "{\"required\":\"ok\",\"optional\":null,\"nullableOptional\":null,\"tuple\":[\"x\",null],\"list\":[{\"optionalChild\":null}],\"nullableObject\":{\"optionalChild\":null}}");
        JsonNode expected = node(
                "{\"required\":\"ok\",\"nullableOptional\":null,\"tuple\":[\"x\",null],\"list\":[{}],\"nullableObject\":{}}");

        assertEquals(expected, StrictToolSchema.stripStrictNullsForJsonSchema(schema, value));
    }

    @Test
    void stripsStrictNullsThroughDefinitionsAndDefsReferences() throws Exception {
        for (String defsKey : new String[] {"$defs", "definitions"}) {
            String ref = "$defs".equals(defsKey) ? "#/$defs/payload" : "#/definitions/payload";
            ObjectNode schema = (ObjectNode) node(
                    "{\"type\":\"object\","
                            + "\"properties\":{\"payload\":{\"$ref\":\"" + ref + "\"}},"
                            + "\"required\":[\"payload\"],"
                            + "\"" + defsKey + "\":{\"payload\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}}}");

            assertEquals(node("{\"payload\":{}}"),
                    StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"payload\":{\"note\":null}}")));
        }
    }

    @Test
    void decodesUriAndJsonPointerReferenceTokens() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"payload\":{\"$ref\":\"#/$defs/path%20with~1slash~0tilde\"}},"
                        + "\"required\":[\"payload\"],"
                        + "\"$defs\":{\"path with/slash~tilde\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}}}");

        assertEquals(node("{\"payload\":{}}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"payload\":{\"note\":null}}")));
    }

    @Test
    void decodesUriFragmentsBeforeSplittingJsonPointerTokens() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"payload\":{\"$ref\":\"#%2F$defs%2Fgroup%2F$defs%2Fpayload\"}},"
                        + "\"required\":[\"payload\"],"
                        + "\"$defs\":{"
                        + "\"group\":{\"$defs\":{\"payload\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}}},"
                        + "\"group/$defs/payload\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":[\"string\",\"null\"]}},\"required\":[]}}}");

        assertEquals(node("{\"payload\":{}}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"payload\":{\"note\":null}}")));
    }

    @Test
    void resolvesReferencesAgainstOriginalSchemaPointerPaths() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"alias\":{\"$ref\":\"#/$defs/payload/properties/optionalContainer/properties/target\"}},"
                        + "\"required\":[\"alias\"],"
                        + "\"$defs\":{\"payload\":{\"type\":\"object\","
                        + "\"properties\":{\"optionalContainer\":{\"type\":\"object\","
                        + "\"properties\":{\"target\":{\"type\":\"object\",\"properties\":{\"child\":{\"type\":\"string\"}},\"required\":[]}},"
                        + "\"required\":[]}},"
                        + "\"required\":[]}}}");

        assertEquals(node("{\"alias\":{}}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"alias\":{\"child\":null}}")));
    }

    @Test
    void stabilizesReferencesToSchemasOutsideTheOrdinaryConversionWalk() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"payload\":{\"$ref\":\"#/$defs/scalar/properties/target\"}},"
                        + "\"required\":[\"payload\"],"
                        + "\"$defs\":{\"scalar\":{\"type\":\"string\","
                        + "\"properties\":{\"target\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}}}}}}");

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(schema);
        String reference = prepared.schema().path("properties").path("payload").path("$ref").asText();

        assertTrue(reference.startsWith("#/$defs/__openai_strict_ref_"), "unexpected ref " + reference);
        assertEquals(node("{\"payload\":{}}"),
                prepared.normalizeInput(node("{\"payload\":{\"note\":null}}")));
    }

    @Test
    void stabilizesReferencesToSchemasReplacedDuringStrictConversion() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"payload\":{\"$ref\":\"#/$defs/container/additionalProperties\"}},"
                        + "\"required\":[\"payload\"],"
                        + "\"$defs\":{\"container\":{\"type\":\"object\","
                        + "\"properties\":{},\"required\":[],"
                        + "\"additionalProperties\":{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}}}}");

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(schema);

        assertTrue(prepared.schema().path("properties").path("payload").path("$ref").asText()
                        .startsWith("#/$defs/__openai_strict_ref_"));
        assertEquals(node("{\"payload\":{}}"),
                prepared.normalizeInput(node("{\"payload\":{\"note\":null}}")));
    }

    @Test
    void rejectsReferencesCreatedOnlyByStrictConversion() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"alias\":{\"$ref\":\"#/$defs/payload/properties/note/anyOf/0\"}},"
                        + "\"required\":[\"alias\"],"
                        + "\"$defs\":{\"payload\":{\"type\":\"object\","
                        + "\"properties\":{\"note\":{\"type\":\"object\",\"properties\":{\"child\":{\"type\":\"string\"}},\"required\":[]}},"
                        + "\"required\":[]}}}");

        UserError error = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(schema));
        assertTrue(error.getMessage().contains("Cannot convert unresolved or external JSON schema reference"));
    }

    @Test
    void preservesCanonicalPreparedNodesForReusedSchemaObjects() throws Exception {
        ObjectNode shared = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}");
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"requiredAlias\":{\"$ref\":\"#/$defs/a/properties/note\"},"
                        + "\"optionalAlias\":{\"$ref\":\"#/$defs/a/properties/note\"},"
                        + "\"a\":{\"$ref\":\"#/$defs/a\"},"
                        + "\"b\":{\"$ref\":\"#/$defs/b\"}"
                        + "},"
                        + "\"required\":[\"requiredAlias\",\"a\",\"b\"],"
                        + "\"$defs\":{\"a\":null,\"b\":null}}");
        ((ObjectNode) schema.get("$defs")).set("a", shared);
        ((ObjectNode) schema.get("$defs")).set("b", shared);

        JsonNode value = node(
                "{\"requiredAlias\":null,\"optionalAlias\":null,\"a\":{\"note\":null},\"b\":{\"note\":null}}");
        JsonNode expected = node("{\"requiredAlias\":null,\"a\":{},\"b\":{}}");

        assertEquals(expected, StrictToolSchema.stripStrictNullsForJsonSchema(schema, value));
    }

    @Test
    void keepsSharedPropertyContainersContextualWithRequiredAndOptionalOwners() throws Exception {
        ObjectNode sharedProperties = object();
        ObjectNode valueProp = object();
        valueProp.put("type", "string");
        sharedProperties.set("value", valueProp);

        ObjectNode requiredOwner = object();
        requiredOwner.put("type", "object");
        requiredOwner.set("properties", sharedProperties);
        ArrayNode reqOwnerRequired = array();
        reqOwnerRequired.add("value");
        requiredOwner.set("required", reqOwnerRequired);

        ObjectNode optionalOwner = object();
        optionalOwner.put("type", "object");
        optionalOwner.set("properties", sharedProperties);
        optionalOwner.set("required", array());

        ObjectNode root = object();
        root.put("type", "object");
        ObjectNode properties = object();
        properties.set("requiredOwner", requiredOwner);
        properties.set("optionalOwner", optionalOwner);
        root.set("properties", properties);
        ArrayNode required = array();
        required.add("requiredOwner");
        required.add("optionalOwner");
        root.set("required", required);

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(root);

        JsonNode expected = node(
                "{\"requiredOwner\":{\"value\":null},\"optionalOwner\":{}}");
        assertEquals(expected,
                prepared.normalizeInput(node("{\"requiredOwner\":{\"value\":null},\"optionalOwner\":{\"value\":null}}")));
    }

    @Test
    void stripsStrictNullsThroughRecursiveRootReferences() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"note\":{\"type\":\"string\"},\"child\":{\"$ref\":\"#\"}},"
                        + "\"required\":[]}");

        assertEquals(node("{\"child\":{}}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"note\":null,\"child\":{\"note\":null}}")));
    }

    @Test
    void preservesNullAllowedByAReferencedSchema() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"$ref\":\"#/$defs/value\"}},"
                        + "\"required\":[],"
                        + "\"$defs\":{\"value\":{\"type\":[\"string\",\"null\"]}}}");

        assertEquals(node("{\"value\":null}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"value\":null}")));
    }

    @Test
    void preservesNullAllowedThroughAReferencedUnionBranch() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"$ref\":\"#/$defs/maybeValue\"}},"
                        + "\"required\":[],"
                        + "\"$defs\":{"
                        + "\"maybeValue\":{\"anyOf\":[{\"type\":\"string\"},{\"$ref\":\"#/$defs/nullValue\"}]},"
                        + "\"nullValue\":{\"type\":\"null\"}}}");

        assertEquals(node("{\"value\":null}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"value\":null}")));
    }

    @Test
    void preservesNullAllowedByEnumOnlyAndConstOnlySchemas() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"enumValue\":{\"enum\":[\"value\",null]},"
                        + "\"constValue\":{\"$ref\":\"#/$defs/nullValue\"}"
                        + "},"
                        + "\"required\":[],"
                        + "\"$defs\":{\"nullValue\":{\"const\":null}}}");

        assertEquals(node("{\"enumValue\":null,\"constValue\":null}"),
                StrictToolSchema.stripStrictNullsForJsonSchema(schema, node("{\"enumValue\":null,\"constValue\":null}")));
    }

    @Test
    void normalizesOptionalBooleanJsonSchemaNodes() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"directTrue\":true,"
                        + "\"directFalse\":false,"
                        + "\"referencedTrue\":{\"$ref\":\"#/$defs/trueSchema\"},"
                        + "\"referencedFalse\":{\"$ref\":\"#/$defs/falseSchema\"},"
                        + "\"unionTrue\":{\"anyOf\":[false,true]},"
                        + "\"unionFalse\":{\"anyOf\":[false,{\"const\":\"value\"}]}"
                        + "},"
                        + "\"required\":[],"
                        + "\"$defs\":{\"trueSchema\":true,\"falseSchema\":false},"
                        + "\"additionalProperties\":false}");

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(schema);

        JsonNode expected = node(
                "{\"directTrue\":null,\"referencedTrue\":null,\"unionTrue\":null}");
        assertEquals(expected,
                prepared.normalizeInput(node(
                        "{\"directTrue\":null,\"directFalse\":null,\"referencedTrue\":null,\"referencedFalse\":null,\"unionTrue\":null,\"unionFalse\":null}")));
    }

    // --- Rejections ------------------------------------------------------------

    @Test
    void rejectsUnsupportedStrictSchemas() throws Exception {
        String[][] cases = {
                {"not", "{\"not\":{\"type\":\"null\"}}"},
                {"oneOf", "{\"oneOf\":[{\"type\":\"string\"},{\"type\":\"null\"}]}"},
                {"allOf", "{\"allOf\":[{\"type\":\"string\"}]}"},
                {"if", "{\"if\":{\"type\":\"string\"},\"then\":{\"const\":\"value\"}}"},
                {"patternProperties", "{\"patternProperties\":{\"^value$\":{\"type\":\"string\"}}}"},
                {"contains", "{\"type\":\"array\",\"contains\":{\"type\":\"string\"}}"},
                {"prefixItems", "{\"prefixItems\":[{\"type\":\"string\"}]}"},
        };
        for (String[] c : cases) {
            ObjectNode schema = (ObjectNode) node(
                    "{\"type\":\"object\",\"properties\":{\"value\":" + c[1] + "},\"required\":[]}");
            UserError error = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(schema));
            // A schema carrying both `if` and `then` may report either keyword first (Set iteration order).
            boolean matched =
                    error.getMessage().contains("unsupported keyword `" + c[0] + "`")
                            || ("if".equals(c[0]) && error.getMessage().contains("unsupported keyword `then`"));
            assertTrue(matched, "for keyword " + c[0] + ": " + error.getMessage());
        }
    }

    @Test
    void rejectsUnsupportedKeywordsInRetainedSchemaLocations() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"type\":\"string\",\"properties\":{\"ignored\":{\"allOf\":[{\"type\":\"string\"}]}}}},"
                        + "\"required\":[\"value\"],"
                        + "\"additionalProperties\":false}");

        UserError error = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(schema));
        assertTrue(error.getMessage().contains("unsupported keyword `allOf`"));
    }

    @Test
    void rejectsAmbiguousRefAndAnyOfSiblingConstraints() throws Exception {
        ObjectNode refSchema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"type\":\"object\",\"$ref\":\"#/$defs/value\",\"properties\":{\"local\":{\"type\":\"string\"}},\"required\":[]}},"
                        + "\"required\":[\"value\"],"
                        + "\"$defs\":{\"value\":{\"type\":\"object\"}}}");
        UserError refError = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(refSchema));
        assertTrue(refError.getMessage().contains("combining `$ref` with sibling keyword"));

        ObjectNode anyOfSchema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"anyOf\":[{\"type\":\"object\"}],\"properties\":{\"local\":{\"type\":\"string\"}},\"required\":[]}},"
                        + "\"required\":[\"value\"],"
                        + "\"$defs\":{\"value\":{\"type\":\"object\"}}}");
        UserError anyOfError = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(anyOfSchema));
        assertTrue(anyOfError.getMessage().contains("combining `anyOf` with sibling keyword"));
    }

    @Test
    void rejectsBranchAwareNormalizationForPlainAnyOfSchemas() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{"
                        + "\"anyOf\":["
                        + "{\"type\":\"object\",\"properties\":{\"kind\":{\"const\":\"text\"},\"note\":{\"type\":\"string\"}},\"required\":[\"kind\"]},"
                        + "{\"type\":\"object\",\"properties\":{\"kind\":{\"const\":\"count\"},\"count\":{\"type\":\"number\"}},\"required\":[\"kind\"]}"
                        + "]}},"
                        + "\"required\":[\"value\"]}");

        UserError error = assertThrows(UserError.class, () -> StrictToolSchema.prepareOpenAIStrictToolSchema(schema));
        assertTrue(error.getMessage().contains("`anyOf` branch containing optional object properties"));
    }

    @Test
    void ignoresInapplicablePropertiesWhenCheckingPlainAnyOfBranches() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"value\":{"
                        + "\"anyOf\":[{\"type\":\"string\",\"properties\":{\"ignored\":{\"type\":\"string\"}}},{\"type\":\"number\"}]"
                        + "}},"
                        + "\"required\":[\"value\"]}");

        assertDoesNotThrow(() -> StrictToolSchema.prepareOpenAIStrictToolSchema(schema));
    }

    @Test
    void leavesSchemasOutsideTheLocalNormalizationTraversalUnchanged() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{"
                        + "\"booleanSchema\":true,"
                        + "\"stringWithInapplicableProperties\":{\"type\":\"string\",\"properties\":{\"ignored\":{\"type\":\"null\"}}}"
                        + "},"
                        + "\"required\":[\"booleanSchema\",\"stringWithInapplicableProperties\"]}");

        ObjectNode expected = schema.deepCopy();
        expected.put("additionalProperties", false);

        assertEquals(expected, StrictToolSchema.toOpenAIStrictToolSchema(schema));
    }

    @Test
    void doesNotNormalizeValuesThroughInapplicableProperties() throws Exception {
        ObjectNode sharedTarget = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"note\":{\"type\":\"string\"}},\"required\":[]}");
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"scalar\":{\"type\":\"string\",\"properties\":{\"ignored\":null}}},"
                        + "\"required\":[\"scalar\"],"
                        + "\"$defs\":{\"sharedTarget\":null}}");
        ((ObjectNode) schema.path("properties").path("scalar").path("properties")).set("ignored", sharedTarget);
        ((ObjectNode) schema.get("$defs")).set("sharedTarget", sharedTarget);

        StrictToolSchema.PreparedStrictToolSchema prepared = StrictToolSchema.prepareOpenAIStrictToolSchema(schema);

        JsonNode expected = node("{\"scalar\":{\"ignored\":{\"note\":null}}}");
        assertEquals(expected,
                prepared.normalizeInput(node("{\"scalar\":{\"ignored\":{\"note\":null}}}")));
    }

    @Test
    void rejectsNestedJsonSchemaResourceScopes() throws Exception {
        ObjectNode schema = (ObjectNode) node(
                "{\"type\":\"object\","
                        + "\"properties\":{\"payload\":{\"$ref\":\"#/$defs/container\"}},"
                        + "\"required\":[\"payload\"],"
                        + "\"$defs\":{"
                        + "\"target\":{\"type\":[\"string\",\"null\"]},"
                        + "\"container\":{\"$id\":\"https://example.com/container\",\"type\":\"object\","
                        + "\"properties\":{\"value\":{\"$ref\":\"#/$defs/target\"}},\"required\":[\"value\"],"
                        + "\"$defs\":{\"target\":{\"type\":\"string\"}}}"
                        + "}}");

        UserError error = assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(schema));
        assertTrue(error.getMessage().contains("nested `$id` resource"));
    }

    @Test
    void rejectsIndeterminateReferences() throws Exception {
        ObjectNode unresolved = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"payload\":{\"$ref\":\"#/$defs/missing\"}},\"required\":[],\"$defs\":{}}");
        assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(unresolved));

        ObjectNode external = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"payload\":{\"$ref\":\"https://example.com/schema.json#/$defs/payload\"}},\"required\":[],\"$defs\":{}}");
        assertThrows(UserError.class, () -> StrictToolSchema.toOpenAIStrictToolSchema(external));
    }

    // --- Open-object preservation ----------------------------------------------

    @Test
    void assertPreservesOpenObjectsRejectsOpenSchemas() throws Exception {
        ObjectNode open = (ObjectNode) node("{\"type\":\"object\",\"properties\":{},\"required\":[]}");
        UserError error = assertThrows(UserError.class,
                () -> StrictToolSchema.assertOpenAIStrictToolSchemaPreservesOpenObjects(open));
        assertTrue(error.getMessage().contains("Cannot convert an open JSON schema object to strict mode"));
    }

    @Test
    void assertPreservesOpenObjectsAcceptsClosedSchemas() throws Exception {
        ObjectNode closed = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"string\"}},\"required\":[\"value\"],\"additionalProperties\":false}");
        assertDoesNotThrow(() -> StrictToolSchema.assertOpenAIStrictToolSchemaPreservesOpenObjects(closed));
    }

    @Test
    void isJsonSchemaDepthErrorDistinguishesDepthErrors() throws Exception {
        ObjectNode input = createNestedObjectSchema(1000);
        try {
            StrictToolSchema.toOpenAIStrictToolSchema(input);
        } catch (UserError error) {
            assertTrue(StrictToolSchema.isJsonSchemaDepthError(error));
        }

        ObjectNode open = (ObjectNode) node(
                "{\"type\":\"object\",\"properties\":{\"open\":{\"properties\":{\"value\":{\"type\":\"string\"}}}},"
                        + "\"required\":[\"open\"],\"additionalProperties\":false}");
        try {
            StrictToolSchema.toOpenAIStrictToolSchema(open);
        } catch (UserError error) {
            assertFalse(StrictToolSchema.isJsonSchemaDepthError(error));
        }
    }
}
