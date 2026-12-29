package io.agenticbox.json;

import io.agenticbox.error.UserError;

public final class JsonSchemaDepthException extends UserError {
    public static final String DEFAULT_MESSAGE =
        "JSON schema is too deeply nested to process safely. Simplify or flatten the schema, or disable strict mode.";

    public JsonSchemaDepthException() {
        super(DEFAULT_MESSAGE);
    }
}
