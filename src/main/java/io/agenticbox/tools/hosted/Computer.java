package io.agenticbox.tools.hosted;

import java.util.List;

/**
 * Host interface for a computer environment used by the agent, mirroring
 * {@code Computer} in src/computer.ts. A provider/agent wires a concrete
 * implementation (local desktop automation, a hosted computer-use provider,
 * etc.); this port only defines the SPI and does not ship an adapter.
 */
public interface Computer {
    /** Optional display environment metadata, required for preview wire formats. */
    enum Environment { MAC, WINDOWS, UBUNTU, BROWSER }

    /** Mouse buttons accepted by {@link ComputerAction.Click}. */
    enum Button { LEFT, RIGHT, WHEEL, BACK, FORWARD }

    /** Optional display environment metadata. */
    default Environment environment() {
        return null;
    }

    /** Optional display dimensions metadata ({@code [width, height]}). */
    default Dimensions dimensions() {
        return null;
    }

    /** Optional per-run initialization. */
    default void initRun(RunContext runContext) {
    }

    String screenshot(RunContext runContext);

    void click(int x, int y, Button button, RunContext runContext);

    void doubleClick(int x, int y, RunContext runContext);

    void scroll(int x, int y, int scrollX, int scrollY, RunContext runContext);

    void type(String text, RunContext runContext);

    void wait(RunContext runContext);

    void move(int x, int y, RunContext runContext);

    void keypress(List<String> keys, RunContext runContext);

    void drag(List<ComputerAction.Point> path, RunContext runContext);

    /** Display dimensions tuple ({@code [width, height]}). */
    record Dimensions(int width, int height) {}
}
