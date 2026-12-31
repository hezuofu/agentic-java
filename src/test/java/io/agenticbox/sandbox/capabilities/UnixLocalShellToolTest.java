package io.agenticbox.sandbox.capabilities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.Agent;
import io.agenticbox.sandbox.client.UnixLocalSandbox;
import io.agenticbox.sandbox.manifest.Manifest;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end drives the shell tools over a real unix-local session, so the envelope text the model
 * sees and the background-session handoff are both covered by one path.
 */
class UnixLocalShellToolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern SESSION_ID = Pattern.compile("session ID (\\d+)");

    @TempDir
    Path workspace;

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static JsonNode run(Agent.Tool tool, String arguments) throws Exception {
        return tool.handler().run(new Agent.Context("run", "agent", "call", null),
                MAPPER.readTree(arguments));
    }

    @Test
    void execCommandTextCarriesExitCodeAndOutput() throws Exception {
        UnixLocalSandbox sandbox = UnixLocalSandbox.builder(workspace, Manifest.create()).build();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(sandbox);
        Agent.Tool tool = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));

        String text = run(tool, "{\"cmd\": \"echo hello-from-tool\"}").asText();
        assertTrue(text.contains("Chunk ID: "), text);
        assertTrue(text.contains("Wall time: "), text);
        assertTrue(text.contains("Process exited with code 0"), text);
        assertTrue(text.contains("hello-from-tool"), text);
        sandbox.close();
    }

    @Test
    void backgroundCommandHandsASessionIdToWriteStdin() throws Exception {
        UnixLocalSandbox sandbox = UnixLocalSandbox.builder(workspace, Manifest.create()).build();
        ShellCapability capability = ShellCapability.shell();
        capability.bind(sandbox);
        Agent.Tool exec = assertInstanceOf(Agent.Tool.class, capability.tools().get(0));
        Agent.Tool write = assertInstanceOf(Agent.Tool.class, capability.tools().get(1));
        assertEquals("write_stdin", write.spec().name());

        String cmd = windows()
                ? "powershell -NoProfile -Command \"Start-Sleep -Milliseconds 600; 'bg-marker'\""
                : "sleep 0.6; echo bg-marker";
        String started = run(exec,
                MAPPER.writeValueAsString(java.util.Map.of("cmd", cmd, "yield_time_ms", 80)))
                .asText();
        assertTrue(started.contains("Process running with session ID"), started);

        Matcher matcher = SESSION_ID.matcher(started);
        assertTrue(matcher.find(), started);
        String sessionId = matcher.group(1);
        assertNotNull(sessionId);

        String polled = run(write, "{\"session_id\": " + sessionId + ", \"yield_time_ms\": 4000}")
                .asText();
        assertTrue(polled.contains("bg-marker"), polled);
        sandbox.close();
    }
}
