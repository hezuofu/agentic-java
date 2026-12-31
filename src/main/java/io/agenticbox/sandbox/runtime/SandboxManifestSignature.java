package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestMountTarget;
import io.agenticbox.sandbox.shared.SandboxEnvironment;
import io.agenticbox.sandbox.shared.StableJson;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Content signature of a manifest. Mirrors {@code getManifestSignature} in
 * {@code sandbox/runtime/manager.ts}.
 *
 * <p>Capability instructions embed a rendered filesystem view, so a manifest edit invalidates any
 * cached prepared agent even when the live session object stays the same. The signature includes the
 * mount credential exposure acknowledgements because they change what the rendered instructions are
 * allowed to say about a mount.</p>
 */
public final class SandboxManifestSignature {

    private SandboxManifestSignature() {}

    /** Stable, order-independent textual signature of {@code manifest}. */
    public static String of(Manifest manifest) {
        if (manifest == null) {
            return "null";
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("version", manifest.version());
        record.put("root", manifest.root());
        record.put("entries", manifest.entries());
        record.put("environment", SandboxEnvironment.serializeManifestEnvironment(manifest));
        record.put("users", manifest.users());
        record.put("groups", manifest.groups());
        record.put("extraPathGrants", manifest.extraPathGrants());
        record.put("remoteMountCommandAllowlist", manifest.remoteMountCommandAllowlist());
        List<Object> mounts = new ArrayList<>();
        for (ManifestMountTarget mount : manifest.mountTargets()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("mountPath", mount.mountPath());
            entry.put("mountScoped",
                manifest.acknowledgesInContainerMountCredentialExposure(mount.mountPath(), "mount_scoped"));
            entry.put("broad",
                manifest.acknowledgesInContainerMountCredentialExposure(mount.mountPath(), "broad"));
            mounts.add(entry);
        }
        record.put("mountCredentialExposure", mounts);
        return StableJson.stringify(record);
    }

    /** Mirrors {@code isDefaultManifest}: a manifest that carries nothing but defaults. */
    public static boolean isDefault(Manifest manifest) {
        return manifest != null && manifest.isDefault();
    }
}
