package io.agenticbox.sandbox.docker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DockerFingerprintsTest {

    private static final Map<String, Object> WORKSPACE = Map.of("target", "/workspace", "kind", "workspace");

    @Test
    void mountAuthorityFingerprintIsStableAcrossInputOrder() {
        List<Map<String, Object>> grantsA = List.of(
            Map.of("target", "/data/b", "source", "s3://b"),
            Map.of("target", "/data/a", "source", "s3://a")
        );
        List<Map<String, Object>> grantsB = List.of(
            Map.of("target", "/data/a", "source", "s3://a"),
            Map.of("target", "/data/b", "source", "s3://b")
        );

        String first = DockerFingerprints.mountAuthorityFingerprint(
            "session-1", WORKSPACE, grantsA, List.of(), List.of(), List.of(), List.of()
        );
        String second = DockerFingerprints.mountAuthorityFingerprint(
            "session-1", WORKSPACE, grantsB, List.of(), List.of(), List.of(), List.of()
        );

        assertEquals(first, second);
        assertEquals(64, first.length(), "sha256 hex");
    }

    @Test
    void mountAuthorityFingerprintChangesWithSessionIdentityOrMounts() {
        String base = DockerFingerprints.mountAuthorityFingerprint(
            "session-1", WORKSPACE, List.of(), List.of(), List.of(), List.of(), List.of()
        );
        String otherSession = DockerFingerprints.mountAuthorityFingerprint(
            "session-2", WORKSPACE, List.of(), List.of(), List.of(), List.of(), List.of()
        );
        String otherWorkspace = DockerFingerprints.mountAuthorityFingerprint(
            "session-1", Map.of("target", "/other"), List.of(), List.of(), List.of(), List.of(), List.of()
        );

        assertNotEquals(base, otherSession);
        assertNotEquals(base, otherWorkspace);
    }

    @Test
    void materializedEntriesFingerprintCoversEntryList() {
        List<Map<String, Object>> entries = List.of(Map.of("path", "file.txt", "entry", Map.of("type", "file")));
        String fingerprint = DockerFingerprints.materializedEntriesFingerprint(entries);

        assertEquals(64, fingerprint.length());
        assertEquals(fingerprint, DockerFingerprints.materializedEntriesFingerprint(entries));
        assertNotEquals(
            fingerprint,
            DockerFingerprints.materializedEntriesFingerprint(
                List.of(Map.of("path", "other.txt", "entry", Map.of("type", "file")))
            )
        );
    }

    @Test
    void normalizeLabelsRejectsReservedKeys() {
        assertTrue(DockerLabels.normalize(null, "labels").isEmpty());
        assertEquals(
            Map.of("team", "sandbox"),
            DockerLabels.normalize(Map.of("team", "sandbox"), "DockerSandboxClient labels")
        );

        UserError reserved = assertThrows(
            UserError.class,
            () -> DockerLabels.normalize(
                Map.of(DockerLabels.SESSION_IDENTITY_LABEL, "spoofed"),
                "DockerSandboxClient labels"
            )
        );
        assertTrue(reserved.getMessage().contains("reserved SDK label"));

        assertThrows(
            UserError.class,
            () -> DockerLabels.normalize(Map.of(" ", "value"), "DockerSandboxClient labels")
        );
    }
}
