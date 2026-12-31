package io.agenticbox.mcp;

import io.agenticbox.error.UserError;
import io.agenticbox.utils.ToolNames;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Server-qualified MCP public naming. Mirrors the TypeScript
 * {@code includeServerInToolNames} algorithm, including URL redaction,
 * SHA-1 shortening, reserved names, and deterministic collision resolution.
 */
public final class MCPToolNames {
    public static final int MAX_FUNCTION_NAME_LENGTH = 64;
    private static final int HASH_LENGTH = 8;
    private static final List<String> URL_NAME_PREFIXES = List.of("sse: ", "streamable-http: ");
    private static final String INVALID_URL_DERIVED_NAME = "<redacted endpoint>";

    private MCPToolNames() {}

    /** One server's filtered tools. Tool indexes are local to this batch. */
    public record ToolBatch(String serverName, int serverIndex, List<String> toolNames) {
        public ToolBatch {
            toolNames = List.copyOf(toolNames);
        }
    }

    /** Coordinates of a tool in the original server/tool iteration. */
    public record ToolKey(int serverIndex, int toolIndex) {}

    /** Returns the external (credential/query/fragment-redacted) server name. */
    public static String externalServerName(String name) {
        if (name == null) {
            return null;
        }
        String prefix = URL_NAME_PREFIXES.stream().filter(name::startsWith).findFirst().orElse(null);
        String candidate = prefix == null ? name : name.substring(prefix.length());
        EndpointRedaction info = endpointRedaction(candidate);
        if (info == null) {
            // A credential-free http(s) endpoint keeps its exact spelling, as the reference does.
            return name;
        }
        if (info.sensitive()) {
            return (prefix == null ? "" : prefix) + info.baseUrl();
        }
        return invalidOrOriginal(name, candidate, prefix);
    }

    /**
     * Classification of one endpoint string, mirroring {@code getEndpointRedactionInfo} in
     * {@code mcpLogging.ts}:
     *
     * @return {@code null} for a valid credential-free http(s) URL (nothing to redact),
     *     {@code sensitive=true} with the redacted origin plus path when the URL carries
     *     credentials, a query string or a fragment, and {@code sensitive=false} when the string is
     *     not an absolute http(s) URL
     */
    static EndpointRedaction endpointRedaction(String candidate) {
        if (candidate == null) {
            return new EndpointRedaction(false, null);
        }
        URI uri;
        try {
            uri = new URI(candidate);
        } catch (Exception invalid) {
            return new EndpointRedaction(false, null);
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            return new EndpointRedaction(false, null);
        }
        String host = uri.getHost();
        // A URL such as `https://user:password@` parses without a host: the reference treats it as
        // an invalid endpoint, never as a host it could print.
        if (host == null || host.isEmpty() || uri.getRawAuthority() == null) {
            return new EndpointRedaction(false, null);
        }
        boolean credentials = uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty();
        boolean query = uri.getRawQuery() != null && !uri.getRawQuery().isEmpty();
        boolean fragment = uri.getRawFragment() != null && !uri.getRawFragment().isEmpty();
        if (!credentials && !query && !fragment) {
            return null;
        }
        int port = uri.getPort();
        boolean defaultPort = port == -1
                || (port == 80 && scheme.equalsIgnoreCase("http"))
                || (port == 443 && scheme.equalsIgnoreCase("https"));
        String authority = host.toLowerCase(java.util.Locale.ROOT)
                + (defaultPort ? "" : ":" + port);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        return new EndpointRedaction(true,
                scheme.toLowerCase(java.util.Locale.ROOT) + "://" + authority + path);
    }

    /**
     * Outcome of {@link #endpointRedaction}.
     *
     * @param sensitive whether the endpoint carried material that must not be printed
     * @param baseUrl credential-free form of a sensitive endpoint, else null
     */
    record EndpointRedaction(boolean sensitive, String baseUrl) {}

    private static String invalidOrOriginal(String original, String candidate, String prefix) {
        if (prefix != null) return prefix + INVALID_URL_DERIVED_NAME;
        if (candidate.stripLeading().regionMatches(true, 0, "http://", 0, 7)
                || candidate.stripLeading().regionMatches(true, 0, "https://", 0, 8)) {
            return INVALID_URL_DERIVED_NAME;
        }
        return original;
    }

    public static String prefixedBaseName(String serverName, String toolName) {
        return "mcp_" + safePart(serverName, "server") + "__" + safePart(toolName, "tool");
    }

    private static String safePart(String value, String fallback) {
        StringBuilder safe = new StringBuilder(value.length());
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            boolean allowed = character <= 127
                    && ((character >= 'A' && character <= 'Z')
                    || (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_' || character == '-');
            safe.append(allowed ? character : '_');
        }
        int start = 0;
        int end = safe.length();
        while (start < end && (safe.charAt(start) == '_' || safe.charAt(start) == '-')) start++;
        while (end > start && (safe.charAt(end - 1) == '_' || safe.charAt(end - 1) == '-')) end--;
        String result = safe.substring(start, end);
        return result.isEmpty() ? fallback : result;
    }

    private static String shorten(String baseName, String seed, boolean forceHash) {
        if (!forceHash && baseName.length() <= MAX_FUNCTION_NAME_LENGTH) return baseName;
        String suffix = "_" + sha1(seed).substring(0, HASH_LENGTH);
        int stemLength = MAX_FUNCTION_NAME_LENGTH - suffix.length();
        String stem = baseName.substring(0, Math.min(stemLength, baseName.length()))
                .replaceAll("[_-]+$", "");
        if (stem.isEmpty()) stem = "mcp";
        return stem + suffix;
    }

    private static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-1 is unavailable", impossible);
        }
    }

    /** Computes the public name for every selected tool, keyed by batch coordinates. */
    public static Map<ToolKey, String> assignPrefixedNames(List<ToolBatch> batches,
                                                           Set<String> reservedNames) {
        Set<String> reserved = reservedNames == null ? Set.of() : Set.copyOf(reservedNames);
        Map<String, Integer> baseNameCounts = new HashMap<>();
        for (ToolBatch batch : batches) {
            String serverName = externalServerName(batch.serverName());
            for (String toolName : batch.toolNames()) {
                String publicName = ToolNames.toFunctionToolName(prefixedBaseName(serverName, toolName));
                baseNameCounts.merge(publicName, 1, Integer::sum);
            }
        }

        record Candidate(ToolKey key, String baseName, String seed, String initialName,
                         int serverIndex, int toolIndex) {}
        var candidates = new ArrayList<Candidate>();
        Map<String, String> rawServerNamesBySeed = new HashMap<>();
        for (ToolBatch batch : batches) {
            String serverName = externalServerName(batch.serverName());
            for (int toolIndex = 0; toolIndex < batch.toolNames().size(); toolIndex++) {
                String toolName = batch.toolNames().get(toolIndex);
                String baseName = prefixedBaseName(serverName, toolName);
                String seed = serverName + '\0' + toolName;
                String previous = rawServerNamesBySeed.get(seed);
                if (previous != null && !previous.equals(batch.serverName())) {
                    throw new UserError("MCP server names are indistinguishable after URL redaction for tool '"
                            + toolName + "': '" + serverName + "'. Configure unique safe server names when "
                            + "includeServerInToolNames is enabled.");
                }
                rawServerNamesBySeed.put(seed, batch.serverName());
                String functionName = ToolNames.toFunctionToolName(baseName);
                boolean forceHash = baseNameCounts.getOrDefault(functionName, 0) > 1
                        || reserved.contains(functionName);
                candidates.add(new Candidate(new ToolKey(batch.serverIndex(), toolIndex), baseName, seed,
                        shorten(baseName, seed, forceHash), batch.serverIndex(), toolIndex));
            }
        }

        candidates.sort(Comparator.comparing(Candidate::initialName)
                .thenComparing(Candidate::seed)
                .thenComparingInt(Candidate::serverIndex)
                .thenComparingInt(Candidate::toolIndex));
        Set<String> usedNames = new HashSet<>(reserved);
        Map<ToolKey, String> overrides = new HashMap<>();
        for (Candidate candidate : candidates) {
            String publicName = candidate.initialName();
            int collisionIndex = 1;
            while (usedNames.contains(ToolNames.toFunctionToolName(publicName))) {
                publicName = shorten(candidate.baseName(),
                        candidate.seed() + '\0' + collisionIndex, true);
                collisionIndex++;
            }
            usedNames.add(ToolNames.toFunctionToolName(publicName));
            overrides.put(candidate.key(), publicName);
        }
        return Map.copyOf(overrides);
    }
}
