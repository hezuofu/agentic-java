package io.agenticbox.sandbox.session;

import io.agenticbox.error.UserError;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Exposed-port helpers mirrored from {@code sandbox/session.ts}.
 *
 * <p>The TS code mutates a session state object ({@code state.exposedPorts[key] = endpoint}); the JVM
 * session state keeps the same record keyed by the string form of the port, so the same map is
 * passed in and returned mutated-but-copied. The message texts are kept verbatim.
 */
public final class ExposedPorts {

    public static final String HTTP = "http";
    public static final String WS = "ws";

    private ExposedPorts() {
    }

    /** Validates a port and returns it unchanged. */
    public static int normalize(int port) {
        if (port < 1 || port > 65_535) {
            throw new UserError("Exposed ports must be integers between 1 and 65535.");
        }
        return port;
    }

    /** State key for a port: the TS code uses {@code String(port)}. */
    public static String stateKey(int port) {
        return Integer.toString(normalize(port));
    }

    /**
     * Records an endpoint under {@code keyPort} and returns the normalized endpoint.
     *
     * <p>Normalization fills {@code tls=false} and {@code query=""} when the caller left them null,
     * exactly as the TS spread-then-default does.
     */
    public static ExposedPortEndpoint recordEndpoint(
        Map<String, ExposedPortEndpoint> ports,
        ExposedPortEndpoint endpoint,
        int keyPort
    ) {
        if (ports == null) {
            throw new IllegalArgumentException("exposed ports map must not be null");
        }
        if (endpoint == null) {
            throw new IllegalArgumentException("exposed port endpoint must not be null");
        }
        ExposedPortEndpoint normalized = new ExposedPortEndpoint(
            endpoint.host(),
            normalize(endpoint.port()),
            endpoint.tls() == null ? Boolean.FALSE : endpoint.tls(),
            endpoint.query() == null ? "" : endpoint.query(),
            endpoint.protocol(),
            endpoint.url(),
            endpoint.extra()
        );
        ports.put(stateKey(keyPort), normalized);
        return normalized;
    }

    public static ExposedPortEndpoint recordEndpoint(
        Map<String, ExposedPortEndpoint> ports, ExposedPortEndpoint endpoint) {
        return recordEndpoint(ports, endpoint, endpoint.port());
    }

    /** Looks up a recorded endpoint; {@code null} when nothing was recorded for that port. */
    public static ExposedPortEndpoint get(Map<String, ExposedPortEndpoint> ports, int port) {
        return ports == null ? null : ports.get(stateKey(port));
    }

    /**
     * Builds a URL for a recorded endpoint.
     *
     * <p>Matches the TS edge cases: an IPv6 literal host is bracketed unless already bracketed, the
     * default port (80/443) is omitted, a trailing slash is always present, and a non-empty query is
     * appended as {@code ?query}.
     */
    public static String urlFor(ExposedPortEndpoint endpoint, String scheme) {
        if (!HTTP.equals(scheme) && !WS.equals(scheme)) {
            throw new UserError("Exposed port URL schemes must be \"http\" or \"ws\".");
        }
        boolean tls = Boolean.TRUE.equals(endpoint.tls());
        String prefix = HTTP.equals(scheme) ? (tls ? "https" : "http") : (tls ? "wss" : "ws");
        int defaultPort = tls ? 443 : 80;
        String host = endpoint.host().contains(":") && !endpoint.host().startsWith("[")
            ? "[" + endpoint.host() + "]"
            : endpoint.host();
        String base = endpoint.port() == defaultPort
            ? prefix + "://" + host + "/"
            : prefix + "://" + host + ":" + endpoint.port() + "/";
        String query = endpoint.query() == null ? "" : endpoint.query();
        return query.isEmpty() ? base : base + "?" + query;
    }

    /** Copies a port map preserving insertion order (helper for state mutation). */
    public static Map<String, ExposedPortEndpoint> copyOf(Map<String, ExposedPortEndpoint> ports) {
        return ports == null ? new LinkedHashMap<>() : new LinkedHashMap<>(ports);
    }
}
