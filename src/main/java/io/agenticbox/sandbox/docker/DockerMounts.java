package io.agenticbox.sandbox.docker;

import io.agenticbox.sandbox.error.SandboxMountConfigError;
import io.agenticbox.sandbox.path.PosixPath;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Builds the {@code --mount} arguments used when a container is created. Mirrors the mount
 * translation in {@code sandboxes/docker.ts} for path grants, manifest bind mounts and docker
 * volumes; in-container mounts carry no docker argument because they are materialized inside the
 * container filesystem.
 */
public final class DockerMounts {

    private DockerMounts() {}

    /** {@code --mount type=bind,source=…,target=…[,readonly]} */
    public static List<String> bind(String hostPath, String target, boolean readOnly) {
        validateHostPath(hostPath, "bind mount source");
        validateTarget(target);
        StringBuilder spec = new StringBuilder("type=bind,source=")
            .append(hostPath)
            .append(",target=")
            .append(target);
        if (readOnly) {
            spec.append(",readonly");
        }
        return List.of("--mount", spec.toString());
    }

    /** {@code --mount type=volume,source=<name>,target=…[,readonly]} */
    public static List<String> volume(String volumeName, String target, boolean readOnly) {
        validateHostPath(volumeName, "docker volume name");
        validateTarget(target);
        StringBuilder spec = new StringBuilder("type=volume,source=")
            .append(volumeName)
            .append(",target=")
            .append(target);
        if (readOnly) {
            spec.append(",readonly");
        }
        return List.of("--mount", spec.toString());
    }

    /**
     * Translates validated path grants into bind mounts. A grant without a host path is a
     * container-local path and therefore contributes nothing; duplicate targets are rejected
     * because docker would otherwise mount only one of them silently.
     */
    public static List<String> fromPathGrants(List<SandboxPathGrant> grants) {
        if (grants == null || grants.isEmpty()) {
            return List.of();
        }
        List<String> args = new ArrayList<>();
        Set<String> targets = new HashSet<>();
        for (SandboxPathGrant grant : grants) {
            validateTarget(grant.path());
            String normalizedTarget = PosixPath.normalizePosixPath(grant.path());
            if (!targets.add(normalizedTarget)) {
                throw new SandboxMountConfigError(
                    "duplicate sandbox path grant target \"" + normalizedTarget + "\"",
                    null
                );
            }
            if (!grant.hasHostPath()) {
                continue;
            }
            args.addAll(bind(grant.hostPath(), normalizedTarget, grant.readOnly()));
        }
        return List.copyOf(args);
    }

    /** Translates a docker-volume mount strategy into a volume mount argument. */
    public static List<String> fromVolumeStrategy(String volumeName, String target, boolean readOnly) {
        return volume(volumeName, target, readOnly);
    }

    /** True when the strategy must be materialized inside the container instead of bind-mounted. */
    public static boolean isInContainer(String strategyType) {
        return "in_container".equals(strategyType);
    }

    static void validateHostPath(String hostPath, String label) {
        if (hostPath == null || hostPath.isBlank()) {
            throw new SandboxMountConfigError(label + " must not be blank", null);
        }
    }

    static void validateTarget(String target) {
        if (target == null || target.isBlank()) {
            throw new SandboxMountConfigError("mount target must not be blank", null);
        }
        if (PosixPath.hasBackslashPathSeparator(target)) {
            throw new SandboxMountConfigError("mount target must use \"/\" separators: " + target, null);
        }
        if (PosixPath.hasParentPathSegment(target)) {
            throw new SandboxMountConfigError("mount target must not contain parent segments: " + target, null);
        }
        String normalized = PosixPath.normalizePosixPath(target);
        if (!normalized.startsWith("/")) {
            throw new SandboxMountConfigError("mount target must be absolute: " + target, null);
        }
        if ("/".equals(normalized)) {
            throw new SandboxMountConfigError("mount target must not be filesystem root", null);
        }
    }
}
