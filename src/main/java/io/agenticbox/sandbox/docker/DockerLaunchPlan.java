package io.agenticbox.sandbox.docker;

import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.LocalDirEntry;
import io.agenticbox.sandbox.entries.LocalFileEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.entries.MountStrategy;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.path.PosixPath;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plans a container launch: labels (including the SDK-owned ones), {@code --mount} arguments, and the
 * full {@code docker run} argv. Kept pure so the launch can be asserted without a daemon; the client
 * only executes the argv this returns.
 *
 * <p>This closes the gap where {@link DockerLabels}, {@link DockerFingerprints} and
 * {@link DockerMounts} existed but were never fed into {@code docker run}: the container is now
 * labelled with the ownership marker, a session identity, and the mount-authority fingerprint, so a
 * container can be found and revalidated later.
 */
public final class DockerLaunchPlan {

    /** Default label value for the ownership marker. */
    public static final String OWNERSHIP_VALUE = "true";

    private final Map<String, String> labels;
    private final List<String> mountArguments;
    private final List<String> argv;
    private final String sessionIdentity;
    private final String mountAuthorityFingerprint;

    private DockerLaunchPlan(Map<String, String> labels, List<String> mountArguments, List<String> argv,
                             String sessionIdentity, String mountAuthorityFingerprint) {
        this.labels = labels;
        this.mountArguments = mountArguments;
        this.argv = argv;
        this.sessionIdentity = sessionIdentity;
        this.mountAuthorityFingerprint = mountAuthorityFingerprint;
    }

    public Map<String, String> labels() {
        return labels;
    }

    public List<String> mountArguments() {
        return mountArguments;
    }

    public List<String> argv() {
        return argv;
    }

    public String sessionIdentity() {
        return sessionIdentity;
    }

    public String mountAuthorityFingerprint() {
        return mountAuthorityFingerprint;
    }

    /**
     * Plans a launch.
     *
     * @param manifest manifest whose local bind mounts are materialized; may be null
     * @param grants path grants to bind-mount; may be null
     * @param containerName name for {@code docker run --name}
     * @param workspaceHostPath host directory bound at {@code /workspace}
     */
    public static DockerLaunchPlan plan(DockerSandboxClientOptions options, String containerName,
                                        String workspaceHostPath, Manifest manifest,
                                        List<SandboxPathGrant> grants) {
        DockerSandboxClientOptions effective = options == null
            ? DockerSandboxClientOptions.builder().build()
            : options;
        Map<String, String> userLabels = DockerLabels.normalize(effective.labels(),
            "Docker sandbox client options");

        List<String> mountArgs = new ArrayList<>();
        List<Map<String, Object>> pathGrantMounts = new ArrayList<>();
        List<Map<String, Object>> manifestBindMounts = new ArrayList<>();
        List<Map<String, Object>> mountedManifestEntries = new ArrayList<>();

        if (grants != null) {
            mountArgs.addAll(DockerMounts.fromPathGrants(grants));
            for (SandboxPathGrant grant : grants) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("target", PosixPath.normalizePosixPath(grant.path()));
                item.put("source", grant.hasHostPath() ? grant.hostPath() : null);
                item.put("readOnly", grant.readOnly());
                pathGrantMounts.add(item);
            }
        }
        mountArgs.addAll(manifestMountArguments(manifest, manifestBindMounts, mountedManifestEntries));

        Map<String, Object> workspaceMount = new LinkedHashMap<>();
        workspaceMount.put("type", "bind");
        workspaceMount.put("source", workspaceHostPath);
        workspaceMount.put("target", DockerCommands.MANIFEST_ROOT);

        String fingerprint = DockerFingerprints.mountAuthorityFingerprint(
            workspaceHostPath,
            workspaceMount,
            pathGrantMounts,
            manifestBindMounts,
            userRecords(manifest),
            groupRecords(manifest),
            mountedManifestEntries);
        String identity = sessionIdentity(fingerprint);

        Map<String, String> labels = new LinkedHashMap<>(userLabels);
        labels.put(DockerLabels.OWNERSHIP_LABEL, OWNERSHIP_VALUE);
        labels.put(DockerLabels.SESSION_IDENTITY_LABEL, identity);
        labels.put(DockerLabels.MOUNT_AUTHORITY_FINGERPRINT_LABEL, fingerprint);

        List<String> argv = new ArrayList<>(DockerCommands.runContainer(
            effective.image(), containerName, workspaceHostPath, labels, effective.networkMode(),
            effective.exposedPorts(), effective.defaultUser(), null));
        // Mounts are inserted right after the workspace bind so the argument order stays predictable:
        // docker run -d --name X [labels] -v ws:/workspace --mount ... -w /workspace ...
        int insertAt = insertIndexForMounts(argv);
        argv.addAll(insertAt, mountArgs);
        return new DockerLaunchPlan(Map.copyOf(labels), List.copyOf(mountArgs), List.copyOf(argv),
            identity, fingerprint);
    }

    private static int insertIndexForMounts(List<String> argv) {
        for (int index = 0; index < argv.size() - 1; index++) {
            if ("-v".equals(argv.get(index))) {
                return index + 2;
            }
        }
        return argv.size();
    }

    /**
     * Bind mounts declared by the manifest: {@code local_dir}/{@code local_file} entries and generic
     * mounts using the {@code local_bind} strategy. In-container and docker-volume mounts contribute no
     * docker argument.
     */
    private static List<String> manifestMountArguments(Manifest manifest,
                                                      List<Map<String, Object>> manifestBindMounts,
                                                      List<Map<String, Object>> mountedManifestEntries) {
        if (manifest == null) {
            return List.of();
        }
        List<String> args = new ArrayList<>();
        for (ManifestMountTarget target : manifest.mountTargets()) {
            Entry entry = target.entry();
            if (!(entry instanceof MountEntry mount)) {
                continue;
            }
            MountStrategy strategy = mount.mountStrategy();
            String strategyType = strategy == null ? null : strategy.type();
            if (!"local_bind".equals(strategyType) || mount.source() == null) {
                continue;
            }
            args.addAll(DockerMounts.bind(mount.source(), target.mountPath(), Boolean.TRUE.equals(mount.readOnly())));
            manifestBindMounts.add(bindRecord(mount.source(), target.mountPath()));
            mountedManifestEntries.add(entryRecord(target.logicalPath(), target.mountPath(), entry.type()));
        }
        for (Map.Entry<String, Entry> entry : manifest.entries().entrySet()) {
            Entry value = entry.getValue();
            String hostPath = null;
            if (value instanceof LocalDirEntry localDir) {
                hostPath = localDir.src();
            } else if (value instanceof LocalFileEntry localFile) {
                hostPath = localFile.src();
            }
            if (hostPath == null) {
                continue;
            }
            String target = PosixPath.normalizePosixPath(manifest.root() + "/" + entry.getKey());
            args.addAll(DockerMounts.bind(hostPath, target, false));
            manifestBindMounts.add(bindRecord(hostPath, target));
            mountedManifestEntries.add(entryRecord(entry.getKey(), target, value.type()));
        }
        return args;
    }

    private static Map<String, Object> bindRecord(String source, String target) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("source", source);
        record.put("target", target);
        return record;
    }

    private static Map<String, Object> entryRecord(String logicalPath, String mountPath, String type) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("logicalPath", logicalPath);
        record.put("mountPath", mountPath);
        record.put("type", type);
        return record;
    }

    private static List<Map<String, Object>> userRecords(Manifest manifest) {
        if (manifest == null) {
            return List.of();
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (SandboxUser user : manifest.users()) {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("name", user.name());
            if (user.uid() != null) {
                record.put("uid", user.uid());
            }
            if (user.gid() != null) {
                record.put("gid", user.gid());
            }
            records.add(record);
        }
        return records;
    }

    private static List<Map<String, Object>> groupRecords(Manifest manifest) {
        if (manifest == null) {
            return List.of();
        }
        List<Map<String, Object>> records = new ArrayList<>();
        for (SandboxGroup group : manifest.groups()) {
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("name", group.name());
            if (group.gid() != null) {
                record.put("gid", group.gid());
            }
            records.add(record);
        }
        return records;
    }

    /** Stable short identity for the session, derived from the mount-authority fingerprint. */
    static String sessionIdentity(String mountAuthorityFingerprint) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(mountAuthorityFingerprint.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int index = 0; index < 8; index++) {
                hex.append(String.format("%02x", hash[index]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
