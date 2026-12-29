package io.agenticbox.sandbox.session;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A reachable endpoint for an exposed container port. Mirrors {@code ExposedPortEndpoint} in
 * {@code sandbox/session.ts}; unknown extra fields are preserved in {@code extra} so a round trip
 * through the session state does not drop provider-specific data.
 */
public record ExposedPortEndpoint(
    String host,
    int port,
    Boolean tls,
    String query,
    String protocol,
    String url,
    Map<String, Object> extra
) {

    public ExposedPortEndpoint {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("exposed port endpoint host must not be blank");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("exposed port endpoint port out of range: " + port);
        }
        extra = extra == null ? Map.of() : Map.copyOf(extra);
    }

    public ExposedPortEndpoint(String host, int port) {
        this(host, port, null, null, null, null, Map.of());
    }

    public ExposedPortEndpoint(String host, int port, Boolean tls, String query) {
        this(host, port, tls, query, null, null, Map.of());
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("host", host);
        json.put("port", port);
        if (tls != null) {
            json.put("tls", tls);
        }
        if (query != null) {
            json.put("query", query);
        }
        if (protocol != null) {
            json.put("protocol", protocol);
        }
        if (url != null) {
            json.put("url", url);
        }
        extra.forEach(json::putIfAbsent);
        return json;
    }

    public static ExposedPortEndpoint fromJson(Map<String, Object> json) {
        if (json == null) {
            throw new IllegalArgumentException("exposed port endpoint must be an object");
        }
        Object host = json.get("host");
        Object port = json.get("port");
        if (!(host instanceof String hostText) || hostText.isBlank()) {
            throw new IllegalArgumentException("exposed port endpoint requires a host");
        }
        if (!(port instanceof Number portNumber)) {
            throw new IllegalArgumentException("exposed port endpoint requires a numeric port");
        }
        Map<String, Object> extra = new LinkedHashMap<>(json);
        extra.remove("host");
        extra.remove("port");
        extra.remove("tls");
        extra.remove("query");
        extra.remove("protocol");
        extra.remove("url");
        return new ExposedPortEndpoint(
            hostText,
            portNumber.intValue(),
            json.get("tls") instanceof Boolean tls ? tls : null,
            json.get("query") instanceof String query ? query : null,
            json.get("protocol") instanceof String protocol ? protocol : null,
            json.get("url") instanceof String url ? url : null,
            extra
        );
    }
}
