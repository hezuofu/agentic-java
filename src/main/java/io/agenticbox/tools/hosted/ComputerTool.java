package io.agenticbox.tools.hosted;

import io.agenticbox.error.UserError;
import java.util.Objects;

/**
 * Exposes a {@link Computer} to the model as a tool, mirroring
 * {@code ComputerTool} and {@code computerTool} in src/tool.ts. The public name
 * defaults to {@code computer_use_preview}.
 */
public record ComputerTool(String name, ComputerProvider computer,
                           ComputerApprovalFunction needsApproval,
                           ComputerOnSafetyCheckFunction onSafetyCheck,
                           ToolOutputCustomDataExtractor customDataExtractor) implements HostedTool {
    public ComputerTool {
        name = Objects.requireNonNull(name, "name");
        computer = Objects.requireNonNull(computer, "computer");
        needsApproval = needsApproval == null ? (rc, action, callId) -> false : needsApproval;
    }

    @Override
    public String type() {
        return "computer";
    }

    public static ComputerTool computerTool(Computer computer) {
        return computerTool(ComputerToolOptions.builder().computer(computer).build());
    }

    public static ComputerTool computerTool(ComputerToolOptions options) {
        if (options == null || (options.computer() == null && options.computerProvider() == null)) {
            throw new UserError("computerTool requires a computer instance or a provider.");
        }
        ComputerProvider provider = options.computerProvider() != null
                ? options.computerProvider()
                : ComputerProvider.of(options.computer());
        String name = options.name() == null || options.name().isBlank()
                ? "computer_use_preview" : options.name();
        ComputerApprovalFunction needsApproval = options.needsApproval() != null
                ? options.needsApproval()
                : (rc, action, callId) -> options.needsApprovalBoolean() != null
                        && options.needsApprovalBoolean();
        return new ComputerTool(name, provider, needsApproval,
                options.onSafetyCheck(), options.customDataExtractor());
    }
}
