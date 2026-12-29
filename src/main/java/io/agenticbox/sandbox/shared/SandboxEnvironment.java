package io.agenticbox.sandbox.shared;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.EnvValueReference;
import io.agenticbox.sandbox.manifest.EnvValueReferences;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Environment materialization and persistence. Mirrors {@code src/sandbox/shared/environment.ts}.
 *
 * <p>The rule that makes this file worth having: resolver-backed and ephemeral values never reach
 * persisted state, and persisted values only come back for keys the manifest still declares the same
 * way. Restoring a key the manifest dropped would let an old session inject variables the current
 * configuration no longer authorizes.
 */
public final class SandboxEnvironment {
    private static final Pattern SHELL_ENV_NAME = Pattern.compile("^[A-Za-z_][A-Za-z0-9_]*$");

    private SandboxEnvironment() {
    }

    /** Static (unresolved) values, exactly as the manifest declares them. */
    public static Map<String, String> materializeStaticEnvironment(Manifest manifest) {
        Map<String, String> environment = new LinkedHashMap<>();
        manifest.environment().forEach((key, value) -> environment.put(key, value.value()));
        return environment;
    }

    /** Base environment overlaid with resolved manifest values. */
    public static Map<String, String> materializeEnvironment(Manifest manifest,
                                                             Map<String, String> baseEnvironment) {
        Map<String, String> environment = new LinkedHashMap<>();
        if (baseEnvironment != null) {
            environment.putAll(baseEnvironment);
        }
        manifest.environment().forEach((key, value) -> environment.put(key, value.resolve()));
        return environment;
    }

    /**
     * Keeps runtime edits made on top of {@code previousManifest} and re-applies the static values of
     * {@code nextManifest}, so a manifest change wins while manual edits survive.
     */
    public static Map<String, String> mergeStaticMaterializedEnvironment(Manifest previousManifest,
                                                                        Manifest nextManifest,
                                                                        Map<String, String> current) {
        Map<String, String> previous = materializeStaticEnvironment(previousManifest);
        Map<String, String> delta = runtimeDelta(previous, current);
        Map<String, String> merged = new LinkedHashMap<>(delta);
        merged.putAll(materializeStaticEnvironment(nextManifest));
        return merged;
    }

    /** Resolver-aware variant of {@link #mergeStaticMaterializedEnvironment}. */
    public static Map<String, String> mergeMaterializedEnvironment(Manifest previousManifest,
                                                                  Manifest nextManifest,
                                                                  Map<String, String> current) {
        Map<String, String> previous = materializeEnvironment(previousManifest, Map.of());
        Map<String, String> delta = runtimeDelta(previous, current);
        return materializeEnvironment(nextManifest, delta);
    }

    private static Map<String, String> runtimeDelta(Map<String, String> previous,
                                                    Map<String, String> current) {
        Map<String, String> delta = new LinkedHashMap<>();
        if (current == null) {
            return delta;
        }
        current.forEach((key, value) -> {
            if (!java.util.Objects.equals(previous.get(key), value)) {
                delta.put(key, value);
            }
        });
        return delta;
    }

    /**
     * Serializes manifest environment values as records: {@code {value, ephemeral?, description?}}.
     * Resolver-backed values are serialized as an empty value plus a {@code resolver} marker rather
     * than their resolved text, because the resolved text is runtime authority.
     */
    public static Map<String, Object> serializeManifestEnvironment(Manifest manifest) {
        Map<String, Object> environment = new LinkedHashMap<>();
        manifest.environment().forEach((key, value) -> {
            if (value instanceof EnvValueReference reference) {
                environment.put(key, EnvValueReferences.serialize(reference));
                return;
            }
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("value", value.value());
            if (value.ephemeral()) {
                record.put("ephemeral", true);
            }
            if (value.description() != null && !value.description().isEmpty()) {
                record.put("description", value.description());
            }
            if (value.hasResolver()) {
                record.put("resolver", true);
            }
            environment.put(key, record);
        });
        return environment;
    }

    /**
     * Returns the runtime values worth persisting: keys the manifest keeps, not ephemeral, not
     * resolver-backed, present in the runtime environment. Resolver-backed values are skipped even
     * when present, because they are re-resolved on resume instead of stored.
     */
    public static Map<String, String> serializeRuntimeEnvironmentForPersistence(
            Manifest manifest, Map<String, String> runtimeEnvironment) {
        Map<String, String> persisted = new LinkedHashMap<>();
        if (runtimeEnvironment == null) {
            return persisted;
        }
        manifest.environment().forEach((key, value) -> {
            if (value.ephemeral() || value instanceof EnvValueReference
                || !runtimeEnvironment.containsKey(key)) {
                return;
            }
            String runtimeValue = runtimeEnvironment.get(key);
            if (runtimeValue == null) {
                return;
            }
            // Resolver-backed entries persist the runtime value, like TS: the resolver is what
            // refreshes it, and the stored value is only a fallback for the next resume.
            persisted.put(key, value.hasResolver() ? runtimeValue : value.value());
        });
        return persisted;
    }

    /**
     * Rebuilds a runtime environment from persisted values: static manifest values first, then the
     * persisted values that are still declared and still persistable.
     */
    public static Map<String, String> deserializePersistedEnvironmentForRuntime(
            Manifest manifest, Map<String, String> persisted, Map<String, String> baseEnvironment) {
        Map<String, String> environment = new LinkedHashMap<>();
        if (baseEnvironment != null) {
            environment.putAll(baseEnvironment);
        }
        manifest.environment().forEach((key, value) -> {
            if (!value.ephemeral() && !(value instanceof EnvValueReference)) {
                environment.put(key, value.value());
            }
        });
        if (persisted != null) {
            persisted.forEach((key, value) -> {
                Environment declared = manifest.environment().get(key);
                if (declared == null || declared.ephemeral()
                    || declared instanceof EnvValueReference) {
                    return;
                }
                environment.put(key, value);
            });
        }
        return environment;
    }

    /** Resolves resolver-backed references on top of the persisted environment. */
    public static Map<String, String> rehydratePersistedEnvironmentForRuntime(
            Manifest manifest, Map<String, String> persisted, Map<String, String> baseEnvironment) {
        Map<String, String> environment =
            deserializePersistedEnvironmentForRuntime(manifest, persisted, baseEnvironment);
        environment.putAll(resolveEnvironmentReferences(manifest));
        return environment;
    }

    /** Resolved values of the resolver-backed manifest entries only. */
    public static Map<String, String> resolveEnvironmentReferences(Manifest manifest) {
        Map<String, String> resolved = new LinkedHashMap<>();
        manifest.environment().forEach((key, value) -> {
            if (value.hasResolver()) {
                resolved.put(key, value.resolve());
            }
        });
        return resolved;
    }

    /** Shell-visible names must be POSIX identifiers, so a key cannot smuggle in shell syntax. */
    public static void assertShellEnvironmentName(String name) {
        if (name == null || !SHELL_ENV_NAME.matcher(name).matches()) {
            throw new UserError(
                "Invalid environment variable name \"" + name + "\". Environment names used in shell "
                    + "commands must match " + SHELL_ENV_NAME.pattern() + ".",
                null
            );
        }
    }
}
