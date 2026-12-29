package io.agenticbox.tools.hosted;

import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Objects;

/**
 * Exposes an {@link Editor} to the model as an {@code apply_patch} tool,
 * mirroring {@code ApplyPatchTool} and {@code applyPatchTool} in src/tool.ts.
 * The public name defaults to {@code apply_patch}.
 */
public record ApplyPatchTool(String name, Editor editor,
                             ApplyPatchApprovalFunction needsApproval,
                             ApplyPatchOnApprovalFunction onApproval,
                             List<ToolAllowedCaller> allowedCallers,
                             ToolOutputCustomDataExtractor customDataExtractor) implements HostedTool {
    public ApplyPatchTool {
        name = Objects.requireNonNull(name, "name");
        editor = Objects.requireNonNull(editor, "editor");
        needsApproval = needsApproval == null ? (rc, op, callId) -> false : needsApproval;
        allowedCallers = ToolCallers.normalize(allowedCallers, name);
    }

    @Override
    public String type() {
        return "apply_patch";
    }

    public static ApplyPatchTool applyPatchTool(ApplyPatchToolOptions options) {
        ApplyPatchToolOptions o = options == null ? ApplyPatchToolOptions.builder().build() : options;
        if (o.editor() == null) {
            throw new UserError("applyPatchTool requires an editor implementation.");
        }
        String name = o.name() == null || o.name().isBlank() ? "apply_patch" : o.name();
        List<ToolAllowedCaller> allowedCallers = ToolCallers.normalize(o.allowedCallers(), name);
        ApplyPatchApprovalFunction needsApproval = o.needsApproval() != null
                ? o.needsApproval()
                : (rc, op, callId) -> o.needsApprovalBoolean() != null && o.needsApprovalBoolean();
        return new ApplyPatchTool(name, o.editor(), needsApproval, o.onApproval(),
                allowedCallers, o.customDataExtractor());
    }
}
