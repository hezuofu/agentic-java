package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;

/**
 * A pending computer-use safety check reported by the model, mirroring
 * {@code ComputerSafetyCheck} in src/tool.ts ({@code id}, {@code code},
 * optional {@code message}, and any extra unknown fields).
 */
public record ComputerSafetyCheck(String id, String code, String message, JsonNode data) {
    public ComputerSafetyCheck {
        id = Objects.requireNonNull(id, "id");
        code = Objects.requireNonNull(code, "code");
        data = data == null ? null : data.deepCopy();
    }

    public ComputerSafetyCheck(String id, String code, String message) {
        this(id, code, message, null);
    }

    @Override
    public JsonNode data() {
        return data == null ? null : data.deepCopy();
    }
}
