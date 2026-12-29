package io.agenticbox.sandbox.snapshot;

import java.util.Map;
import java.util.Optional;

/**
 * A provider-agnostic remote snapshot store. Mirrors {@code RemoteSnapshotStore}.
 *
 * <p>TypeScript passes a single argument object per operation; the positional
 * methods are kept as the primitive form and the {@code *Args} overloads expose
 * the same shapes so callers can stay close to the upstream signatures.</p>
 */
public interface RemoteSnapshotStore {

    SaveResult save(byte[] data, String id, Map<String, Object> metadata);

    LoadResult load(String id);

    default void delete(String id) {
    }

    default boolean exists(String id) {
        return true;
    }

    /** Mirrors {@code save(args: RemoteSnapshotSaveArgs)}. */
    default SaveResult save(RemoteSnapshotSaveArgs args) {
        return save(args.data(), args.id(), args.metadata());
    }

    /** Mirrors {@code load(args: RemoteSnapshotLoadArgs)}. */
    default LoadResult load(RemoteSnapshotLoadArgs args) {
        return load(args.id());
    }

    /** Mirrors {@code delete(args: RemoteSnapshotDeleteArgs)}. */
    default void delete(RemoteSnapshotDeleteArgs args) {
        delete(args.id());
    }

    /** Mirrors {@code exists(args: RemoteSnapshotLoadArgs)}. */
    default boolean exists(RemoteSnapshotLoadArgs args) {
        return exists(args.id());
    }

    record SaveResult(String id, Map<String, Object> metadata) {
    }

    record LoadResult(byte[] data, Optional<Map<String, Object>> metadata) {
    }
}
