package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.client.SandboxClient;
import io.agenticbox.sandbox.client.SandboxClientCreateArgs;
import io.agenticbox.sandbox.client.SandboxResumeClient;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The optional resume-policy hooks a client may implement, and where the runtime consults them. */
class SandboxClientResumePolicyTest {

    private static Map<String, Object> recordOf(Manifest manifest) {
        return new LinkedHashMap<>(ManifestRecords.serialize(manifest).record());
    }

    private static SandboxSessionStateEnvelope envelope(Manifest manifest) {
        return SandboxSessionStateEnvelope.of("stub", recordOf(manifest), Map.of());
    }

    /** Client whose every policy hook is configurable, so tests can assert each one is consulted. */
    private static class PolicyClient implements SandboxClient, SandboxResumeClient {
        boolean requiresFreshCreation;
        boolean rejectionRequiresFreshCreation;
        boolean freshForOptions;
        RuntimeException validationFailure;
        Map<String, String> providerEnvironment = Map.of("PROVIDER_DEFAULT", "kept");
        List<SandboxSessionStateEnvelope> validated = new ArrayList<>();
        List<String> callOrder = new ArrayList<>();
        Map<String, String> lastProviderEnvironmentInput;

        @Override
        public String backendId() {
            return "stub";
        }

        @Override
        public boolean serializedSessionStateRequiresFreshCreation() {
            return requiresFreshCreation;
        }

        @Override
        public boolean preservedOwnedSessionReuseRejectionRequiresFreshCreation() {
            return rejectionRequiresFreshCreation;
        }

        @Override
        public boolean requiresFreshCreationForOptions(SandboxSessionStateEnvelope state) {
            return freshForOptions;
        }

        @Override
        public void validateSessionStateForResume(SandboxSessionStateEnvelope state) {
            callOrder.add("validate");
            validated.add(state);
            if (validationFailure != null) {
                throw validationFailure;
            }
        }

        @Override
        public Map<String, String> resolveTrustedEnvironmentForResume(Map<String, String> environment) {
            callOrder.add("environment");
            lastProviderEnvironmentInput = environment;
            Map<String, String> merged = new LinkedHashMap<>(providerEnvironment);
            merged.putAll(environment);
            return merged;
        }

        @Override
        public SandboxSession create(SandboxClientCreateArgs args) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SandboxSession resume(ResumeArgs args) {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    void aProviderThatCannotResumePersistedStateIsRefusedUpFront() {
        PolicyClient client = new PolicyClient();
        client.requiresFreshCreation = true;
        Manifest trusted = Manifest.builder().root("/workspace").build();

        UserError error = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(client, envelope(trusted), trusted, false));

        assertEquals("This sandbox provider cannot safely resume persisted session state. Create a "
            + "fresh sandbox from current trusted configuration.", error.getMessage());
        assertTrue(client.callOrder.isEmpty(),
            "the provider refusal happens before validation or environment work");
    }

    @Test
    void validationRunsBeforeAnyManifestWorkAndItsFailurePropagates() {
        PolicyClient client = new PolicyClient();
        client.validationFailure = new IllegalStateException("rejected by provider");
        Manifest trusted = Manifest.builder().root("/workspace").build();

        IllegalStateException error = assertThrows(
            IllegalStateException.class,
            () -> SandboxExplicitSessionState.prepare(client, envelope(trusted), trusted, false));

        assertEquals("rejected by provider", error.getMessage());
        assertEquals(1, client.validated.size());
        assertEquals(List.of("validate"), client.callOrder);
    }

    @Test
    void optionsThatInvalidateTheStateRefuseTheResume() {
        PolicyClient client = new PolicyClient();
        client.freshForOptions = true;
        Manifest trusted = Manifest.builder().root("/workspace").build();

        UserError error = assertThrows(
            UserError.class,
            () -> SandboxExplicitSessionState.prepare(client, envelope(trusted), trusted, false));

        assertTrue(error.getMessage().contains("unsafe to resume"));
    }

    @Test
    void providerEnvironmentDefaultsSitUnderTrustedValues() {
        PolicyClient client = new PolicyClient();
        Map<String, String> providerEnvironment = new LinkedHashMap<>();
        providerEnvironment.put("PROVIDER_DEFAULT", "kept");
        providerEnvironment.put("TOKEN", "provider-value-must-lose");
        client.providerEnvironment = providerEnvironment;
        Manifest trusted = Manifest.builder().root("/workspace").putEnvironment("TOKEN", "trusted").build();

        SandboxExplicitSessionState.Prepared prepared =
            SandboxExplicitSessionState.prepare(client, envelope(trusted), trusted, false);

        assertEquals("kept", prepared.environment().get("PROVIDER_DEFAULT"),
            "provider defaults fill keys the trusted manifest leaves out");
        assertEquals("trusted", prepared.environment().get("TOKEN"),
            "trusted values always win over provider defaults");
        assertEquals(Map.of("TOKEN", "trusted"), client.lastProviderEnvironmentInput,
            "the provider hook receives the already-resolved trusted values");
    }

    @Test
    void theDefaultHooksKeepBackendsThatHaveNoOpinionWorking() {
        SandboxClient plain = new SandboxClient() {
            @Override
            public String backendId() {
                return "plain";
            }

            @Override
            public SandboxSession create(SandboxClientCreateArgs args) {
                throw new UnsupportedOperationException();
            }
        };
        Manifest trusted = Manifest.builder().root("/workspace").putEnvironment("TOKEN", "v").build();

        assertFalse(plain.serializedSessionStateRequiresFreshCreation());
        assertFalse(plain.preservedOwnedSessionReuseRejectionRequiresFreshCreation());
        assertFalse(plain.requiresFreshCreationForOptions(envelope(trusted)));
        assertEquals(trusted, plain.resolveTrustedManifestForResume(trusted));
        assertEquals(Map.of("TOKEN", "v"), plain.resolveTrustedEnvironmentForResume(Map.of("TOKEN", "v")));
        // The no-op default must not throw for a backend that never implemented it.
        plain.validateSessionStateForResume(envelope(trusted));
    }
}
