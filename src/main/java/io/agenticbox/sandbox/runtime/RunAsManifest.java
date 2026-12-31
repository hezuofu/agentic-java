package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxGroup;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrant;
import io.agenticbox.sandbox.pathgrants.SandboxPathGrantInit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Run-as user helpers for sandbox manifests. Mirrors {@code sandbox/runtime/runAsManifest.ts}.
 */
public final class RunAsManifest {

    private RunAsManifest() {}

    /**
     * Resolves a run-as selector to a user name. Mirrors {@code sandboxRunAsName(runAs)}: a string is
     * trimmed, a {@link SandboxUser} contributes its name, and null stays null.
     *
     * @param runAs a {@link String}, a {@link SandboxUser}, or null (the TS {@code string | SandboxUser
     *     | undefined} union)
     */
    public static String sandboxRunAsName(Object runAs) {
        if (runAs == null) {
            return null;
        }
        if (runAs instanceof String name) {
            return name.trim();
        }
        if (runAs instanceof SandboxUser user) {
            return user.name();
        }
        throw new IllegalArgumentException(
                "runAs must be a String, a SandboxUser, or null; got "
                        + runAs.getClass().getName());
    }

    /**
     * Returns {@code manifest} with the run-as user added. Mirrors
     * {@code manifestWithRunAsUser(manifest, runAs)}.
     *
     * <p>When the selector is empty, or the user already exists directly or through a group, the
     * original manifest is returned unchanged rather than a copy.</p>
     */
    public static Manifest manifestWithRunAsUser(Manifest manifest, Object runAs) {
        if (manifest == null) {
            throw new IllegalArgumentException("manifest must not be null");
        }
        String runAsName = sandboxRunAsName(runAs);
        if (runAsName == null || runAsName.isEmpty() || manifestHasUser(manifest, runAsName)) {
            return manifest;
        }

        Map<String, Environment> environment = new LinkedHashMap<>(manifest.environment());
        List<SandboxUser> users = new ArrayList<>(manifest.users());
        users.add(SandboxUser.builder(runAsName).build());
        List<SandboxPathGrantInit> grants = new ArrayList<>();
        for (SandboxPathGrant grant : manifest.extraPathGrants()) {
            grants.add(SandboxPathGrantInit.from(grant));
        }

        Manifest updated = Manifest.builder()
                .version(manifest.version())
                .root(manifest.root())
                .entries(new LinkedHashMap<>(manifest.entries()))
                .environment(environment)
                .users(users)
                .groups(new ArrayList<>(manifest.groups()))
                .extraPathGrants(grants)
                .remoteMountCommandAllowlist(new ArrayList<>(manifest.remoteMountCommandAllowlist()))
                .build();
        copyManifestMountCredentialExposurePolicy(updated, manifest);
        return updated;
    }

    /** True when a user with {@code name} exists directly or inside a group. */
    public static boolean manifestHasUser(Manifest manifest, String name) {
        if (manifest == null || name == null) {
            return false;
        }
        for (SandboxUser user : manifest.users()) {
            if (name.equals(user.name())) {
                return true;
            }
        }
        for (SandboxGroup group : manifest.groups()) {
            for (SandboxUser user : group.users()) {
                if (name.equals(user.name())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Copies the in-container mount credential exposure policy, mirroring the reference's
     * {@code copyManifestMountCredentialExposurePolicy}.
     */
    private static void copyManifestMountCredentialExposurePolicy(Manifest target, Manifest source) {
        Map<String, java.util.Set<String>> policy = source.inContainerMountCredentialExposurePolicy();
        if (policy == null || policy.isEmpty()) {
            return;
        }
        target.replaceInContainerMountCredentialExposurePolicy(new LinkedHashMap<>(policy));
    }
}
