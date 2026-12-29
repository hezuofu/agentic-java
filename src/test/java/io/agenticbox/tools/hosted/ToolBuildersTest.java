package io.agenticbox.tools.hosted;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import java.util.List;
import org.junit.jupiter.api.Test;

class ToolBuildersTest {
    private static final Computer NOOP_COMPUTER = new Computer() {
        @Override public String screenshot(RunContext runContext) { return ""; }
        @Override public void click(int x, int y, Button button, RunContext runContext) { }
        @Override public void doubleClick(int x, int y, RunContext runContext) { }
        @Override public void scroll(int x, int y, int scrollX, int scrollY, RunContext runContext) { }
        @Override public void type(String text, RunContext runContext) { }
        @Override public void wait(RunContext runContext) { }
        @Override public void move(int x, int y, RunContext runContext) { }
        @Override public void keypress(List<String> keys, RunContext runContext) { }
        @Override public void drag(List<ComputerAction.Point> path, RunContext runContext) { }
    };

    private static final Shell NOOP_SHELL = action -> new ShellResult(List.of());

    private static final Editor NOOP_EDITOR = new Editor() {
        @Override public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile o, EditorInvocationContext c) { return null; }
        @Override public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile o, EditorInvocationContext c) { return null; }
        @Override public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile o, EditorInvocationContext c) { return null; }
    };

    @Test
    void computerToolDefaults() {
        ComputerTool tool = ComputerTool.computerTool(NOOP_COMPUTER);
        assertEquals("computer", tool.type());
        assertEquals("computer_use_preview", tool.name());
        assertFalse(tool.needsApproval().requiresApproval(null, new ComputerAction.Screenshot(), null));
    }

    @Test
    void computerToolRequiresComputer() {
        assertThrows(UserError.class,
                () -> ComputerTool.computerTool(ComputerToolOptions.builder().build()));
    }

    @Test
    void computerToolHonorsNeedsApproval() {
        ComputerTool tool = ComputerTool.computerTool(ComputerToolOptions.builder()
                .computer(NOOP_COMPUTER).needsApproval(true).build());
        assertTrue(tool.needsApproval().requiresApproval(null, new ComputerAction.Move(1, 1), null));
    }

    @Test
    void shellToolLocalDefaults() {
        ShellTool tool = ShellTool.shellTool(ShellToolOptions.builder().shell(NOOP_SHELL).build());
        assertEquals("shell", tool.name());
        assertEquals("shell", tool.type());
        assertFalse(tool.isHosted());
        assertEquals(NOOP_SHELL, tool.requireShell());
    }

    @Test
    void shellToolLocalRequiresShell() {
        assertThrows(UserError.class,
                () -> ShellTool.shellTool(ShellToolOptions.builder().build()));
    }

    @Test
    void shellToolHostedRejectsShell() {
        assertThrows(UserError.class,
                () -> ShellTool.shellTool(ShellToolOptions.builder()
                        .environment(new ShellToolEnvironment.ContainerReference("abc"))
                        .shell(NOOP_SHELL).build()));
    }

    @Test
    void shellToolHostedRejectsNeedsApproval() {
        assertThrows(UserError.class,
                () -> ShellTool.shellTool(ShellToolOptions.builder()
                        .environment(new ShellToolEnvironment.ContainerReference("abc"))
                        .needsApproval(true).build()));
    }

    @Test
    void shellToolHostedFailsExplicitlyOnRequireShell() {
        ShellTool tool = ShellTool.shellTool(ShellToolOptions.builder()
                .environment(new ShellToolEnvironment.ContainerReference("abc")).build());
        assertTrue(tool.isHosted());
        assertThrows(UnsupportedHostedFeatureException.class, tool::requireShell);
    }

    @Test
    void shellToolRejectsDuplicateAllowedCallers() {
        assertThrows(UserError.class,
                () -> ShellTool.shellTool(ShellToolOptions.builder()
                        .shell(NOOP_SHELL)
                        .allowedCallers(List.of(ToolAllowedCaller.DIRECT, ToolAllowedCaller.DIRECT))
                        .build()));
    }

    @Test
    void applyPatchToolDefaults() {
        ApplyPatchTool tool = ApplyPatchTool.applyPatchTool(
                ApplyPatchToolOptions.builder().editor(NOOP_EDITOR).build());
        assertEquals("apply_patch", tool.name());
        assertEquals("apply_patch", tool.type());
        assertFalse(tool.needsApproval().requiresApproval(null, new ApplyPatchOperation.DeleteFile("x"), null));
    }

    @Test
    void applyPatchToolRequiresEditor() {
        assertThrows(UserError.class,
                () -> ApplyPatchTool.applyPatchTool(ApplyPatchToolOptions.builder().build()));
    }
}
