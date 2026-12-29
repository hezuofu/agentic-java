package io.agenticbox.tools.hosted;

import java.util.List;
import java.util.Objects;

/**
 * Environment for a shell tool, mirroring {@code ShellToolEnvironment} in
 * src/tool.ts. {@code ContainerAuto} and {@code ContainerReference} are the
 * "hosted" environments; this port does not execute them (see
 * {@link UnsupportedHostedFeatureException} and {@link ShellTool#requireShell()}).
 */
public sealed interface ShellToolEnvironment {
    String type();

    /** Local execution on the host machine. */
    record Local(List<ShellToolLocalSkill> skills) implements ShellToolEnvironment {
        public Local {
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
        public Local() {
            this(List.of());
        }
        @Override public String type() { return "local"; }
    }

    /** Hosted auto-provisioned container environment. */
    record ContainerAuto(List<String> fileIds, String memoryLimit,
                         ShellToolContainerNetworkPolicy networkPolicy,
                         List<ShellToolContainerSkill> skills) implements ShellToolEnvironment {
        public ContainerAuto {
            fileIds = fileIds == null ? List.of() : List.copyOf(fileIds);
            skills = skills == null ? List.of() : List.copyOf(skills);
        }
        @Override public String type() { return "container_auto"; }
    }

    /** Hosted reference to an existing container. */
    record ContainerReference(String containerId) implements ShellToolEnvironment {
        public ContainerReference {
            containerId = Objects.requireNonNull(containerId, "containerId");
        }
        @Override public String type() { return "container_reference"; }
    }
}
