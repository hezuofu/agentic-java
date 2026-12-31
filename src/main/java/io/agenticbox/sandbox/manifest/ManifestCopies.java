package io.agenticbox.sandbox.manifest;

import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Deep copies of manifests. Mirrors {@code cloneManifest} from {@code sandbox/manifest.ts}: entries,
 * environment, users, groups, extra path grants, the remote mount command allowlist, and the
 * in-container mount credential exposure policy are all detached from the source.
 */
public final class ManifestCopies {

    private ManifestCopies() {}

    /** Returns a detached copy of {@code manifest}; null stays null. */
    public static Manifest cloneManifest(Manifest manifest) {
        if (manifest == null) {
            return null;
        }
        List<SandboxPathGrantInit> grants = new ArrayList<>();
        for (SandboxPathGrant grant : manifest.extraPathGrants()) {
            grants.add(SandboxPathGrantInit.from(grant));
        }
        List<SandboxUser> users = new ArrayList<>();
        for (SandboxUser user : manifest.users()) {
            users.add(SandboxUser.builder(user.name())
                    .uid(user.uid())
                    .gid(user.gid())
                    .description(user.description())
                    .build());
        }
        List<SandboxGroup> groups = new ArrayList<>();
        for (SandboxGroup group : manifest.groups()) {
            List<SandboxUser> members = new ArrayList<>();
            for (SandboxUser member : group.users()) {
                members.add(SandboxUser.builder(member.name())
                        .uid(member.uid())
                        .gid(member.gid())
                        .description(member.description())
                        .build());
            }
            groups.add(SandboxGroup.builder(group.name())
                    .gid(group.gid())
                    .description(group.description())
                    .users(members)
                    .build());
        }

        Manifest copy = Manifest.builder()
                .version(manifest.version())
                .root(manifest.root())
                .entries(new LinkedHashMap<>(manifest.entries()))
                .environment(new LinkedHashMap<>(manifest.environment()))
                .users(users)
                .groups(groups)
                .extraPathGrants(grants)
                .remoteMountCommandAllowlist(new ArrayList<>(manifest.remoteMountCommandAllowlist()))
                .build();

        java.util.Map<String, Set<String>> policy = manifest.inContainerMountCredentialExposurePolicy();
        if (policy != null && !policy.isEmpty()) {
            java.util.Map<String, Set<String>> detached = new LinkedHashMap<>();
            for (java.util.Map.Entry<String, Set<String>> entry : policy.entrySet()) {
                detached.put(entry.getKey(), new LinkedHashSet<>(entry.getValue()));
            }
            copy.replaceInContainerMountCredentialExposurePolicy(detached);
        }
        return copy;
    }
}
