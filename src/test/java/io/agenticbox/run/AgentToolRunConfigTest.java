package io.agenticbox.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.model.ModelSettings;
import io.agenticbox.runner.ToolExecutionConfig;
import io.agenticbox.runner.ToolNameCollisionPolicy;
import io.agenticbox.runner.ToolNotFoundBehavior;
import io.agenticbox.tracing.TracingConfig;
import io.agenticbox.types.ModelItem;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentToolRunConfigTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Model.Provider provider() {
        return name -> null;
    }

    @Test
    void nothingIsInheritedWithoutAParentConfig() {
        assertNull(AgentToolRunConfig.getInheritedAgentToolRunConfig(null, null, null));
        assertNull(AgentToolRunConfig.getInheritedAgentToolRunConfig(null,
                PartialRunConfig.builder().model("child").build(), null));
        assertNull(AgentToolRunConfig.getInheritedAgentToolRunConfig(
                PartialRunConfig.builder().traceIncludeSensitiveData(true).build(), null, null));
    }

    @Test
    void inheritanceCopiesRunLevelFields() {
        PartialRunConfig parent = PartialRunConfig.builder()
                .modelProvider(provider())
                .model("parent-model")
                .sandbox("sandbox-ref")
                .toolExecution(ToolExecutionConfig.withMaxConcurrency(3))
                .toolNotFoundBehavior(ToolNotFoundBehavior.RAISE_ERROR)
                .toolNameCollisionPolicy(ToolNameCollisionPolicy.WARN)
                .tracing(new TracingConfig("key", true))
                .tracingDisabled(true)
                .build();

        PartialRunConfig inherited = AgentToolRunConfig.getInheritedAgentToolRunConfig(parent, null, null);

        assertNotNull(inherited);
        assertNotNull(inherited.modelProvider());
        assertEquals("parent-model", inherited.model());
        assertEquals("sandbox-ref", inherited.sandbox());
        assertEquals(3, inherited.toolExecution().maxFunctionToolConcurrency());
        assertEquals(ToolNotFoundBehavior.RAISE_ERROR, inherited.toolNotFoundBehavior());
        assertEquals(ToolNameCollisionPolicy.WARN, inherited.toolNameCollisionPolicy());
        assertEquals("key", inherited.tracing().apiKey());
        assertEquals(Boolean.TRUE, inherited.tracingDisabled());
        // traceIncludeSensitiveData is only carried by the details attachment.
        assertNull(inherited.traceIncludeSensitiveData());
    }

    @Test
    void modelProviderOverrideBlocksModelAndModelSettingsInheritance() {
        PartialRunConfig parent = PartialRunConfig.builder()
                .modelProvider(provider())
                .model("parent-model")
                .modelSettings(ModelSettings.builder().temperature(0.5).build())
                .build();
        PartialRunConfig override = PartialRunConfig.builder().modelProvider(provider()).build();

        PartialRunConfig inherited = AgentToolRunConfig.getInheritedAgentToolRunConfig(parent, override, null);

        assertNotNull(inherited);
        assertNull(inherited.model());
        assertNull(inherited.modelSettings());
    }

    @Test
    void inheritedModelSettingsDropToolSelectionSettings() {
        ObjectNode providerData = JsonNodeFactory.instance.objectNode();
        providerData.put("extra_body", "x");
        PartialRunConfig parent = PartialRunConfig.builder()
                .modelSettings(ModelSettings.builder()
                        .temperature(0.2)
                        .toolChoice("auto")
                        .parallelToolCalls(true)
                        .providerData(providerData)
                        .build())
                .build();

        ModelSettings inherited = AgentToolRunConfig.getInheritedAgentToolRunConfig(parent, null, null)
                .modelSettings();

        assertNotNull(inherited);
        assertEquals(0.2, inherited.temperature());
        assertNull(inherited.toolChoice());
        // parallelToolCalls() resolves "absent" to false, so assert on the wire form.
        assertFalse(inherited.toJson().has("parallelToolCalls"));
        // A plain model name keeps transport overrides.
        assertEquals("x", inherited.providerData().path("extra_body").asText());
    }

    @Test
    void explicitModelDropsTransportOverridesFromProviderData() {
        ObjectNode providerData = JsonNodeFactory.instance.objectNode();
        providerData.put("extra_headers", "h");
        providerData.put("keep", "yes");
        PartialRunConfig parent = PartialRunConfig.builder()
                .modelSettings(ModelSettings.builder().providerData(providerData).build())
                .build();

        Model explicitModel = name -> null;
        ModelSettings inherited = AgentToolRunConfig.getInheritedAgentToolRunConfig(parent, null, explicitModel)
                .modelSettings();

        assertNotNull(inherited);
        assertFalse(inherited.providerData().has("extra_headers"));
        assertEquals("yes", inherited.providerData().path("keep").asText());
    }

    @Test
    void tracingDisabledIsNotInheritedWhenTheOverrideSetsIt() {
        PartialRunConfig parent = PartialRunConfig.builder().tracingDisabled(true).build();
        PartialRunConfig override = PartialRunConfig.builder().tracingDisabled(false).build();

        PartialRunConfig inherited = AgentToolRunConfig.getInheritedAgentToolRunConfig(parent, override, null);
        // The only inheritable field is suppressed by the override, so nothing remains.
        assertNull(inherited);
    }

    @Test
    void mergePrefersOverrideAndCombinesModelSettingsAndTracing() {
        ObjectNode inheritedData = JsonNodeFactory.instance.objectNode();
        ObjectNode inheritedHeaders = JsonNodeFactory.instance.objectNode();
        inheritedHeaders.put("x-a", "1");
        inheritedData.set("extra_headers", inheritedHeaders);
        ObjectNode toolData = JsonNodeFactory.instance.objectNode();
        ObjectNode toolHeaders = JsonNodeFactory.instance.objectNode();
        toolHeaders.put("x-b", "2");
        toolData.set("extraHeaders", toolHeaders);

        PartialRunConfig inherited = PartialRunConfig.builder()
                .model("parent")
                .modelSettings(ModelSettings.builder().temperature(0.1).providerData(inheritedData).build())
                .tracing(new TracingConfig("parent-key", null))
                .build();
        PartialRunConfig override = PartialRunConfig.builder()
                .model("child")
                .modelSettings(ModelSettings.builder().temperature(0.9).providerData(toolData).build())
                .tracing(new TracingConfig("child-key", true))
                .build();

        PartialRunConfig merged = AgentToolRunConfig.mergeAgentToolRunConfig(inherited, override);

        assertEquals("child", merged.model());
        assertEquals(0.9, merged.modelSettings().temperature());
        assertEquals("child-key", merged.tracing().apiKey());
        assertEquals(Boolean.TRUE, merged.tracing().includeTaskAndTurnSpans());
        // snake_case and camelCase transport aliases are unified into one map on both keys.
        assertEquals("1", merged.modelSettings().providerData().path("extra_headers").path("x-a").asText());
        assertEquals("2", merged.modelSettings().providerData().path("extra_headers").path("x-b").asText());
        assertEquals("2", merged.modelSettings().providerData().path("extraHeaders").path("x-b").asText());
    }

    @Test
    void mergeHandlesMissingSides() {
        PartialRunConfig inherited = PartialRunConfig.builder().model("parent").build();
        assertSame(inherited, AgentToolRunConfig.mergeAgentToolRunConfig(inherited, null));
        PartialRunConfig override = PartialRunConfig.builder().model("child").build();
        assertSame(override, AgentToolRunConfig.mergeAgentToolRunConfig(null, override));
        assertTrue(AgentToolRunConfig.mergeAgentToolRunConfig(null, null).isEmpty());
    }

    @Test
    void detailsAttachmentRoundTripsAndStripsTraceIncludeSensitiveDataIntoTheSafeCopy() {
        Object details = new Object();
        PartialRunConfig parent = PartialRunConfig.builder()
                .model("parent-model")
                .traceIncludeSensitiveData(true)
                .build();

        AgentToolRunConfig.setAgentToolParentRunConfigOnDetails(details, parent);
        PartialRunConfig attached = AgentToolRunConfig.getAgentToolParentRunConfigFromDetails(details);

        assertNotNull(attached);
        assertEquals("parent-model", attached.model());
        assertEquals(Boolean.TRUE, attached.traceIncludeSensitiveData());
        assertNull(AgentToolRunConfig.getAgentToolParentRunConfigFromDetails(new Object()));
        assertNull(AgentToolRunConfig.getAgentToolParentRunConfigFromDetails(null));
    }

    @Test
    void emptyAttachmentIsNotStored() {
        Object details = new Object();
        AgentToolRunConfig.setAgentToolParentRunConfigOnDetails(details, PartialRunConfig.empty());
        assertNull(AgentToolRunConfig.getAgentToolParentRunConfigFromDetails(details));
    }

    @Test
    void legacyCallDetailsCarryParentRunConfig() {
        PartialRunConfig parent = PartialRunConfig.builder().model("legacy").build();
        Model.Item call = Model.Item.user("hi");
        AgentToolCallDetails details = new AgentToolCallDetails(call, null, parent);

        assertSame(parent, AgentToolRunConfig.getAgentToolParentRunConfigFromDetails(details));
    }

    @Test
    void invocationRecordsExposeTheirFields() {
        AgentToolInvocation invocation = new AgentToolInvocation("lookup", "call_1", "{}");
        assertEquals("lookup", invocation.toolName());
        assertEquals("call_1", invocation.toolCallId());
        assertEquals("{}", invocation.toolArguments());
        assertNull(new AgentToolInvocation("lookup").toolCallId());
        assertThrows(IllegalArgumentException.class, () -> new AgentToolInvocation(null));

        Runner.Completed completed = new Runner.Completed("run_1", "researcher",
                JsonNodeFactory.instance.objectNode(), List.of(), new Model.Usage(1, 10, 5));
        CompletedAgentToolInvocationRunResult result =
                new CompletedAgentToolInvocationRunResult(completed, invocation);

        assertEquals("run_1", result.runId());
        assertEquals("researcher", result.lastAgent());
        assertEquals(1, result.usage().requests());
        assertSame(invocation, result.agentToolInvocation());
        assertTrue(result.finalOutput().isObject());
    }
}



