package io.agenticbox.serialization;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.tools.hosted.ShellToolContainerNetworkPolicy;
import io.agenticbox.tools.hosted.ShellToolContainerNetworkPolicyDomainSecret;
import io.agenticbox.tools.hosted.ShellToolContainerSkill;
import io.agenticbox.tools.hosted.ShellToolEnvironment;
import io.agenticbox.tools.hosted.ShellToolInlineSkillSource;
import io.agenticbox.tools.hosted.ShellToolLocalSkill;
import java.util.List;
import java.util.Objects;

/**
 * Wire shape of a {@code shell} tool's {@code environment}, mirroring what the reference sends when
 * {@code serializeTool} copies {@code tool.environment} into the request: the normalized
 * {@code ShellToolEnvironment} object itself, with the reference's field names
 * ({@code fileIds}, {@code memoryLimit}, {@code networkPolicy}, {@code allowedDomains},
 * {@code domainSecrets}, {@code skillId}, {@code mediaType}).
 *
 * <p>Two shapes cannot be distinguished on the JVM because the reference models them as optional
 * properties: an absent {@code skills} list and an explicit empty one, and an absent
 * {@code memoryLimit} versus an explicit {@code null} (which the reference allows and which means
 * "no limit"). Both are written as absent here, matching the reference's own normalization for the
 * local environment, where nothing is added that the caller did not supply.</p>
 */
public final class ShellToolEnvironmentJson {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private ShellToolEnvironmentJson() {}

    /** Renders the environment exactly as the model request carries it. */
    public static ObjectNode toJson(ShellToolEnvironment environment) {
        Objects.requireNonNull(environment, "environment");
        ObjectNode out = NODES.objectNode();
        out.put("type", environment.type());
        if (environment instanceof ShellToolEnvironment.Local local) {
            ArrayNode skills = localSkills(local.skills());
            if (skills != null) {
                out.set("skills", skills);
            }
            return out;
        }
        if (environment instanceof ShellToolEnvironment.ContainerAuto auto) {
            if (!auto.fileIds().isEmpty()) {
                ArrayNode fileIds = NODES.arrayNode();
                for (String fileId : auto.fileIds()) {
                    fileIds.add(fileId);
                }
                out.set("fileIds", fileIds);
            }
            if (auto.memoryLimit() != null) {
                out.put("memoryLimit", auto.memoryLimit());
            }
            if (auto.networkPolicy() != null) {
                out.set("networkPolicy", networkPolicy(auto.networkPolicy()));
            }
            ArrayNode skills = containerSkills(auto.skills());
            if (skills != null) {
                out.set("skills", skills);
            }
            return out;
        }
        ShellToolEnvironment.ContainerReference reference =
                (ShellToolEnvironment.ContainerReference) environment;
        out.put("containerId", reference.containerId());
        return out;
    }

    /** Renders {@code null} transparently, so callers can pass an absent environment through. */
    public static JsonNode toJsonOrNull(ShellToolEnvironment environment) {
        return environment == null ? null : toJson(environment);
    }

    private static ArrayNode localSkills(List<ShellToolLocalSkill> skills) {
        if (skills == null || skills.isEmpty()) {
            return null;
        }
        ArrayNode array = NODES.arrayNode();
        for (ShellToolLocalSkill skill : skills) {
            ObjectNode node = NODES.objectNode();
            node.put("name", skill.name());
            node.put("description", skill.description());
            node.put("path", skill.path());
            array.add(node);
        }
        return array;
    }

    private static ArrayNode containerSkills(List<ShellToolContainerSkill> skills) {
        if (skills == null || skills.isEmpty()) {
            return null;
        }
        ArrayNode array = NODES.arrayNode();
        for (ShellToolContainerSkill skill : skills) {
            if (skill instanceof ShellToolContainerSkill.SkillReference reference) {
                ObjectNode node = NODES.objectNode();
                node.put("type", "skill_reference");
                node.put("skillId", reference.skillId());
                if (reference.version() != null) {
                    node.put("version", reference.version());
                }
                array.add(node);
                continue;
            }
            ShellToolContainerSkill.Inline inline = (ShellToolContainerSkill.Inline) skill;
            ObjectNode node = NODES.objectNode();
            node.put("type", "inline");
            node.put("name", inline.name());
            node.put("description", inline.description());
            ShellToolInlineSkillSource source = inline.source();
            ObjectNode sourceNode = NODES.objectNode();
            sourceNode.put("type", "base64");
            sourceNode.put("data", source.data());
            sourceNode.put("mediaType", source.mediaType());
            node.set("source", sourceNode);
            array.add(node);
        }
        return array;
    }

    private static ObjectNode networkPolicy(ShellToolContainerNetworkPolicy policy) {
        ObjectNode node = NODES.objectNode();
        if (policy instanceof ShellToolContainerNetworkPolicy.Disabled) {
            node.put("type", "disabled");
            return node;
        }
        ShellToolContainerNetworkPolicy.Allowlist allowlist =
                (ShellToolContainerNetworkPolicy.Allowlist) policy;
        node.put("type", "allowlist");
        ArrayNode domains = NODES.arrayNode();
        for (String domain : allowlist.allowedDomains()) {
            domains.add(domain);
        }
        node.set("allowedDomains", domains);
        if (!allowlist.domainSecrets().isEmpty()) {
            ArrayNode secrets = NODES.arrayNode();
            for (ShellToolContainerNetworkPolicyDomainSecret secret : allowlist.domainSecrets()) {
                ObjectNode secretNode = NODES.objectNode();
                secretNode.put("domain", secret.domain());
                secretNode.put("name", secret.name());
                secretNode.put("value", secret.value());
                secrets.add(secretNode);
            }
            node.set("domainSecrets", secrets);
        }
        return node;
    }
}
