package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.memory.MemoryStore;
import io.agenticbox.sandbox.memory.SandboxMemoryLayout;

/**
 * Arguments for the memory capability, mirroring {@code MemoryArgs} in
 * {@code src/sandbox/capabilities/memory.ts}.
 *
 * <p>TypeScript models {@code read} and {@code generate} as {@code boolean | config | null}, so
 * both stay {@link Object} here. Accepted values:</p>
 *
 * <ul>
 *   <li>{@code null} — the caller said nothing (defaults apply)</li>
 *   <li>{@link Boolean#FALSE} — the side is disabled</li>
 *   <li>{@link Boolean#TRUE} — the side is enabled with defaults</li>
 *   <li>{@code read}: {@link io.agenticbox.sandbox.memory.SandboxMemoryReadConfig} or a
 *       {@code Map} with {@code enabled} / {@code liveUpdate}</li>
 *   <li>{@code generate}: {@link io.agenticbox.sandbox.memory.SandboxMemoryGenerateConfig} or a
 *       {@code Map} carrying the camelCase generate keys</li>
 * </ul>
 *
 * @param layout normalized layout, or {@code null} for the defaults
 * @param directory deprecated alias for {@code layout.memoriesDir}
 */
public record MemoryArgs(
    Object read,
    Object generate,
    SandboxMemoryLayout layout,
    String directory,
    MemoryStore store
) {

    /** Nothing configured; constructing a capability from this fails like the reference does. */
    public static final MemoryArgs DEFAULT = new MemoryArgs(null, null, null, null, null);

    public static MemoryArgs defaults() {
        return DEFAULT;
    }

    /** Reads memory with live updates, no generation. */
    public static MemoryArgs readOnly() {
        return new MemoryArgs(Boolean.TRUE, null, null, null, null);
    }

    /** Reads memory with live updates and generates it with the defaults. */
    public static MemoryArgs readAndGenerate() {
        return new MemoryArgs(Boolean.TRUE, Boolean.TRUE, null, null, null);
    }

    public MemoryArgs withRead(Object read) {
        return new MemoryArgs(read, generate, layout, directory, store);
    }

    public MemoryArgs withGenerate(Object generate) {
        return new MemoryArgs(read, generate, layout, directory, store);
    }

    public MemoryArgs withLayout(SandboxMemoryLayout layout) {
        return new MemoryArgs(read, generate, layout, directory, store);
    }

    public MemoryArgs withDirectory(String directory) {
        return new MemoryArgs(read, generate, layout, directory, store);
    }

    public MemoryArgs withStore(MemoryStore store) {
        return new MemoryArgs(read, generate, layout, directory, store);
    }
}
