package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class LocalShellRunnerTest {
    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    @Test
    void runsCommandAndCapturesStdout() {
        LocalShellRunner runner = new LocalShellRunner();
        ShellResult result = runner.run(new ShellAction(List.of("echo hello")));
        assertEquals(1, result.output().size());
        ShellOutputResult output = result.output().get(0);
        assertEquals(new ShellCallOutcome.Exit(0), output.outcome());
        assertTrue(output.stdout().contains("hello"), "stdout was: " + output.stdout());
    }

    @Test
    void runsMultipleCommandsInOrder() {
        LocalShellRunner runner = new LocalShellRunner();
        ShellResult result = runner.run(new ShellAction(List.of("echo one", "echo two")));
        assertEquals(2, result.output().size());
        assertTrue(result.output().get(0).stdout().contains("one"));
        assertTrue(result.output().get(1).stdout().contains("two"));
    }

    @Test
    void truncatesOutputToLimit() {
        LocalShellRunner runner = new LocalShellRunner();
        ShellResult result = runner.run(new ShellAction(List.of("echo hello"), null, 5));
        ShellOutputResult output = result.output().get(0);
        assertTrue(output.stdout().length() <= 5, "stdout was: " + output.stdout());
        assertEquals(5, result.maxOutputLength());
    }

    @Test
    void timesOutLongRunningCommand() {
        String longCommand = isWindows() ? "ping -n 3 127.0.0.1" : "sleep 2";
        LocalShellRunner runner = new LocalShellRunner();
        ShellResult result = runner.run(new ShellAction(List.of(longCommand), 100, null));
        assertEquals(new ShellCallOutcome.Timeout(), result.output().get(0).outcome());
    }

    @Test
    void emptyCommandsYieldEmptyResult() {
        LocalShellRunner runner = new LocalShellRunner();
        ShellResult result = runner.run(new ShellAction(List.of()));
        assertEquals(0, result.output().size());
    }
}
