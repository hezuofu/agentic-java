package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.sandbox.error.SandboxErrorCode;
import io.agenticbox.sandbox.error.SandboxInvalidCompressionSchemeError;
import io.agenticbox.sandbox.error.SandboxMountError;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxMembership;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.pathgrants.PathGrants;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import io.agenticbox.sandbox.runtime.SandboxRuntimePrompts;
import io.agenticbox.utils.RawUsage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Small sandbox primitives: credential pairs, compression errors, membership, raw usage. */
class SandboxPrimitivesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void credentialPairAcceptsBothOrNeither() {
        CredentialValidation.validate(null, null, "pair required", null, null);
        CredentialValidation.validate("", "", "pair required", null, null);
        CredentialValidation.validate("key", "secret", "pair required", null, null);

        SandboxMountError error = assertThrows(SandboxMountError.class,
                () -> CredentialValidation.validate("key", null, "pair required", null, null));
        assertEquals("pair required", error.getMessage());
        // SandboxMountError defaults to mount_error, exactly like the TypeScript constructor.\n        assertEquals(SandboxErrorCode.MOUNT_ERROR, error.code());
        assertThrows(SandboxMountError.class,
                () -> CredentialValidation.validate("", "secret", "pair required", null, null));
    }

    @Test
    void credentialPairHonoursAnExplicitCodeAndDetails() {
        Map<String, Object> details = Map.of("provider", "s3");
        SandboxMountError error = assertThrows(SandboxMountError.class,
                () -> CredentialValidation.validate("key", null, "pair required", details,
                        SandboxErrorCode.SANDBOX_CONFIG_INVALID));
        assertEquals(SandboxErrorCode.SANDBOX_CONFIG_INVALID, error.code());
        assertEquals("s3", error.details().get("provider"));
    }

    @Test
    void credentialValidationRecordRejectsEmptyMessage() {
        assertThrows(IllegalArgumentException.class,
                () -> new CredentialValidation.CredentialPairValidation(
                        "key", null, "", null, null));
        CredentialValidation.CredentialPairValidation validation =
                new CredentialValidation.CredentialPairValidation(
                        null, "secret", "pair required", null, null);
        assertThrows(SandboxMountError.class, () -> CredentialValidation.validate(validation));
    }

    @Test
    void invalidCompressionSchemeErrorPinsItsCode() {
        SandboxInvalidCompressionSchemeError error =
                new SandboxInvalidCompressionSchemeError("unsupported scheme: zz");
        assertEquals(SandboxErrorCode.INVALID_COMPRESSION_SCHEME, error.code());
        assertEquals(Boolean.FALSE, error.retryable());

        SandboxInvalidCompressionSchemeError withDetails = new SandboxInvalidCompressionSchemeError(
                "unsupported scheme: zz", Map.of("scheme", "zz"));
        assertEquals("zz", withDetails.details().get("scheme"));
    }

    @Test
    void entryGroupNormalizationDispatchesOnTheForm() {
        assertEquals(new SandboxUser("alice", null, null, null),
                SandboxMembership.normalizeEntryGroup("  alice "));
        assertEquals(new SandboxUser("bob", null, null, null),
                SandboxMembership.normalizeEntryGroup(new SandboxUser(" bob ", null, null, null)));

        SandboxGroup group = new SandboxGroup(" team ", null, null,
                List.of(new SandboxUser(" carol ", null, null, null)));
        Object normalized = SandboxMembership.normalizeEntryGroup(group);
        assertTrue(normalized instanceof SandboxGroup);
        assertEquals("team", ((SandboxGroup) normalized).name());
        assertEquals("carol", ((SandboxGroup) normalized).users().get(0).name());

        // "Group without members" keeps the absent member list.
        SandboxGroup bare = (SandboxGroup) SandboxMembership.normalizeEntryGroup(
                new SandboxGroup("team", null, null));
        assertNull(bare.users());

        assertThrows(IllegalArgumentException.class,
                () -> SandboxMembership.normalizeEntryGroup("   "));
        assertThrows(IllegalArgumentException.class,
                () -> SandboxMembership.normalizeEntryGroup(42));
    }

    @Test
    void defaultSandboxInstructionsCarryEverySection() {
        String instructions = SandboxRuntimePrompts.getDefaultSandboxInstructions();
        assertTrue(instructions.startsWith("You are operating inside an isolated sandbox workspace."));
        assertTrue(instructions.endsWith(
                "Mention remaining risks or unsupported provider behavior directly."));
        for (String heading : List.of("# Working Style", "# Repository Instructions", "# Security",
                "# Validation", "# Final Answer")) {
            assertTrue(instructions.contains(heading), heading);
        }
        // The template tag trims: no leading or trailing newline survives.
        assertFalse(instructions.startsWith("\n"));
        assertFalse(instructions.endsWith("\n"));
    }

    @Test
    void rawUsageSnapshotsAreDetachedObjects() {
        ObjectNode raw = MAPPER.createObjectNode();
        raw.put("prompt_tokens", 10);
        raw.set("details", MAPPER.createObjectNode().put("cached", 4));

        ObjectNode snapshot = RawUsage.snapshotRawUsage(raw);
        assertEquals(raw, snapshot);
        assertNotSame(raw, snapshot);

        raw.put("prompt_tokens", 99);
        assertEquals(10, snapshot.get("prompt_tokens").intValue());

        assertNull(RawUsage.snapshotRawUsage(null));
        JsonNode array = MAPPER.createArrayNode().add(1);
        assertNull(RawUsage.snapshotRawUsage(array));
        assertNull(RawUsage.snapshotRawUsage(MAPPER.getNodeFactory().textNode("x")));
    }

    @Test
    void pathGrantNormalizationStaysAvailable() {
        var grant = PathGrants.normalize(new SandboxPathGrantInit("/work//data", null, false, null));
        assertEquals("/work/data", grant.path());
        assertFalse(grant.readOnly());
        assertThrows(IllegalArgumentException.class,
                () -> PathGrants.normalize(new SandboxPathGrantInit("/work/../etc", null, false, null)));
    }
}


