package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.UserError;
import org.junit.jupiter.api.Test;

/** Mirrors the compaction cases in sandbox/capabilities/compaction.ts. */
class CompactionPolicyTest {

    @Test
    void staticPolicyUsesFixedThreshold() {
        assertEquals(240_000, new StaticCompactionPolicy().compactThreshold(null));
        assertEquals(1_000, new StaticCompactionPolicy(1_000).compactThreshold("gpt-5.4"));
    }

    @Test
    void dynamicPolicyScalesByContextWindow() {
        var policy = new DynamicCompactionPolicy();
        assertEquals(942_818, policy.compactThreshold("gpt-5.4"));
        assertEquals(360_000, policy.compactThreshold("gpt-5"));
        assertEquals(180_000, policy.compactThreshold("o3-mini"));
        assertEquals(115_200, policy.compactThreshold("gpt-4o"));
    }

    @Test
    void dynamicPolicyStripsProviderPrefixAndPinnedDate() {
        var policy = new DynamicCompactionPolicy();
        assertEquals(360_000, policy.compactThreshold("openai/gpt-5"));
        assertEquals(360_000, policy.compactThreshold("gpt-5.1-2025-11-13"));
    }

    @Test
    void dynamicPolicyFallsBackForUnknownModel() {
        var policy = new DynamicCompactionPolicy();
        assertEquals(240_000, policy.compactThreshold("unknown-model"));
        assertEquals(240_000, policy.compactThreshold("  "));
        assertEquals(240_000, policy.compactThreshold(null));
        assertEquals(12_345, new DynamicCompactionPolicy(0.9, 12_345).compactThreshold("nope"));
    }

    @Test
    void dynamicPolicyRejectsInvalidRatio() {
        assertThrows(UserError.class, () -> new DynamicCompactionPolicy(-0.1));
        assertThrows(UserError.class, () -> new DynamicCompactionPolicy(1.1));
        assertThrows(UserError.class, () -> new DynamicCompactionPolicy(Double.NaN));
    }

    @Test
    void modelInfoIsNullForUnknownModel() {
        assertNull(CompactionModelInfo.forModel("not-a-model"));
        assertEquals(1_047_576, CompactionModelInfo.forModel("gpt-4.1-mini").contextWindow());
    }
}
