package io.agenticbox.sandbox.process;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class RunProcessTest {

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String javaBinary() {
        String name = windows() ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", name).toString();
    }

    @Test
    void capturesSeparateStreams() {
        SandboxProcessResult result = RunProcess.run(javaBinary(), List.of("-version"),
                RunSandboxProcessOptions.builder().build());
        assertEquals(0, result.status());
        assertTrue(result.stderr().contains("version"));
        assertTrue(result.stdout().isEmpty());
    }

    @Test
    void truncatesOutputOverLimit() {
        SandboxProcessResult result = RunProcess.run(javaBinary(),
                List.of("-XshowSettings:properties", "-version"),
                RunSandboxProcessOptions.builder().maxOutputBytes(128L).build());
        assertTrue(result.stderr().length() <= 128);
    }

    @Test
    void timesOutLongRunningProcess() {
        List<String> command = windows()
                ? List.of("ping", "-n", "5", "127.0.0.1")
                : List.of("sleep", "5");
        SandboxProcessResult result = RunProcess.run(command.get(0), command.subList(1, command.size()),
                RunSandboxProcessOptions.builder().timeoutMs(200L).build());
        assertTrue(result.timedOut());
    }
}
