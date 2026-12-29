package io.agenticbox.json;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.Map;

/** Local JSON Pointer helpers used by schema processing and run-state recovery. */
public final class JsonPointers {
    private JsonPointers() {}

    public static JsonNode resolve(JsonNode root, String reference) {
        if (root == null || reference == null || !reference.startsWith("#")) return null;
        if ("#".equals(reference)) return root;

        final String pointer;
        try {
            // decodeURIComponent leaves '+' untouched; URLDecoder would turn it into a space.
            pointer = URLDecoder.decode(reference.substring(1).replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return null;
        }
        if (!pointer.startsWith("/")) return null;

        JsonNode current = root;
        String[] tokens = pointer.substring(1).split("/", -1);
        for (String rawToken : tokens) {
            if (!hasValidEscapes(rawToken)) return null;
            String token = rawToken.replace("~1", "/").replace("~0", "~");
            if (current.isObject()) {
                current = current.get(token);
            } else if (current.isArray()) {
                if (!isArrayIndex(token)) return null;
                int index;
                try {
                    index = Integer.parseInt(token);
                } catch (NumberFormatException ex) {
                    return null;
                }
                if (index < 0 || index >= current.size()) return null;
                current = current.get(index);
            } else {
                return null;
            }
            if (current == null) return null;
        }
        return current;
    }

    public static void assertPhysicalDepth(JsonNode root, int maxDepth) {
        if (maxDepth < 1) throw new IllegalArgumentException("maxDepth must be positive");
        if (root == null || !root.isContainerNode()) return;

        Deque<DepthNode> pending = new ArrayDeque<>();
        Map<JsonNode, Integer> visitedDepths = new IdentityHashMap<>();
        pending.push(new DepthNode(root, 1));

        while (!pending.isEmpty()) {
            DepthNode entry = pending.pop();
            if (entry.depth() > maxDepth) throw new JsonSchemaDepthException();
            Integer previousDepth = visitedDepths.get(entry.node());
            if (previousDepth != null && previousDepth >= entry.depth()) continue;
            visitedDepths.put(entry.node(), entry.depth());

            entry.node().forEach(child -> {
                if (child.isContainerNode()) {
                    pending.push(new DepthNode(child, entry.depth() + 1));
                }
            });
        }
    }

    private static boolean hasValidEscapes(String token) {
        for (int i = 0; i < token.length(); i++) {
            if (token.charAt(i) != '~') continue;
            if (i + 1 >= token.length()) return false;
            char next = token.charAt(i + 1);
            if (next != '0' && next != '1') return false;
            i++;
        }
        return true;
    }

    private static boolean isArrayIndex(String token) {
        if (token.isEmpty()) return false;
        if (token.length() > 1 && token.charAt(0) == '0') return false;
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private record DepthNode(JsonNode node, int depth) {}
}
