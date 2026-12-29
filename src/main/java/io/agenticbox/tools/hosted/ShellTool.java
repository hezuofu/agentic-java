package io.agenticbox.tools.hosted;

import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Objects;

/**
 * Exposes a {@link Shell} (or a hosted shell environment) to the model,
 * mirroring {@code ShellTool} and {@code shellTool} in src/tool.ts.
 *
 * <p>Local environments require a {@link Shell} implementation; hosted
 * ({@code container_auto}/{@code container_reference}) environments reject
 * local implementations and are not executed by this port —
 * {@link #requireShell()} fails explicitly with
 * {@link UnsupportedHostedFeatureException} for hosted environments.
 */
public record ShellTool(String name, ShellToolEnvironment environment, Shell shell,
                        ShellApprovalFunction needsApproval, ShellOnApprovalFunction onApproval,
                        List<ToolAllowedCaller> allowedCallers) implements HostedTool {
    public ShellTool {
        name = Objects.requireNonNull(name, "name");
        environment = environment == null ? new ShellToolEnvironment.Local() : environment;
        needsApproval = needsApproval == null ? (rc, action, callId) -> false : needsApproval;
        allowedCallers = ToolCallers.normalize(allowedCallers, name);
        boolean hosted = isHosted(environment);
        if (!hosted && shell == null) {
            throw new UserError("shellTool with a local environment requires a shell implementation.");
        }
        if (hosted && shell != null) {
            throw new UserError("shellTool with a hosted environment does not accept a shell implementation.");
        }
        if (hosted && onApproval != null) {
            throw new UserError("shellTool with a hosted environment does not support onApproval.");
        }
    }

    @Override
    public String type() {
        return "shell";
    }

    /** Whether this tool targets a hosted (container/cloud) environment. */
    public boolean isHosted() {
        return isHosted(environment);
    }

    /** Returns the local shell implementation, failing explicitly for hosted environments. */
    public Shell requireShell() {
        if (shell == null) {
            throw new UnsupportedHostedFeatureException(
                    "shellTool environment '" + environment.type()
                            + "' is hosted (container_auto/container_reference) and local execution "
                            + "is not supported by this port; supply a local Shell implementation.");
        }
        return shell;
    }

    private static boolean isHosted(ShellToolEnvironment environment) {
        return environment instanceof ShellToolEnvironment.ContainerAuto
                || environment instanceof ShellToolEnvironment.ContainerReference;
    }

    public static ShellTool shellTool(ShellToolOptions options) {
        ShellToolOptions o = options == null ? ShellToolOptions.builder().build() : options;
        ShellToolEnvironment environment = o.environment() == null
                ? new ShellToolEnvironment.Local() : o.environment();
        String name = o.name() == null || o.name().isBlank() ? "shell" : o.name();
        boolean hosted = isHosted(environment);
        if (!hosted && o.shell() == null) {
            throw new UserError("shellTool with a local environment requires a shell implementation.");
        }
        if (hosted && o.shell() != null) {
            throw new UserError("shellTool with a hosted environment does not accept a shell implementation.");
        }
        if (hosted && (o.needsApproval() != null || o.needsApprovalBoolean() != null)) {
            throw new UserError("shellTool with a hosted environment does not support needsApproval.");
        }
        if (hosted && o.onApproval() != null) {
            throw new UserError("shellTool with a hosted environment does not support onApproval.");
        }
        List<ToolAllowedCaller> allowedCallers = ToolCallers.normalize(o.allowedCallers(), name);
        ShellApprovalFunction needsApproval = o.needsApproval() != null
                ? o.needsApproval()
                : (rc, action, callId) -> o.needsApprovalBoolean() != null && o.needsApprovalBoolean();
        return new ShellTool(name, environment, o.shell(), needsApproval, o.onApproval(), allowedCallers);
    }
}
