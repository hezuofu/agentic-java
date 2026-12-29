package io.agenticbox.sandbox.error;

/**
 * Wire values mirror the TypeScript {@code SandboxErrorCode} string union in
 * {@code packages/agentic/src/sandbox/errors.ts}.
 */
public enum SandboxErrorCode {
    CONFIGURATION_ERROR("configuration_error"),
    RUNTIME_ERROR("runtime_error"),
    ARTIFACT_ERROR("artifact_error"),
    SNAPSHOT_ERROR("snapshot_error"),
    ARCHIVE_ERROR("archive_error"),
    MOUNT_ERROR("mount_error"),
    LIFECYCLE_ERROR("lifecycle_error"),
    PTY_ERROR("pty_error"),
    UNSUPPORTED_FEATURE("unsupported_feature"),
    PATH_RESOLUTION_ERROR("path_resolution_error"),
    PROVIDER_ERROR("provider_error"),
    INVALID_MANIFEST_PATH("invalid_manifest_path"),
    INVALID_COMPRESSION_SCHEME("invalid_compression_scheme"),
    EXPOSED_PORT_UNAVAILABLE("exposed_port_unavailable"),
    EXEC_NONZERO("exec_nonzero"),
    EXEC_TIMEOUT("exec_timeout"),
    EXEC_TRANSPORT_ERROR("exec_transport_error"),
    PTY_SESSION_NOT_FOUND("pty_session_not_found"),
    APPLY_PATCH_INVALID_PATH("apply_patch_invalid_path"),
    APPLY_PATCH_INVALID_DIFF("apply_patch_invalid_diff"),
    APPLY_PATCH_FILE_NOT_FOUND("apply_patch_file_not_found"),
    APPLY_PATCH_DECODE_ERROR("apply_patch_decode_error"),
    WORKSPACE_READ_NOT_FOUND("workspace_read_not_found"),
    WORKSPACE_ARCHIVE_READ_ERROR("workspace_archive_read_error"),
    WORKSPACE_ARCHIVE_WRITE_ERROR("workspace_archive_write_error"),
    WORKSPACE_WRITE_TYPE_ERROR("workspace_write_type_error"),
    WORKSPACE_STOP_ERROR("workspace_stop_error"),
    WORKSPACE_START_ERROR("workspace_start_error"),
    WORKSPACE_ROOT_NOT_FOUND("workspace_root_not_found"),
    LOCAL_FILE_READ_ERROR("local_file_read_error"),
    LOCAL_DIR_READ_ERROR("local_dir_read_error"),
    LOCAL_CHECKSUM_ERROR("local_checksum_error"),
    GIT_MISSING_IN_IMAGE("git_missing_in_image"),
    GIT_CLONE_ERROR("git_clone_error"),
    GIT_SUBPATH_ERROR("git_subpath_error"),
    GIT_COPY_ERROR("git_copy_error"),
    MOUNT_MISSING_TOOL("mount_missing_tool"),
    MOUNT_FAILED("mount_failed"),
    MOUNT_CONFIG_INVALID("mount_config_invalid"),
    SKILLS_CONFIG_INVALID("skills_config_invalid"),
    SANDBOX_CONFIG_INVALID("sandbox_config_invalid"),
    SNAPSHOT_PERSIST_ERROR("snapshot_persist_error"),
    SNAPSHOT_RESTORE_ERROR("snapshot_restore_error"),
    SNAPSHOT_NOT_RESTORABLE("snapshot_not_restorable");

    private final String wireValue;

    SandboxErrorCode(String wireValue) {
        this.wireValue = wireValue;
    }

    /** The snake_case string used by the TypeScript implementation. */
    public String wireValue() {
        return wireValue;
    }

    @Override
    public String toString() {
        return wireValue;
    }
}
