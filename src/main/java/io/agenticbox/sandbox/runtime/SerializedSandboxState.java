package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.mount.MountAuthorityAnalyzer;
import io.agenticbox.sandbox.mount.MountCredentialSanitizer;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sandbox runtime state persisted on a run (TS {@code SerializedSandboxState}): the active agent's
 * entry plus every agent key that has a session. This is the data layer the
 * {@code SandboxRuntimeManager} reads and writes; {@link #sanitize()} applies the mount-authority
 * sanitization {@code sanitizeSerializedSandboxState} performs before persistence.
 */
public record SerializedSandboxState(
    String backendId,
    String currentAgentKey,
    String currentAgentName,
    SandboxSessionStateEnvelope sessionState,
    Map<String, SerializedSessionEntry> sessionsByAgent
) {

    public SerializedSandboxState {
        if (backendId == null || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a backendId");
        }
        if (currentAgentKey == null || currentAgentKey.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a currentAgentKey");
        }
        if (sessionState == null) {
            throw new IllegalArgumentException("serialized sandbox state requires a sessionState");
        }
        if (currentAgentName == null) {
            currentAgentName = "";
        }
        sessionsByAgent = sessionsByAgent == null ? Map.of() : Map.copyOf(sessionsByAgent);
    }

    /**
     * Persisted entry for one agent key, mirroring {@code getSerializedSessionEntryForAgent} in
     * {@code runtime/sessionState.ts}. The current agent's entry is synthesized from the state's own
     * fields when {@code sessionsByAgent} does not carry it, so older states that only recorded the
     * current agent are still readable.
     */
    public java.util.Optional<SerializedSessionEntry> entryForAgent(String agentKey) {
        if (agentKey == null) {
            return java.util.Optional.empty();
        }
        SerializedSessionEntry direct = sessionsByAgent.get(agentKey);
        if (direct != null) {
            return java.util.Optional.of(direct);
        }
        if (!agentKey.equals(currentAgentKey)) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new SerializedSessionEntry(
            backendId, currentAgentKey, currentAgentName, sessionState, false, false, false));
    }

    /**
     * Every entry whose backend matches, mirroring {@code getPreviousSerializedSessionsByAgent}: state
     * from another backend is ignored rather than handed to a client that cannot read it.
     */
    public Map<String, SerializedSessionEntry> previousSessionsByAgent(String backendId) {
        Map<String, SerializedSessionEntry> entries = new LinkedHashMap<>(sessionsByAgent);
        if (backendId == null || !backendId.equals(this.backendId)) {
            return Map.of();
        }
        if (currentAgentKey != null && !entries.containsKey(currentAgentKey)) {
            entries.put(currentAgentKey, new SerializedSessionEntry(
                this.backendId, currentAgentKey, currentAgentName, sessionState, false, false, false));
        }
        entries.entrySet().removeIf(item -> !backendId.equals(item.getValue().backendId()));
        return Map.copyOf(entries);
    }

    /**
     * True when at least one entry may be re-adopted after a run, mirroring
     * {@code hasPreservedOwnedSessions} in {@code runtime/sessionState.ts}. Without a preserved entry
     * the runtime has nothing to restore and must start fresh sessions.
     */
    public boolean hasPreservedOwnedSessions() {
        for (SerializedSessionEntry entry : sessionsByAgent.values()) {
            if (entry.preservedOwnedSession()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Flags persisted entries so a later run cannot reuse their live handles, mirroring
     * {@code markSerializedSessionsRequireFreshCreation} in {@code runtime/manager.ts}: the entry stays
     * preserved (owned) but loses live reuse and asks for a fresh creation. Keys without an entry are
     * ignored; the same instance comes back when nothing changed, so callers can compare by identity.
     */
    public SerializedSandboxState withSessionsRequiringFreshCreation(Set<String> agentKeys) {
        if (agentKeys == null || agentKeys.isEmpty() || sessionsByAgent.isEmpty()) {
            return this;
        }
        Map<String, SerializedSessionEntry> updated = new LinkedHashMap<>(sessionsByAgent);
        boolean changed = false;
        for (String agentKey : agentKeys) {
            SerializedSessionEntry entry = updated.get(agentKey);
            if (entry == null) {
                continue;
            }
            if (entry.preservedOwnedSession() && !entry.reuseLiveSession() && entry.requiresFreshCreation()) {
                continue;
            }
            updated.put(agentKey, new SerializedSessionEntry(
                entry.backendId(),
                entry.currentAgentKey(),
                entry.currentAgentName(),
                entry.sessionState(),
                true,
                false,
                true
            ));
            changed = true;
        }
        if (!changed) {
            return this;
        }
        return new SerializedSandboxState(
            backendId, currentAgentKey, currentAgentName, sessionState, updated);
    }

    /**
     * Drops the persisted entries for {@code agentKeys}, mirroring
     * {@code removeClosedSerializedSessions}. Returns empty when the state no longer holds anything
     * worth persisting — the reference sets {@code state._sandbox = undefined} in that case.
     *
     * <p>The state's own current-agent fields are re-pointed at the surviving entry: at the current
     * key when it still exists, otherwise at the first preserved entry when
     * {@code requirePreservedSession} is set, otherwise at the first survivor.</p>
     */
    public java.util.Optional<SerializedSandboxState> withoutSessions(
        Set<String> agentKeys, boolean requirePreservedSession
    ) {
        Map<String, SerializedSessionEntry> remaining = new LinkedHashMap<>(sessionsByAgent);
        if (agentKeys != null) {
            for (String agentKey : agentKeys) {
                remaining.remove(agentKey);
            }
        }
        if (requirePreservedSession
            && remaining.values().stream().noneMatch(SerializedSessionEntry::preservedOwnedSession)) {
            return java.util.Optional.empty();
        }

        SerializedSessionEntry current = remaining.get(currentAgentKey);
        if (current != null) {
            return java.util.Optional.of(new SerializedSandboxState(
                backendId,
                current.currentAgentKey(),
                current.currentAgentName(),
                current.sessionState(),
                remaining));
        }

        SerializedSessionEntry next = null;
        for (SerializedSessionEntry candidate : remaining.values()) {
            if (requirePreservedSession && !candidate.preservedOwnedSession()) {
                continue;
            }
            next = candidate;
            break;
        }
        if (next == null) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new SerializedSandboxState(
            backendId,
            next.currentAgentKey(),
            next.currentAgentName(),
            next.sessionState(),
            remaining));
    }

    /**
     * Sanitizes every persisted envelope: strips mount credentials from the manifest record,
     * validates the redaction marker, blanks credential-bearing environment values and stamps the
     * redaction / non-resumable markers onto the provider state. Mirrors
     * {@code sanitizeSerializedSandboxState} in {@code runtime/sessionState.ts}.
     */
    /**
     * Mirrors {@code assertSandboxStateUsesCurrentSessionEnvelope}: a state written by an older schema
     * cannot be serialized into the current run state. Only version 5 (the released redacted format)
     * and the current version describe a session this runtime can still resume, and the caller has to
     * resume it through the runtime first, which rewrites it to the current version.
     */
    public void assertUsesCurrentSessionEnvelope() {
        List<Integer> legacyVersions = new ArrayList<>();
        if (sessionState != null && !isReusableVersion(sessionState.version())) {
            legacyVersions.add(sessionState.version());
        }
        for (SerializedSessionEntry entry : sessionsByAgent.values()) {
            if (entry.sessionState() != null && !isReusableVersion(entry.sessionState().version())) {
                legacyVersions.add(entry.sessionState().version());
            }
        }
        if (legacyVersions.isEmpty()) {
            return;
        }
        throw new io.agenticbox.error.UserError(
            "Legacy sandbox session state must be resumed through the Runner before it can be "
                + "serialized with the current RunState schema.");
    }

    private static boolean isReusableVersion(int version) {
        return version == 5
            || version == io.agenticbox.sandbox.session.SandboxSessionStateVersions.CURRENT;
    }

    public SerializedSandboxState sanitize() {
        Map<String, SerializedSessionEntry> sessions = new LinkedHashMap<>();
        sessionsByAgent.forEach((key, entry) -> sessions.put(key, new SerializedSessionEntry(
            entry.backendId(),
            entry.currentAgentKey(),
            entry.currentAgentName(),
            sanitizeEnvelope(entry.sessionState()),
            entry.preservedOwnedSession(),
            entry.reuseLiveSession(),
            entry.requiresFreshCreation()
        )));
        return new SerializedSandboxState(
            backendId,
            currentAgentKey,
            currentAgentName,
            sanitizeEnvelope(sessionState),
            sessions
        );
    }

    static SandboxSessionStateEnvelope sanitizeEnvelope(SandboxSessionStateEnvelope envelope) {
        // sanitizeRecord strips credential fields in place on the nested entry maps, so the record
        // has to be deep-copied first: the current agent's envelope is usually also in
        // sessionsByAgent, and sanitizing a shared manifest twice would lose the redaction paths.
        @SuppressWarnings("unchecked")
        Map<String, Object> manifestRecord = (Map<String, Object>) deepCopy(envelope.manifest());
        boolean nonResumable = MountAuthorityAnalyzer.recordHasNonResumableAuthority(manifestRecord);
        List<String> existingPaths = MountCredentialSanitizer.readCredentialPaths(envelope.providerState());
        var sanitized = MountCredentialSanitizer.sanitizeRecord(manifestRecord);
        Manifest persistedManifest = ManifestRecords.deserialize(sanitized.record());
        Set<String> mergedPaths = new LinkedHashSet<>(existingPaths);
        mergedPaths.addAll(sanitized.credentialPaths());
        List<String> redactedPaths = List.copyOf(mergedPaths);
        MountCredentialSanitizer.validateRedactionPaths(sanitized.record(), redactedPaths);

        Map<String, Object> providerState = new LinkedHashMap<>(
            SandboxSessionStateEnvelope.providerStateWithoutSdkEnvelopeFields(
                envelope.backendId(), envelope.providerState()));
        Map<String, String> persistedEnvironment = stringMap(providerState.get("environment"));
        providerState.remove("environment");

        Map<String, Object> serializedManifest = new LinkedHashMap<>(
            ManifestRecords.serialize(
                MountCredentialSanitizer
                    .sanitizeEnvironmentForPersistence(persistedManifest, Map.of())
                    .manifest()
            ).record()
        );
        Map<String, Object> persistentManifest = new LinkedHashMap<>(sanitized.record());
        persistentManifest.put("entries", serializedManifest.get("entries"));
        persistentManifest.put("environment", serializedManifest.get("environment"));

        if (persistedEnvironment != null) {
            providerState.put("environment", MountCredentialSanitizer
                .sanitizeEnvironmentForPersistence(persistedManifest, persistedEnvironment)
                .environment());
        }
        if (redactedPaths.isEmpty()) {
            providerState.remove(MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS);
        } else {
            providerState.put(
                MountCredentialSanitizer.KEY_REDACTED_MOUNT_CREDENTIAL_PATHS, redactedPaths);
        }
        if (nonResumable) {
            providerState.put(MountCredentialSanitizer.KEY_NON_RESUMABLE_MOUNT_AUTHORITY, true);
        }
        return new SandboxSessionStateEnvelope(
            envelope.version(),
            envelope.backendId(),
            envelope.environmentPreparationClient(),
            persistentManifest,
            envelope.snapshot(),
            envelope.snapshotFingerprint(),
            envelope.snapshotFingerprintVersion(),
            envelope.workspaceReady(),
            envelope.exposedPorts(),
            providerState
        );
    }

    private static Object deepCopy(Object value) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, entry) -> copy.put(String.valueOf(key), deepCopy(entry)));
            return copy;
        }
        if (value instanceof List<?> list) {
            List<Object> copy = new java.util.ArrayList<>(list.size());
            list.forEach(entry -> copy.add(deepCopy(entry)));
            return copy;
        }
        return value;
    }

    private static Map<String, String> stringMap(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getValue() instanceof String text) {
                result.put(String.valueOf(entry.getKey()), text);
            }
        }
        return result;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("backendId", backendId);
        json.put("currentAgentKey", currentAgentKey);
        json.put("currentAgentName", currentAgentName);
        json.put("sessionState", sessionState.toJson());
        Map<String, Object> sessions = new LinkedHashMap<>();
        sessionsByAgent.forEach((key, entry) -> sessions.put(key, entry.toJson()));
        json.put("sessionsByAgent", sessions);
        return json;
    }

    public static SerializedSandboxState fromJson(Map<String, Object> json) {
        if (json == null) {
            throw new IllegalArgumentException("serialized sandbox state must be an object");
        }
        if (!(json.get("backendId") instanceof String backendId) || backendId.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a backendId");
        }
        if (!(json.get("currentAgentKey") instanceof String agentKey) || agentKey.isBlank()) {
            throw new IllegalArgumentException("serialized sandbox state requires a currentAgentKey");
        }
        if (!(json.get("sessionState") instanceof Map<?, ?> stateJson)) {
            throw new IllegalArgumentException("serialized sandbox state requires a sessionState");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> stateMap = (Map<String, Object>) stateJson;

        Map<String, SerializedSessionEntry> sessions = new LinkedHashMap<>();
        if (json.get("sessionsByAgent") instanceof Map<?, ?> sessionsJson) {
            for (Map.Entry<?, ?> entry : sessionsJson.entrySet()) {
                if (!(entry.getValue() instanceof Map<?, ?> entryJson)) {
                    throw new IllegalArgumentException(
                        "sessionsByAgent[\"" + entry.getKey() + "\"] must be an object"
                    );
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> entryMap = (Map<String, Object>) entryJson;
                sessions.put(String.valueOf(entry.getKey()), SerializedSessionEntry.fromJson(entryMap));
            }
        }

        return new SerializedSandboxState(
            backendId,
            agentKey,
            json.get("currentAgentName") instanceof String name ? name : "",
            SandboxSessionStateEnvelope.fromJson(stateMap),
            sessions
        );
    }
}
