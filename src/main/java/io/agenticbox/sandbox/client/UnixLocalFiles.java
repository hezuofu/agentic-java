package io.agenticbox.sandbox.client;

import io.agenticbox.error.UserError;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Host file access guard for the unix-local backend, mirroring {@code UnixLocalFiles} in
 * {@code sandbox/sandboxes/shared/unixLocalFiles.ts}.
 *
 * <p>The reference runs its filesystem work in a trusted Python 3 worker and serializes capture
 * against live writes with a worker-level lock; {@code 'off'} is rejected outright because the
 * backend never hand-rolls unprotected host access. The JVM port keeps the same policy surface and
 * the same mutual exclusion, but the protection itself is the portable NIO implementation plus
 * {@code WorkspacePathPolicy} checks rather than descriptor-relative syscalls — the reference's
 * native worker has no JVM equivalent, so this class does not pretend to provide one.</p>
 *
 * <p>One guard exists per workspace root, so a create and a later resume of the same workspace
 * serialize against each other instead of taking two independent locks.</p>
 */
public final class UnixLocalFiles {

    private static final ConcurrentHashMap<Path, UnixLocalFiles> BY_WORKSPACE =
            new ConcurrentHashMap<>();

    private final LocalFileIoProtection protection;
    private final ReentrantLock lock = new ReentrantLock();

    private UnixLocalFiles(LocalFileIoProtection protection) {
        this.protection = protection;
    }

    /**
     * Returns the guard for {@code workspaceRoot}, creating it on first use.
     *
     * @param workspaceRoot workspace the sessions share
     * @param protection requested policy; null means the backend default ({@code required})
     * @throws UserError when the policy is {@code off}, which the reference refuses
     */
    public static UnixLocalFiles forWorkspace(Path workspaceRoot, LocalFileIoProtection protection) {
        LocalFileIoProtection resolved = protection == null
                ? LocalFileIoProtection.REQUIRED
                : protection;
        if (resolved == LocalFileIoProtection.OFF) {
            throw new UserError("UnixLocal file I/O protection cannot be disabled. Use a trusted "
                    + "filesystem implementation with descriptor-relative support.");
        }
        Path key = workspaceRoot.toAbsolutePath().normalize();
        return BY_WORKSPACE.compute(key, (path, existing) -> existing != null
                && existing.protection == resolved ? existing : new UnixLocalFiles(resolved));
    }

    /** The policy this guard was created with. */
    public LocalFileIoProtection protection() {
        return protection;
    }

    /** Runs {@code action} with exclusive host file access and returns its result. */
    public <T> T withFileAccess(Supplier<T> action) {
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    /** Runs {@code action} with exclusive host file access. */
    public void withFileAccess(Runnable action) {
        withFileAccess(() -> {
            action.run();
            return null;
        });
    }
}
