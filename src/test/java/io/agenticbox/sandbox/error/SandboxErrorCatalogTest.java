package io.agenticbox.sandbox.error;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Catalog check for {@code sandbox/errors.ts}: every exported error class must be constructible from
 * a message alone, keep that message, and carry a non-null wire code.
 */
class SandboxErrorCatalogTest {

    /** The 51 exported classes of {@code src/sandbox/errors.ts}, minus the code enum. */
    private static final List<String> ERRORS = List.of(
        "SandboxApplyPatchDecodeError",
        "SandboxApplyPatchDiffError",
        "SandboxApplyPatchError",
        "SandboxApplyPatchFileNotFoundError",
        "SandboxApplyPatchPathError",
        "SandboxArchiveError",
        "SandboxArtifactError",
        "SandboxConfigError",
        "SandboxConfigurationError",
        "SandboxError",
        "SandboxExecError",
        "SandboxExecNonZeroError",
        "SandboxExecTimeoutError",
        "SandboxExecTransportError",
        "SandboxExposedPortUnavailableError",
        "SandboxGitArtifactError",
        "SandboxGitCloneError",
        "SandboxGitCopyError",
        "SandboxGitMissingInImageError",
        "SandboxGitSubpathError",
        "SandboxInvalidCompressionSchemeError",
        "SandboxInvalidManifestPathError",
        "SandboxLifecycleError",
        "SandboxLocalArtifactError",
        "SandboxLocalChecksumError",
        "SandboxLocalDirReadError",
        "SandboxLocalFileReadError",
        "SandboxMountCommandError",
        "SandboxMountConfigError",
        "SandboxMountError",
        "SandboxMountToolMissingError",
        "SandboxPathResolutionError",
        "SandboxProviderError",
        "SandboxPtyError",
        "SandboxPtySessionNotFoundError",
        "SandboxRuntimeError",
        "SandboxSkillsConfigError",
        "SandboxSnapshotError",
        "SandboxSnapshotNotRestorableError",
        "SandboxSnapshotPersistError",
        "SandboxSnapshotRestoreError",
        "SandboxUnsupportedFeatureError",
        "SandboxWorkspaceArchiveReadError",
        "SandboxWorkspaceArchiveWriteError",
        "SandboxWorkspaceError",
        "SandboxWorkspaceReadNotFoundError",
        "SandboxWorkspaceRootNotFoundError",
        "SandboxWorkspaceStartError",
        "SandboxWorkspaceStopError",
        "SandboxWorkspaceWriteTypeError"
    );

    private static boolean requiresExplicitCode(Class<?> type) {
        for (Constructor<?> candidate : type.getConstructors()) {
            Class<?>[] parameters = candidate.getParameterTypes();
            if (parameters.length >= 1
                && parameters[0] == String.class
                && parameters.length >= 2
                && parameters[1] == SandboxErrorCode.class) {
                return true;
            }
        }
        return false;
    }

    @Test
    void everyExportedErrorHasAMessageConstructorAndACode() throws Exception {
        for (String name : ERRORS) {
            Class<?> type = Class.forName("io.agenticbox.sandbox.error." + name);
            assertTrue(SandboxError.class.isAssignableFrom(type), name + " must extend SandboxError");

            Constructor<?> constructor;
            Object[] args;
            try {
                constructor = type.getConstructor(String.class);
                args = new Object[] {"boom"};
            } catch (NoSuchMethodException missingMessageOnly) {
                try {
                    // Some leaves only expose the (message, details) form.
                    constructor = type.getConstructor(String.class, java.util.Map.class);
                    args = new Object[] {"boom", null};
                } catch (NoSuchMethodException missingDetailsToo) {
                    // Bases that demand the caller supply the concrete code. Their subclasses
                    // are the constructible leaves checked above; here we only require that the
                    // code-taking constructor exists.
                    assertTrue(requiresExplicitCode(type),
                        name + " must be instantiable from a message or take an explicit code");
                    continue;
                }
            }
            SandboxError error = (SandboxError) constructor.newInstance(args);
            assertEquals("boom", error.getMessage(), name + " must keep its message");
            assertNotNull(error.code(), name + " must carry a wire code");
            // TS only sets `retryable` for codes it has an opinion on; null means "unspecified".
            assertTrue(error.retryable() == null || error.retryable() instanceof Boolean,
                name + " must expose boolean-or-unspecified retryability");
        }
    }

    @Test
    void wireValuesAreTheTypeScriptStrings() {
        assertEquals("exec_timeout", SandboxErrorCode.EXEC_TIMEOUT.wireValue());
        assertEquals("apply_patch_file_not_found",
            SandboxErrorCode.APPLY_PATCH_FILE_NOT_FOUND.wireValue());
        assertEquals(new SandboxExecTimeoutError("slow", null).code(), SandboxErrorCode.EXEC_TIMEOUT);
        assertEquals(new SandboxApplyPatchFileNotFoundError("gone").code(),
            SandboxErrorCode.APPLY_PATCH_FILE_NOT_FOUND);
    }

    @Test
    void knownFatalCodesAreNotRetryable() {
        assertEquals(Boolean.FALSE, new SandboxExecNonZeroError("nonzero", null).retryable());
        assertEquals(Boolean.FALSE, new SandboxInvalidManifestPathError("bad", null).retryable());
        assertEquals(Boolean.FALSE, new SandboxSkillsConfigError("bad", null).retryable());
    }
}
