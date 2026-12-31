package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A minimal in-process MCP server speaking both the legacy HTTP+SSE transport ({@code /sse} plus
 * {@code /message}) and the streamable HTTP transport ({@code /mcp}), exposing one {@code echo}
 * tool. The JDK {@link HttpServer} is used so the tests need no servlet container.
 */
final class McpHttpFixture implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<OutputStream> sseStreams = new CopyOnWriteArrayList<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Object sseLock = new Object();

    McpHttpFixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(executor);
        server.createContext("/mcp", this::handleStreamable);
        server.createContext("/sse", this::handleSse);
        server.createContext("/message", this::handleMessage);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Method names the fixture received, in order. */
    List<String> methods() {
        return requests;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        synchronized (sseLock) {
            sseLock.notifyAll();
        }
        for (OutputStream stream : sseStreams) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // The client already closed its side.
            }
        }
        server.stop(0);
        executor.shutdownNow();
    }

    // --- streamable HTTP -------------------------------------------------

    private void handleStreamable(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            JsonNode response = respond(request);
            if (response == null) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            byte[] body = JSON.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    // --- legacy HTTP+SSE --------------------------------------------------

    private void handleSse(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.sendResponseHeaders(200, 0);
        OutputStream out = exchange.getResponseBody();
        sseStreams.add(out);
        try {
            writeEvent(out, "endpoint", "/message?sessionId=fixture-session");
            while (!closed.get()) {
                synchronized (sseLock) {
                    try {
                        sseLock.wait();
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } catch (IOException disconnected) {
            // The client closed the stream; the handler simply ends.
        } finally {
            sseStreams.remove(out);
            exchange.close();
        }
    }

    private void handleMessage(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            JsonNode request = JSON.readTree(exchange.getRequestBody().readAllBytes());
            JsonNode response = respond(request);
            if (response != null) {
                synchronized (sseLock) {
                    for (OutputStream stream : sseStreams) {
                        try {
                            writeEvent(stream, "message", JSON.writeValueAsString(response));
                        } catch (IOException ignored) {
                            // A stream that already disconnected is skipped.
                        }
                    }
                }
            }
            exchange.sendResponseHeaders(202, -1);
        } catch (IOException failure) {
            throw failure;
        }
    }

    private static void writeEvent(OutputStream out, String name, String data) throws IOException {
        synchronized (out) {
            out.write(("event: " + name + "\ndata: " + data + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
    }

    // --- protocol --------------------------------------------------------

    /** Returns the JSON-RPC response, or null for notifications. */
    private JsonNode respond(JsonNode request) throws IOException {
        String method = request.path("method").asText("");
        if (!method.isEmpty()) requests.add(method);
        if (!request.has("id") || request.get("id").isNull()) return null;
        JsonNode id = request.get("id");
        JsonNode result;
        switch (method) {
            case "initialize" -> result = initializeResult(request.path("params"));
            case "tools/list" -> result = JSON.createObjectNode().set("tools", toolsArray());
            case "tools/call" -> result = callResult(request.path("params"));
            case "ping" -> result = JSON.createObjectNode();
            case "resources/list" -> result = JSON.createObjectNode().set("resources", JSON.createArrayNode());
            case "prompts/list" -> result = JSON.createObjectNode().set("prompts", JSON.createArrayNode());
            default -> {
                var error = JSON.createObjectNode();
                error.put("code", -32601);
                error.put("message", "Method not found: " + method);
                var envelope = JSON.createObjectNode();
                envelope.put("jsonrpc", "2.0");
                envelope.set("id", id);
                envelope.set("error", error);
                return envelope;
            }
        }
        var envelope = JSON.createObjectNode();
        envelope.put("jsonrpc", "2.0");
        envelope.set("id", id);
        envelope.set("result", result);
        return envelope;
    }

    private JsonNode initializeResult(JsonNode params) {
        String requested = params.path("protocolVersion").asText("2025-06-18");
        var result = JSON.createObjectNode();
        result.put("protocolVersion", requested);
        result.putObject("capabilities").putObject("tools");
        var info = result.putObject("serverInfo");
        info.put("name", "fixture");
        info.put("version", "1.0.0");
        return result;
    }

    private JsonNode toolsArray() {
        var tools = JSON.createArrayNode();
        var echo = tools.addObject();
        echo.put("name", "echo");
        echo.put("description", "Echoes the provided text");
        var schema = echo.putObject("inputSchema");
        schema.put("type", "object");
        var properties = schema.putObject("properties");
        properties.putObject("text").put("type", "string");
        schema.putArray("required").add("text");
        return tools;
    }

    private JsonNode callResult(JsonNode params) {
        String name = params.path("name").asText("");
        String text = params.path("arguments").path("text").asText("");
        var result = JSON.createObjectNode();
        var content = result.putArray("content");
        if ("echo".equals(name)) {
            content.addObject().put("type", "text").put("text", "echo:" + text);
            result.put("isError", false);
        } else {
            content.addObject().put("type", "text").put("text", "Unknown tool: " + name);
            result.put("isError", true);
        }
        return result;
    }
}
