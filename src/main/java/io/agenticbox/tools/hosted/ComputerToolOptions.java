package io.agenticbox.tools.hosted;

/**
 * Options for {@link ComputerTool#computerTool(ComputerToolOptions)}, mirroring
 * the {@code computerTool} options in src/tool.ts.
 */
public record ComputerToolOptions(String name, Computer computer, ComputerProvider computerProvider,
                                  Boolean needsApprovalBoolean, ComputerApprovalFunction needsApproval,
                                  ComputerOnSafetyCheckFunction onSafetyCheck,
                                  ToolOutputCustomDataExtractor customDataExtractor) {
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String name;
        private Computer computer;
        private ComputerProvider computerProvider;
        private Boolean needsApprovalBoolean;
        private ComputerApprovalFunction needsApproval;
        private ComputerOnSafetyCheckFunction onSafetyCheck;
        private ToolOutputCustomDataExtractor customDataExtractor;

        public Builder name(String value) { name = value; return this; }
        public Builder computer(Computer value) { computer = value; return this; }
        public Builder computerProvider(ComputerProvider value) { computerProvider = value; return this; }
        public Builder needsApproval(boolean value) { needsApprovalBoolean = value; return this; }
        public Builder needsApproval(ComputerApprovalFunction value) { needsApproval = value; return this; }
        public Builder onSafetyCheck(ComputerOnSafetyCheckFunction value) { onSafetyCheck = value; return this; }
        public Builder customDataExtractor(ToolOutputCustomDataExtractor value) { customDataExtractor = value; return this; }

        public ComputerToolOptions build() {
            return new ComputerToolOptions(name, computer, computerProvider,
                    needsApprovalBoolean, needsApproval, onSafetyCheck, customDataExtractor);
        }
    }
}
