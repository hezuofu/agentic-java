package io.agenticbox.sandbox.workspace;

/**
 * Resolution flags for {@link WorkspacePathPolicy#resolve}. Mirrors
 * {@code ResolveSandboxPathOptions} from {@code sandbox/workspacePaths.ts}, where {@code forWrite}
 * defaults to false.
 */
public record ResolveSandboxPathOptions(boolean forWrite) {

    public static final ResolveSandboxPathOptions READ = new ResolveSandboxPathOptions(false);

    public static final ResolveSandboxPathOptions WRITE = new ResolveSandboxPathOptions(true);

    public static ResolveSandboxPathOptions of(boolean forWrite) {
        return forWrite ? WRITE : READ;
    }
}
