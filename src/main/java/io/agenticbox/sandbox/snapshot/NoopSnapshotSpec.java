package io.agenticbox.sandbox.snapshot;

/** A snapshot spec that disables snapshotting. Mirrors {@code NoopSnapshotSpec}. */
public final class NoopSnapshotSpec implements LocalSandboxSnapshotSpec {
    private static final NoopSnapshotSpec INSTANCE = new NoopSnapshotSpec();

    private NoopSnapshotSpec() {}

    public static NoopSnapshotSpec instance() {
        return INSTANCE;
    }

    @Override
    public String type() {
        return "noop";
    }

    public static boolean isNoop(SnapshotSpec spec) {
        return spec != null && "noop".equals(spec.type());
    }
}
