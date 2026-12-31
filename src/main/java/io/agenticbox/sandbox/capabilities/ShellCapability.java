package io.agenticbox.sandbox.capabilities;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.runtime.SandboxSpans;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxPtySession;
import io.agenticbox.sandbox.shared.SandboxOutput;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.WriteStdinArgs;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.SpanData;
import io.agenticbox.tracing.Trace;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Shell capability, mirroring {@code ShellCapability} in
 * {@code src/sandbox/capabilities/shell.ts}.
 *
 * <p>Contributes {@code exec_command}, and {@code write_stdin} whenever the bound session
 * implements {@link SandboxPtySession}. The reference additionally requires {@code supportsPty()},
 * which is always true for its node-pty backend; the JVM port exposes the tool on method presence
 * alone so a backend that polls non-tty background sessions (which report {@code sessionId} without
 * claiming a terminal) can still be driven. Executions are wrapped in
 * {@code sandbox.exec} / {@code sandbox.write_stdin} spans; the exit code is copied onto the span
 * payload afterwards, the same "record after the fact" shape the reference's
 * {@code withShellExitSpan} produces.</p>
 */
public class ShellCapability extends Capability {

    /** The capability type string. */
    public static final String TYPE = "shell";

    /** Default {@code exec_command} yield window, in milliseconds. */
    public static final long DEFAULT_EXEC_YIELD_TIME_MS = 10_000L;

    /** Default {@code write_stdin} yield window, in milliseconds. */
    public static final long DEFAULT_WRITE_STDIN_YIELD_TIME_MS = 250L;

    /** Extra instructions the shell capability contributes to the sandboxed agent. */
    public static final String SHELL_INSTRUCTIONS = String.join("\n",
            "When using the shell:",
            "- Use `exec_command` for shell execution.",
            "- If available, use `write_stdin` to interact with or poll running sessions.",
            "- To interrupt a long-running process via `write_stdin`, start it with `tty=true` and "
                    + "send Ctrl-C (`\\u0003`).",
            "- Prefer `rg` and `rg --files` for text/file discovery when available.",
            "- Avoid using Python scripts just to print large file chunks.");

    /** Message used when the bound session cannot execute commands. */
    public static final String MISSING_EXEC_MESSAGE =
            "Shell sandbox sessions must provide execCommand().";

    private final ShellArgs args;

    public ShellCapability() {
        this(ShellArgs.DEFAULT);
    }

    public ShellCapability(ShellArgs args) {
        this.args = args == null ? ShellArgs.DEFAULT : args;
    }

    /** Factory mirroring {@code shell(args)}. */
    public static ShellCapability shell() {
        return new ShellCapability();
    }

    /** Factory mirroring {@code shell(args)}. */
    public static ShellCapability shell(ShellArgs args) {
        return new ShellCapability(args);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** The configuration this capability was built with. */
    public ShellArgs args() {
        return args;
    }

    @Override
    public Capability copy() {
        return new ShellCapability(args);
    }

    @Override
    public List<Object> tools() {
        SandboxSession session = requireBoundSession();
        List<Object> tools = new ArrayList<>();
        tools.add(execCommandTool(session));
        if (session instanceof SandboxPtySession pty) {
            tools.add(writeStdinTool(pty));
        }
        return args.configure(tools);
    }

    @Override
    public String instructions(Manifest manifest) {
        return SHELL_INSTRUCTIONS;
    }

    // ------------------------------------------------------------------
    // exec_command
    // ------------------------------------------------------------------

    private Agent.Tool execCommandTool(SandboxSession session) {
        Model.ToolSpec spec = new Model.ToolSpec(
                "exec_command",
                "Runs a command in a PTY, returning output or a session ID for ongoing interaction.",
                Agent.json(execCommandParameters()));
        return new Agent.Tool(spec, (context, arguments) -> {
            String cmd = arguments.path("cmd").asText("");
            if (cmd.isEmpty()) {
                throw new UserError("exec_command requires a non-empty cmd.");
            }
            String workdir = textOrNull(arguments, "workdir");
            String shell = textOrNull(arguments, "shell");
            boolean login = booleanOrDefault(arguments, "login", true);
            boolean tty = booleanOrDefault(arguments, "tty", false);
            long yieldTime = longOrDefault(arguments, "yield_time_ms", DEFAULT_EXEC_YIELD_TIME_MS);
            Integer maxOutputTokens = integerOrNull(arguments, "max_output_tokens");
            String effectiveWorkdir = workdir == null || workspaceScope() == null
                    ? workdir
                    : workspaceScope().anchor(workdir);

            Map<String, Object> spanData = new LinkedHashMap<>();
            spanData.put("cmd", cmd);
            if (effectiveWorkdir != null) {
                spanData.put("workdir", effectiveWorkdir);
            }
            if (shell != null) {
                spanData.put("shell", shell);
            }
            spanData.put("login", login);
            spanData.put("tty", tty);
            if (runAs() != null) {
                spanData.put("run_as", runAs());
            }

            return new com.fasterxml.jackson.databind.node.TextNode(
                    this.<String>withSandboxSpan("sandbox.exec", spanData, span -> {
                ExecCommandArgs execArgs = ExecCommandArgs.builder(cmd)
                        .workdir(effectiveWorkdir)
                        .shell(shell)
                        .login(login)
                        .tty(tty)
                        .yieldTimeMs(yieldTime)
                        .maxOutputTokens(maxOutputTokens)
                        .runAs(runAs())
                        .build();
                SandboxExecResult result = session.execCommand(execArgs);
                recordExitCode(span, result);
                return SandboxOutput.formatExecResponse(new SandboxOutput.ExecResponseArgs(
                        result.output(), result.wallTimeSeconds(), result.sessionId(),
                        result.exitCode(), result.originalTokenCount()));
            }));
        }, null, null, null, null, null);
    }

    private static Map<String, Object> execCommandParameters() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("cmd", Map.of(
                "type", "string",
                "minLength", 1,
                "description", "Shell command to execute."));
        properties.put("workdir", Map.of(
                "type", "string",
                "description", "Optional working directory to run the command in; defaults to the "
                        + "turn cwd."));
        properties.put("shell", Map.of(
                "type", "string",
                "description", "Shell binary to launch. Defaults to the user's default shell."));
        properties.put("login", Map.of(
                "type", "boolean",
                "default", true,
                "description", "Whether to run the shell with -l/-i semantics. Defaults to true."));
        properties.put("tty", Map.of(
                "type", "boolean",
                "default", false,
                "description", "Whether to allocate a TTY for the command. Defaults to false "
                        + "(plain pipes); set to true to open a PTY and access TTY process."));
        properties.put("yield_time_ms", Map.of(
                "type", "integer",
                "minimum", 0,
                "default", DEFAULT_EXEC_YIELD_TIME_MS,
                "description", "How long to wait (in milliseconds) for output before yielding."));
        properties.put("max_output_tokens", Map.of(
                "type", "integer",
                "minimum", 1,
                "description", "Maximum number of tokens to return. Excess output will be "
                        + "truncated."));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("cmd"));
        schema.put("additionalProperties", false);
        return schema;
    }

    // ------------------------------------------------------------------
    // write_stdin
    // ------------------------------------------------------------------

    private Agent.Tool writeStdinTool(SandboxPtySession pty) {
        Model.ToolSpec spec = new Model.ToolSpec(
                "write_stdin",
                "Writes characters to an existing unified exec session and returns recent output.",
                Agent.json(writeStdinParameters()));
        return new Agent.Tool(spec, (context, arguments) -> {
            long sessionId = arguments.path("session_id").asLong(0L);
            String chars = arguments.hasNonNull("chars") ? arguments.get("chars").asText() : "";
            long yieldTime = longOrDefault(arguments, "yield_time_ms",
                    DEFAULT_WRITE_STDIN_YIELD_TIME_MS);
            Integer maxOutputTokens = integerOrNull(arguments, "max_output_tokens");
            Map<String, Object> spanData = Map.of("session_id", sessionId);
            return new com.fasterxml.jackson.databind.node.TextNode(
                    this.<String>withSandboxSpan("sandbox.write_stdin", spanData, span -> {
                String output = pty.writeStdin(new WriteStdinArgs(sessionId, chars,
                        Math.toIntExact(yieldTime), maxOutputTokens));
                return output == null ? "" : output;
            }));
        }, null, null, null, null, null);
    }

    private static Map<String, Object> writeStdinParameters() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("session_id", Map.of(
                "type", "integer",
                "description", "Identifier of the running unified exec session."));
        properties.put("chars", Map.of(
                "type", "string",
                "default", "",
                "description", "Bytes to write to stdin (may be empty to poll)."));
        properties.put("yield_time_ms", Map.of(
                "type", "integer",
                "minimum", 0,
                "default", DEFAULT_WRITE_STDIN_YIELD_TIME_MS,
                "description", "How long to wait (in milliseconds) for output before yielding."));
        properties.put("max_output_tokens", Map.of(
                "type", "integer",
                "minimum", 1,
                "description", "Maximum number of tokens to return. Excess output will be "
                        + "truncated."));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("session_id"));
        schema.put("additionalProperties", false);
        return schema;
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    /**
     * Copies the exit code onto the span payload, mirroring {@code withShellExitSpan}. A processor-
     * owned attribute must never change a completed command's result, so mutation failures are
     * ignored.
     */
    static void recordExitCode(Span<SpanData.CustomSpanData> span, SandboxExecResult result) {
        if (span == null || result == null || result.exitCode() == null) {
            return;
        }
        com.fasterxml.jackson.databind.JsonNode raw =
                span.spanData() != null ? span.spanData().data() : null;
        if (!(raw instanceof ObjectNode node)) {
            return;
        }
        try {
            node.put("exit_code", result.exitCode());
            node.put("process.exit.code", result.exitCode());
        } catch (RuntimeException ignored) {
            // Same rule as the reference: attribute failures do not alter the command result.
        }
    }

    private static String textOrNull(com.fasterxml.jackson.databind.JsonNode arguments, String name) {
        return arguments.hasNonNull(name) ? arguments.get(name).asText() : null;
    }

    private static boolean booleanOrDefault(com.fasterxml.jackson.databind.JsonNode arguments,
                                            String name, boolean fallback) {
        return arguments.hasNonNull(name) ? arguments.get(name).asBoolean(fallback) : fallback;
    }

    private static long longOrDefault(com.fasterxml.jackson.databind.JsonNode arguments,
                                      String name, long fallback) {
        return arguments.hasNonNull(name) ? arguments.get(name).asLong(fallback) : fallback;
    }

    private static Integer integerOrNull(com.fasterxml.jackson.databind.JsonNode arguments,
                                         String name) {
        return arguments.hasNonNull(name) ? arguments.get(name).asInt() : null;
    }

    private <T> T withSandboxSpan(String name, Map<String, Object> data,
                                  Function<Span<SpanData.CustomSpanData>, T> fn) {
        Object parent = tracingParent();
        if (parent instanceof Span<?> span) {
            return SandboxSpans.withSandboxSpan(name, data, fn, span);
        }
        if (parent instanceof Trace trace) {
            return SandboxSpans.withSandboxSpan(name, data, fn, trace);
        }
        return SandboxSpans.withSandboxSpan(name, data, fn);
    }
}


