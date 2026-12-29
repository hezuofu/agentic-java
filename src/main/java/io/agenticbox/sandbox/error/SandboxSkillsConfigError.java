package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxSkillsConfigError extends SandboxError {
    public SandboxSkillsConfigError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.SKILLS_CONFIG_INVALID, details);
    }

    public SandboxSkillsConfigError(String message) {
        this(message, null);
    }
}
