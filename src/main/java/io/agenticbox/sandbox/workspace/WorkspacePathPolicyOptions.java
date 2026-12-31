package io.agenticbox.sandbox.workspace;

import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.List;

/**
 * Construction options for {@link WorkspacePathPolicy}. Mirrors
 * {@code WorkspacePathPolicyOptions} from {@code sandbox/workspacePaths.ts}.
 *
 * <p>Grants are the unvalidated {@link SandboxPathGrantInit} shape, matching the TypeScript option
 * type; {@link WorkspacePathPolicy#of(WorkspacePathPolicyOptions)} normalises them.</p>
 */
public record WorkspacePathPolicyOptions(String root, List<SandboxPathGrantInit> extraPathGrants) {

    public WorkspacePathPolicyOptions {
        extraPathGrants = extraPathGrants == null ? List.of() : List.copyOf(extraPathGrants);
    }

    public static WorkspacePathPolicyOptions of(String root) {
        return new WorkspacePathPolicyOptions(root, List.of());
    }

    public static WorkspacePathPolicyOptions of(String root, List<SandboxPathGrantInit> extraPathGrants) {
        return new WorkspacePathPolicyOptions(root, extraPathGrants);
    }
}
