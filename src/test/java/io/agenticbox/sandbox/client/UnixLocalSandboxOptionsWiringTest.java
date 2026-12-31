package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Covers the {@code defaultShell} option and the call-level resume overrides. */
class UnixLocalSandboxOptionsWiringTest {

    @TempDir
    Path tempDir;

    private static boolean windows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    @Test
    void usesConfiguredDefaultShell() throws Exception {
        assumeFalse(windows(), "needs a POSIX shell wrapper");
        Path wrapper = tempDir.resolve("marker-shell.sh");
        Files.writeString(wrapper, "#!/bin/sh\necho MARKER\n");
        Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwxr-xr-x"));

        UnixLocalSandbox sandbox = UnixLocalSandbox.builder(tempDir, Manifest.create())
                .defaultShell(wrapper.toString())
                .build();
        SandboxExecResult result = sandbox.execCommand(ExecCommandArgs.builder("ignored").build());
        assertTrue(result.output().contains("MARKER"), result.output());
        sandbox.close();
    }

    @Test
    void resumeArgsWithoutOverridesKeepClientLimits() {
        SandboxSessionStateEnvelope state =
                SandboxSessionStateEnvelope.of("unix_local", Map.of(), Map.of());
        SandboxResumeClient.ResumeArgs plain =
                new SandboxResumeClient.ResumeArgs(state, Manifest.create());
        assertNull(plain.archiveLimits());
        assertNull(plain.clientOptions());

        SandboxArchiveLimits limits = SandboxArchiveLimits.builder().build();
        UnixLocalSandboxClientOptions clientOptions = UnixLocalSandboxClientOptions.builder()
                .defaultShell("/bin/bash")
                .build();
        SandboxResumeClient.ResumeArgs explicit =
                new SandboxResumeClient.ResumeArgs(state, Manifest.create(), limits, clientOptions);
        assertSame(limits, explicit.archiveLimits());
        assertEquals("/bin/bash",
                ((UnixLocalSandboxClientOptions) explicit.clientOptions()).defaultShell());
    }

    @Test
    void resumeUsesClientDefaultShell() throws Exception {
        assumeFalse(windows(), "needs a POSIX shell wrapper");
        Path wrapper = tempDir.resolve("resume-shell.sh");
        Files.writeString(wrapper, "#!/bin/sh\necho RESUMED\n");
        Files.setPosixFilePermissions(wrapper, PosixFilePermissions.fromString("rwxr-xr-x"));

        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().defaultShell(wrapper.toString()).build());
        UnixLocalSandboxClient.CreatedSession created =
                client.createWithState(SandboxClientCreateArgs.of(Manifest.create()));
        SandboxExecResult result = created.session()
                .execCommand(ExecCommandArgs.builder("ignored").build());
        assertTrue(result.output().contains("RESUMED"), result.output());
        created.session().close();

        SandboxExecResult resumedResult = client.resume(created.state())
                .execCommand(ExecCommandArgs.builder("ignored").build());
        assertTrue(resumedResult.output().contains("RESUMED"), resumedResult.output());
    }
}
