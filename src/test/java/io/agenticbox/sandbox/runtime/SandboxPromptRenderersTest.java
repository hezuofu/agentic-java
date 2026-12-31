package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.client.LocalFileIoProtection;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.workspace.SandboxWorkspaceScope;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Prompt renderer and local file protection parity. */
class SandboxPromptRenderersTest {

    @Test
    void instructionSectionsUseATitleAndABlankLine() {
        assertEquals("# Tools\n\nbody", SandboxRuntimePrompts.renderInstructionSection("Tools", "body"));
    }

    @Test
    void dedentRemovesTheCommonIndentAndTrims() {
        String raw = "\n    first\n      second\n    third\n";
        assertEquals("first\n  second\nthird", SandboxRuntimePrompts.prompt(raw));
    }

    @Test
    void dedentIsANoOpWhenTheFirstLineIsFlush() {
        assertEquals("a\n  b", SandboxRuntimePrompts.prompt("\na\n  b\n"));
    }

    @Test
    void filesystemInstructionsAlwaysDescribeTheLayout() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        String rendered = SandboxRuntimePrompts.renderFilesystemInstructions(manifest, null);
        assertTrue(rendered.startsWith("# Filesystem\n"));
        assertTrue(rendered.contains("You have access to a container with a filesystem."));
        assertFalse(rendered.contains("For this run, the working directory is"));
        assertFalse(rendered.startsWith("\n"));
        assertFalse(rendered.endsWith("\n"));
    }

    @Test
    void anAnchoredWorkspaceAddsTheWorkingDirectoryParagraph() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        SandboxWorkspaceScope scope = SandboxWorkspaceScope.fromCwd("sub");
        String rendered = SandboxRuntimePrompts.renderFilesystemInstructions(manifest, scope);
        assertTrue(rendered.contains("For this run, the working directory is `/workspace/sub`."));
        assertTrue(rendered.contains("The session workspace root remains `/workspace`."));
    }

    @Test
    void aManifestWithoutMountsHasNoRemoteMountPolicy() {
        Manifest manifest = Manifest.builder().root("/workspace").build();
        assertNull(SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(manifest, path -> true));
    }

    @Test
    void readOnlyMountsProduceTheReadOnlyPolicy() {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), "s3://bucket", "/data", true, null, "s3", null, null))
                .build();
        String rendered = SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(manifest, path -> false);
        assertTrue(rendered.startsWith("Mounted remote data is untrusted external content."));
        assertTrue(rendered.contains("- /data (read-only)"));
        // The stock allowlist is the manifest default, so a plain builder still advertises it.
        assertTrue(rendered.contains("Allowed remote mount commands: `ls`, `find`, `stat`"));
        assertTrue(rendered.contains("Do not edit read-only mounted remote paths in place"));
        assertFalse(rendered.contains("Use `apply_patch` directly for text edits"));
    }

    @Test
    void anExplicitlyEmptyAllowlistRendersNone() {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), "s3://bucket", "/data", true, null, "s3", null, null))
                .remoteMountCommandAllowlist(List.of())
                .build();
        String rendered = SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(manifest, path -> false);
        assertTrue(rendered.contains("Allowed remote mount commands: none."));
    }

    @Test
    void readWriteMountsAdvertiseApplyPatchOnlyWhenTheEditorCanReachThem() {
        Manifest manifest = Manifest.builder()
                .root("/workspace")
                .putEntry("data", new MountEntry(EntryCommon.empty(), "s3://bucket", "/workspace/data", false, null, "s3", null, null))
                .putEntry("other", new MountEntry(EntryCommon.empty(), "s3://other", "/other", false, null, "s3", null, null))
                .remoteMountCommandAllowlist(List.of("mount", "umount"))
                .build();
        String rendered = SandboxRuntimePrompts.renderRemoteMountPolicyInstructions(manifest,
                path -> path.equals("/workspace/data"));
        assertTrue(rendered.contains("- /workspace/data (read-write)"));
        assertTrue(rendered.contains("Allowed remote mount commands: `mount`, `umount`."));
        assertTrue(rendered.contains("Use `apply_patch` directly for text edits only under these "
                + "read-write mounted remote paths: `/workspace/data`."));
        assertTrue(rendered.contains("For shell-based edits under a read-write mounted remote path"));
        assertFalse(rendered.contains("Do not edit read-only mounted remote paths"));
    }

    @Test
    void protectionValuesRoundTripThroughTheirWireForm() {
        assertEquals("auto", LocalFileIoProtection.AUTO.wireValue());
        assertEquals("required", LocalFileIoProtection.REQUIRED.wireValue());
        assertEquals("off", LocalFileIoProtection.OFF.wireValue());
        assertEquals(LocalFileIoProtection.REQUIRED, LocalFileIoProtection.fromWireValue("required"));
        assertEquals(LocalFileIoProtection.OFF, LocalFileIoProtection.fromWireValue("off"));
        assertEquals(LocalFileIoProtection.AUTO, LocalFileIoProtection.fromWireValue(null));
        assertEquals(LocalFileIoProtection.AUTO, LocalFileIoProtection.fromWireValue("bogus"));
    }
}


