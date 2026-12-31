package io.agenticbox.mcp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Manages MCP server lifecycle and exposes only connected servers, mirroring
 * the TypeScript {@code MCPServers} manager. It connects every server on
 * {@link #open}, tracks connected/failed servers, optionally drops failed
 * servers from {@link #active()}, supports {@link #reconnect(boolean)} for
 * failed-only or full reconnection, and closes every server on {@link #close()}.
 *
 * <p>Connect/close operations run with configurable timeouts on a daemon
 * executor so a hanging subprocess or endpoint cannot block the application
 * indefinitely. The application still owns the servers: {@code MCPServers}
 * only drives the lifecycle, it never discovers tools or calls them.
 */
public final class MCPServers {
    public static final long DEFAULT_CONNECT_TIMEOUT_MS = 10_000;
    public static final long DEFAULT_CLOSE_TIMEOUT_MS = 10_000;

    private static final ExecutorService LIFECYCLE_EXECUTOR = Executors.newCachedThreadPool(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable runnable) {
            Thread thread = new Thread(runnable, "mcp-lifecycle");
            thread.setDaemon(true);
            return thread;
        }
    });

    private final List<MCPServer> allServers;
    private final Set<MCPServer> connected = new HashSet<>();
    private final List<MCPServer> failedServers = new ArrayList<>();
    private final Map<MCPServer, RuntimeException> errors = new HashMap<>();
    private final Long connectTimeoutMs;
    private final Long closeTimeoutMs;
    private final boolean dropFailed;
    private final boolean strict;
    private final boolean connectInParallel;

    private MCPServers(List<MCPServer> servers, Options options) {
        this.allServers = uniqueServers(servers);
        this.connectTimeoutMs = options.connectTimeoutMs != null
                ? options.connectTimeoutMs
                : DEFAULT_CONNECT_TIMEOUT_MS;
        this.closeTimeoutMs = options.closeTimeoutMs != null
                ? options.closeTimeoutMs
                : DEFAULT_CLOSE_TIMEOUT_MS;
        this.dropFailed = options.dropFailed;
        this.strict = options.strict;
        this.connectInParallel = options.connectInParallel;
    }

    /**
     * Connect every server and return a managed {@code MCPServers}. Servers
     * that fail to connect are recorded in {@link #failed()} instead of
     * failing the whole open (unless {@code strict} is set).
     */
    public static MCPServers open(List<MCPServer> servers, Options options) {
        MCPServers session = new MCPServers(servers, options);
        session.connectAll();
        return session;
    }

    public List<MCPServer> all() {
        return new ArrayList<>(allServers);
    }

    /** Servers currently connected; failed servers are dropped unless {@code dropFailed} is false. */
    public List<MCPServer> active() {
        if (!dropFailed) {
            return new ArrayList<>(allServers);
        }
        List<MCPServer> result = new ArrayList<>();
        for (MCPServer server : allServers) {
            if (connected.contains(server)) {
                result.add(server);
            }
        }
        return result;
    }

    public List<MCPServer> failed() {
        return new ArrayList<>(failedServers);
    }

    /** Per-server connection/close errors seen during the session. */
    public Map<MCPServer, RuntimeException> errors() {
        return new HashMap<>(errors);
    }

    /**
     * Reconnect failed servers only (the default) or every server when
     * {@code failedOnly} is false. Returns the active servers afterwards.
     */
    public List<MCPServer> reconnect(boolean failedOnly) {
        List<MCPServer> targets = failedOnly ? new ArrayList<>(failedServers) : new ArrayList<>(allServers);
        if (!failedOnly) {
            for (MCPServer server : targets) {
                if (!failedServers.contains(server)) {
                    storeFailure(server, closedError(server));
                }
            }
        }
        List<MCPServer> retry = closeServers(targets);
        if (!failedOnly) {
            failedServers.clear();
            errors.clear();
        }
        if (connectInParallel) {
            connectAllParallel(retry);
        } else {
            for (MCPServer server : retry) {
                attemptConnect(server);
            }
        }
        return active();
    }

    /** Close every server (reverse order) and refresh active state. */
    public void close() {
        List<MCPServer> reversed = new ArrayList<>(allServers);
        Collections.reverse(reversed);
        for (MCPServer server : reversed) {
            closeServer(server);
        }
    }

    private void connectAll() {
        failedServers.clear();
        errors.clear();
        if (connectInParallel) {
            connectAllParallel(allServers);
        } else {
            for (MCPServer server : allServers) {
                attemptConnect(server);
            }
        }
    }

    private void connectAllParallel(List<MCPServer> servers) {
        List<Future<?>> futures = new ArrayList<>();
        for (MCPServer server : servers) {
            futures.add(LIFECYCLE_EXECUTOR.submit(() -> attemptConnect(server)));
        }
        for (Future<?> future : futures) {
            try {
                future.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new MCPServerException("MCP server connection interrupted", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new MCPServerException("MCP server connection failed", cause);
            }
        }
    }

    private void attemptConnect(MCPServer server) {
        try {
            runWithTimeout(server::connect, connectTimeoutMs,
                    timeoutError("connect", server, connectTimeoutMs));
            connected.add(server);
            failedServers.remove(server);
            errors.remove(server);
        } catch (RuntimeException e) {
            storeFailure(server, e);
            if (strict) {
                throw e;
            }
        }
    }

    private boolean closeServer(MCPServer server) {
        try {
            runWithTimeout(server::close, closeTimeoutMs,
                    timeoutError("close", server, closeTimeoutMs));
            return true;
        } catch (RuntimeException e) {
            errors.put(server, e);
            return false;
        } finally {
            connected.remove(server);
        }
    }

    private List<MCPServer> closeServers(List<MCPServer> servers) {
        List<MCPServer> reversed = new ArrayList<>(servers);
        Collections.reverse(reversed);
        Set<MCPServer> closed = new HashSet<>();
        for (MCPServer server : reversed) {
            if (closeServer(server)) {
                closed.add(server);
            }
        }
        List<MCPServer> result = new ArrayList<>();
        for (MCPServer server : servers) {
            if (closed.contains(server)) {
                result.add(server);
            }
        }
        return result;
    }

    private void storeFailure(MCPServer server, RuntimeException error) {
        if (!failedServers.contains(server)) {
            failedServers.add(server);
        }
        errors.put(server, error);
    }

    private static void runWithTimeout(Runnable task, Long timeoutMs, RuntimeException timeoutError) {
        if (timeoutMs == null || timeoutMs <= 0) {
            task.run();
            return;
        }
        Future<?> future = LIFECYCLE_EXECUTOR.submit(task);
        try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw timeoutError;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw new MCPServerException("MCP server operation interrupted", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new MCPServerException("MCP server operation failed", cause);
        }
    }

    private static RuntimeException timeoutError(String action, MCPServer server, Long timeoutMs) {
        return new MCPServerException("MCP server " + action + " timed out after " + timeoutMs
                + "ms for '" + McpLogging.getMcpServerExternalName(server.name()) + "'");
    }

    private static RuntimeException closedError(MCPServer server) {
        return new MCPServerException("MCP server '"
                + McpLogging.getMcpServerExternalName(server.name()) + "' is closed.");
    }

    private static List<MCPServer> uniqueServers(List<MCPServer> servers) {
        Set<MCPServer> seen = new HashSet<>();
        List<MCPServer> result = new ArrayList<>();
        for (MCPServer server : servers) {
            if (seen.add(server)) {
                result.add(server);
            }
        }
        return result;
    }

    /** Options for {@link MCPServers}. Defaults mirror the TypeScript manager. */
    public static final class Options {
        public Long connectTimeoutMs;
        public Long closeTimeoutMs;
        public boolean dropFailed = true;
        public boolean strict;
        public boolean connectInParallel;

        public Options connectTimeoutMs(Long value) {
            this.connectTimeoutMs = value;
            return this;
        }

        public Options closeTimeoutMs(Long value) {
            this.closeTimeoutMs = value;
            return this;
        }

        public Options dropFailed(boolean value) {
            this.dropFailed = value;
            return this;
        }

        public Options strict(boolean value) {
            this.strict = value;
            return this;
        }

        public Options connectInParallel(boolean value) {
            this.connectInParallel = value;
            return this;
        }
    }
}
