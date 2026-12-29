package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.error.SandboxInvalidManifestPathError;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnixLocalSandboxTest {

    @TempDir
    Path tempDir;

    private UnixLocalSandbox sandbox() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        return UnixLocalSandbox.builder(tempDir, manifest).build();
    }

    @Test
    void writesAndReadsWithinWorkspace() {
        UnixLocalSandbox sandbox = sandbox();
        byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
        sandbox.writeFile("hello.txt", content);
        assertArrayEquals(content, sandbox.readFile("hello.txt", 0));
        sandbox.close();
    }

    @Test
    void rejectsPathEscapeOnWrite() {
        UnixLocalSandbox sandbox = sandbox();
        assertThrows(SandboxInvalidManifestPathError.class,
                () -> sandbox.writeFile("/etc/escape.txt", new byte[]{1}));
        sandbox.close();
    }

    @Test
    void executesShellCommand() {
        UnixLocalSandbox sandbox = sandbox();
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java")
                .toString();
        String quoted = "\"" + java + "\" -version";
        SandboxExecResult result = sandbox.execCommand(ExecCommandArgs.builder(quoted).build());
        assertTrue(result.output().contains("version"));
        sandbox.close();
    }
}
