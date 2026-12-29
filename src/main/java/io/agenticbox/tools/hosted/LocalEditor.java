package io.agenticbox.tools.hosted;

import io.agenticbox.utils.ApplyDiff;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * A local {@link Editor} that applies V4A diffs on the local filesystem,
 * enforcing path-traversal guards via {@link HostedPaths}. This is the local
 * execution path; hosted (cloud/Docker) editors remain behind the {@link Editor}
 * SPI.
 */
public final class LocalEditor implements Editor {
    private final Path baseDir;

    public LocalEditor(Path baseDir) {
        this.baseDir = baseDir.toAbsolutePath().normalize();
    }

    /** The root directory all operations are confined to. */
    public Path baseDir() {
        return baseDir;
    }

    @Override
    public ApplyPatchResult createFile(ApplyPatchOperation.CreateFile operation, EditorInvocationContext context) {
        Path target = HostedPaths.resolveWithin(baseDir, operation.path());
        try {
            if (Files.exists(target)) {
                return ApplyPatchResult.failed("File already exists: " + operation.path());
            }
            String content = ApplyDiff.apply("", operation.diff(), ApplyDiff.Mode.CREATE);
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            return ApplyPatchResult.completed("Created file " + operation.path());
        } catch (IOException e) {
            return ApplyPatchResult.failed("Failed to create file " + operation.path() + ": " + e.getMessage());
        }
    }

    @Override
    public ApplyPatchResult updateFile(ApplyPatchOperation.UpdateFile operation, EditorInvocationContext context) {
        Path target = HostedPaths.resolveWithin(baseDir, operation.path());
        try {
            if (!Files.exists(target)) {
                return ApplyPatchResult.failed("File does not exist: " + operation.path());
            }
            String original = Files.readString(target, StandardCharsets.UTF_8);
            String updated = ApplyDiff.apply(original, operation.diff(), ApplyDiff.Mode.DEFAULT);
            Files.writeString(target, updated, StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);
            if (operation.moveTo() != null && !operation.moveTo().isBlank()) {
                Path destination = HostedPaths.resolveWithin(baseDir, operation.moveTo());
                Path parent = destination.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.move(target, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            return ApplyPatchResult.completed("Updated file " + operation.path());
        } catch (IOException e) {
            return ApplyPatchResult.failed("Failed to update file " + operation.path() + ": " + e.getMessage());
        }
    }

    @Override
    public ApplyPatchResult deleteFile(ApplyPatchOperation.DeleteFile operation, EditorInvocationContext context) {
        Path target = HostedPaths.resolveWithin(baseDir, operation.path());
        try {
            if (!Files.exists(target)) {
                return ApplyPatchResult.failed("File does not exist: " + operation.path());
            }
            Files.delete(target);
            return ApplyPatchResult.completed("Deleted file " + operation.path());
        } catch (IOException e) {
            return ApplyPatchResult.failed("Failed to delete file " + operation.path() + ": " + e.getMessage());
        }
    }
}
