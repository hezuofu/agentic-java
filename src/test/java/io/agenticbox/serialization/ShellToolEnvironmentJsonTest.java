package io.agenticbox.serialization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.tools.hosted.ShellTool;
import io.agenticbox.tools.hosted.ShellToolContainerNetworkPolicy;
import io.agenticbox.tools.hosted.ShellToolContainerNetworkPolicyDomainSecret;
import io.agenticbox.tools.hosted.ShellToolContainerSkill;
import io.agenticbox.tools.hosted.ShellToolEnvironment;
import io.agenticbox.tools.hosted.ShellToolInlineSkillSource;
import io.agenticbox.tools.hosted.ShellToolLocalSkill;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Wire shape of a shell tool's {@code environment}, as {@code serializeTool} sends it. */
class ShellToolEnvironmentJsonTest {

    @Test
    void localEnvironmentCarriesItsSkills() {
        var withSkills = ShellToolEnvironmentJson.toJson(new ShellToolEnvironment.Local(List.of(
                new ShellToolLocalSkill("sorter", "sorts files", "/skills/sorter"))));
        assertEquals("local", withSkills.get("type").textValue());
        JsonNode skill = withSkills.get("skills").get(0);
        assertEquals("sorter", skill.get("name").textValue());
        assertEquals("sorts files", skill.get("description").textValue());
        assertEquals("/skills/sorter", skill.get("path").textValue());

        var bare = ShellToolEnvironmentJson.toJson(new ShellToolEnvironment.Local());
        assertFalse(bare.has("skills"));
        assertEquals(1, bare.size());
    }

    @Test
    void containerAutoCarriesEverySuppliedField() {
        var environment = new ShellToolEnvironment.ContainerAuto(
                List.of("file-1"),
                "4g",
                new ShellToolContainerNetworkPolicy.Allowlist(
                        List.of("example.com"),
                        List.of(new ShellToolContainerNetworkPolicyDomainSecret(
                                "example.com", "token", "secret-value"))),
                List.of(
                        new ShellToolContainerSkill.SkillReference("skill-a", "2"),
                        new ShellToolContainerSkill.SkillReference("skill-b"),
                        new ShellToolContainerSkill.Inline("inline-skill", "generated",
                                new ShellToolInlineSkillSource("QUJD"))));

        JsonNode json = ShellToolEnvironmentJson.toJson(environment);

        assertEquals("container_auto", json.get("type").textValue());
        assertEquals("file-1", json.get("fileIds").get(0).textValue());
        assertEquals("4g", json.get("memoryLimit").textValue());
        JsonNode policy = json.get("networkPolicy");
        assertEquals("allowlist", policy.get("type").textValue());
        assertEquals("example.com", policy.get("allowedDomains").get(0).textValue());
        assertEquals("secret-value", policy.get("domainSecrets").get(0).get("value").textValue());
        JsonNode skills = json.get("skills");
        assertEquals(3, skills.size());
        assertEquals("skill_reference", skills.get(0).get("type").textValue());
        assertEquals("2", skills.get(0).get("version").textValue());
        assertFalse(skills.get(1).has("version"));
        assertEquals("inline", skills.get(2).get("type").textValue());
        assertEquals("base64", skills.get(2).get("source").get("type").textValue());
        assertEquals("application/zip", skills.get(2).get("source").get("mediaType").textValue());
        assertEquals("QUJD", skills.get(2).get("source").get("data").textValue());
    }

    @Test
    void containerAutoOmitsWhatItDoesNotHave() {
        var environment = new ShellToolEnvironment.ContainerAuto(
                List.of(), null, new ShellToolContainerNetworkPolicy.Disabled(), List.of());

        JsonNode json = ShellToolEnvironmentJson.toJson(environment);

        assertEquals("container_auto", json.get("type").textValue());
        assertFalse(json.has("fileIds"));
        assertFalse(json.has("memoryLimit"));
        assertEquals("disabled", json.get("networkPolicy").get("type").textValue());
        assertFalse(json.has("skills"));
    }

    @Test
    void containerReferenceCarriesItsId() {
        JsonNode json = ShellToolEnvironmentJson.toJson(
                new ShellToolEnvironment.ContainerReference("ctr-9"));
        assertEquals("container_reference", json.get("type").textValue());
        assertEquals("ctr-9", json.get("containerId").textValue());
    }

    @Test
    void absentEnvironmentStaysAbsent() {
        assertNull(ShellToolEnvironmentJson.toJsonOrNull(null));
    }

    @Test
    void serializedShellToolCarriesTheEnvironment() {
        var tool = new ShellTool("shell",
                new ShellToolEnvironment.ContainerAuto(List.of("file-1"), "1g", null, List.of()),
                null, null, null, null);

        JsonNode json = SerializedTool.Shell.of(tool).toJson();

        assertEquals("shell", json.get("type").textValue());
        // The provider needs the discriminated environment, not a name-only shell definition.
        assertEquals("container_auto", json.get("environment").get("type").textValue());
        assertEquals("1g", json.get("environment").get("memoryLimit").textValue());
    }
}
