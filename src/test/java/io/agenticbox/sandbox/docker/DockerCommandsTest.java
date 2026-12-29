package io.agenticbox.sandbox.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Argv shapes for the docker CLI; runs without a daemon. */
class DockerCommandsTest {

    @Test
    void resumeHelpersAddressContainersExplicitly() {
        assertEquals(List.of("inspect", "--format", "{{.State.Running}}", "abc"), DockerCommands.inspect("abc"));
        assertEquals(List.of("start", "abc"), DockerCommands.start("abc"));
        assertEquals(List.of("ps", "-a", "--filter", "label=io.agenticbox.sandbox=true", "--format", "{{.Id}}"),
                DockerCommands.listByLabel("io.agenticbox.sandbox=true"));
    }

    @Test
    void runContainerMountsWorkspaceAndKeepsAlive() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("io.agenticbox.sandbox", "true");

        var argv = DockerCommands.runContainer("python:3.14-slim", "agenticbox-sandbox-abcd1234",
                "/tmp/ws", labels, "none", List.of(8080), "1000:1000", Map.of("KEY", "value"));

        assertEquals(List.of("run", "-d", "--name", "agenticbox-sandbox-abcd1234"), argv.subList(0, 4));
        assertTrue(argv.contains("--label"));
        assertTrue(argv.contains("io.agenticbox.sandbox=true"));
        assertEquals("/workspace",
                argv.get(argv.indexOf("-w") + 1));
        assertEquals("/tmp/ws:/workspace", argv.get(argv.indexOf("-v") + 1));
        assertEquals("none", argv.get(argv.indexOf("--network") + 1));
        assertEquals("127.0.0.1::8080", argv.get(argv.indexOf("-p") + 1));
        assertEquals("1000:1000", argv.get(argv.indexOf("--user") + 1));
        assertEquals("KEY=value", argv.get(argv.indexOf("-e") + 1));
        assertEquals("python:3.14-slim", argv.get(argv.size() - 4));
        assertEquals(DockerCommands.DEFAULT_CONTAINER_COMMAND, argv.get(argv.size() - 1));
    }

    @Test
    void runContainerOmitsOptionalFlags() {
        var argv = DockerCommands.runContainer("alpine:3", "name", "/ws", Map.of(), null, List.of(), null, null);
        assertTrue(!argv.contains("--network"));
        assertTrue(!argv.contains("-p"));
        assertTrue(!argv.contains("--user"));
        assertEquals("alpine:3", argv.get(argv.size() - 4));
    }

    @Test
    void execUsesLoginShellAndOptionalStdin() {
        var argv = DockerCommands.exec("container", "/workspace", "1000:1000", "echo hi", true);
        assertEquals(List.of("exec", "-i", "-u", "1000:1000", "-w", "/workspace", "container",
                "/bin/sh", "-lc", "echo hi"), argv);
    }

    @Test
    void execOmitsUserAndWorkdirWhenUnset() {
        var argv = DockerCommands.exec("c", null, null, "true", false);
        assertEquals(List.of("exec", "c", "/bin/sh", "-lc", "true"), argv);
    }

    @Test
    void removeAndInspectAreStable() {
        assertEquals(List.of("rm", "-f", "abc"), DockerCommands.remove("abc"));
        assertEquals(List.of("inspect", "--format", "{{.State.Running}}", "abc"),
                DockerCommands.inspect("abc"));
    }
}
