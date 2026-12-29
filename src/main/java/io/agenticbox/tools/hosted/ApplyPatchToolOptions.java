package io.agenticbox.tools.hosted;

import java.util.List;

/**
 * Options for {@link ApplyPatchTool#applyPatchTool(ApplyPatchToolOptions)},
 * mirroring the {@code applyPatchTool} options in src/tool.ts.
 */
public record ApplyPatchToolOptions(String name, Editor editor,
                                    Boolean needsApprovalBoolean, ApplyPatchApprovalFunction needsApproval,
                                    ApplyPatchOnApprovalFunction onApproval,
                                    List<ToolAllowedCaller> allowedCallers,
                                    ToolOutputCustomDataExtractor customDataExtractor) {
    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String name;
        private Editor editor;
        private Boolean needsApprovalBoolean;
        private ApplyPatchApprovalFunction needsApproval;
        private ApplyPatchOnApprovalFunction onApproval;
        private List<ToolAllowedCaller> allowedCallers;
        private ToolOutputCustomDataExtractor customDataExtractor;

        public Builder name(String value) { name = value; return this; }
        public Builder editor(Editor value) { editor = value; return this; }
        public Builder needsApproval(boolean value) { needsApprovalBoolean = value; return this; }
        public Builder needsApproval(ApplyPatchApprovalFunction value) { needsApproval = value; return this; }
        public Builder onApproval(ApplyPatchOnApprovalFunction value) { onApproval = value; return this; }
        public Builder allowedCallers(List<ToolAllowedCaller> value) { allowedCallers = value; return this; }
        public Builder customDataExtractor(ToolOutputCustomDataExtractor value) { customDataExtractor = value; return this; }

        public ApplyPatchToolOptions build() {
            return new ApplyPatchToolOptions(name, editor, needsApprovalBoolean, needsApproval,
                    onApproval, allowedCallers, customDataExtractor);
        }
    }
}
