package io.agenticbox.sandbox.error;

import java.util.Map;

public class SandboxExecTransportError extends SandboxExecError {
    public SandboxExecTransportError(String message, Map<String, Object> details) {
        super(message, SandboxErrorCode.EXEC_TRANSPORT_ERROR, details);
    }
}
