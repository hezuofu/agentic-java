package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Base shape shared by every protocol item and content block.
 *
 * <p>Mirrors the TypeScript {@code SharedBase} schema from {@code types/protocol.ts}: every
 * item provides an optional {@code providerData} field to accommodate custom functionality or
 * new fields.
 */
public interface SharedBase {

    /**
     * Additional optional provider-specific data, used for custom functionality or model
     * provider specific fields. Returns a detached (deep-copied) node; may be {@code null}.
     */
    JsonNode providerData();
}
