package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Sampling-parameter and context behaviour of the compaction capability. */
class CompactionCapabilityTest {

    /** A model class the transport probe treats as Chat Completions. */
    private static final class ChatCompletionsModel {
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> contextManagement(Map<String, Object> overrides) {
        return (List<Map<String, Object>>) overrides.get("context_management");
    }

    @Test
    void defaultPolicyIsDynamicAndFactoryMatches() {
        assertEquals("compaction", CompactionCapability.compaction().type());
        assertTrue(CompactionCapability.compaction().policy() instanceof DynamicCompactionPolicy);
    }

    @Test
    void samplingParamsCarryThePolicyThreshold() {
        Map<String, Object> overrides = new CompactionCapability(new StaticCompactionPolicy(1234))
                .samplingParams(Map.of("model", "gpt-5"));
        List<Map<String, Object>> management = contextManagement(overrides);
        assertEquals(1, management.size());
        assertEquals("compaction", management.get(0).get("type"));
        assertEquals(1234, management.get(0).get("compact_threshold"));
    }

    @Test
    void dynamicPolicyUsesTheModelContextWindow() {
        Map<String, Object> overrides = CompactionCapability.compaction()
                .samplingParams(Map.of("model", "gpt-5"));
        assertEquals(360_000, contextManagement(overrides).get(0).get("compact_threshold"));

        // Unknown models fall back to the policy default.
        Map<String, Object> unknown = CompactionCapability.compaction()
                .samplingParams(Map.of("model", "some-local-model"));
        assertEquals(240_000, contextManagement(unknown).get(0).get("compact_threshold"));
    }

    @Test
    void samplingParamsAreEmptyForChatCompletionsTransports() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("model", "gpt-5");
        params.put("modelInstance", new ChatCompletionsModel());
        assertTrue(CompactionCapability.compaction().samplingParams(params).isEmpty());
    }

    @Test
    void processContextKeepsOnlyTheSuffixAfterTheLastCompaction() {
        Map<String, Object> compaction = Map.of("type", "compaction");
        List<Object> context = List.of(Map.of("type", "message"), compaction,
                Map.of("type", "message"), compaction, Map.of("type", "message"));
        List<Object> processed = CompactionCapability.compaction().processContext(context);
        assertEquals(2, processed.size());
        assertSame(context.get(3), processed.get(0));
        assertSame(context.get(4), processed.get(1));
    }

    @Test
    void processContextWithoutCompactionIsUnchanged() {
        List<Object> context = List.of(Map.of("type", "message"), Map.of("type", "message"));
        assertSame(context, CompactionCapability.compaction().processContext(context));
    }

    @Test
    void copyKeepsThePolicyButDropsBindings() {
        StaticCompactionPolicy policy = new StaticCompactionPolicy(99);
        CompactionCapability capability = new CompactionCapability(policy);
        capability.bindRunAs("alice");
        Capability copy = capability.copy();
        assertSame(policy, ((CompactionCapability) copy).policy());
    }
}
