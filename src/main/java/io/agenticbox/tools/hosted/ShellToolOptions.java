package io.agenticbox.tools.hosted;

import java.util.List;

/**
 * Options for {@link ShellTool#shellTool(ShellToolOptions)}, mirroring the
 * {@code shellTool} options in src/tool.ts.
 */
public record ShellToolOptions(String name, ShellToolEnvironment environment, Shell shell,
                               Boolean needsApprovalBoolean, ShellApprovalFunction needsApproval,
                               ShellOnApprovalFunction onApproval,
                               List<ToolAllowedCaller> allowedCallers) {
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String name;
        private ShellToolEnvironment environment;
        private Shell shell;
        private Boolean needsApprovalBoolean;
        private ShellApprovalFunction needsApproval;
        private ShellOnApprovalFunction onApproval;
        private List<ToolAllowedCaller> allowedCallers;

        public Builder name(String value) { name = value; return this; }
        public Builder environment(ShellToolEnvironment value) { environment = value; return this; }
        public Builder shell(Shell value) { shell = value; return this; }
        public Builder needsApproval(boolean value) { needsApprovalBoolean = value; return this; }
        public Builder needsApproval(ShellApprovalFunction value) { needsApproval = value; return this; }
        public Builder onApproval(ShellOnApprovalFunction value) { onApproval = value; return this; }
        public Builder allowedCallers(List<ToolAllowedCaller> value) { allowedCallers = value; return this; }

        public ShellToolOptions build() {
            return new ShellToolOptions(name, environment, shell,
                    needsApprovalBoolean, needsApproval, onApproval, allowedCallers);
        }
    }
}
