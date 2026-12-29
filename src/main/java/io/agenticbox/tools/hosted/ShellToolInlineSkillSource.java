package io.agenticbox.tools.hosted;

import java.util.Objects;

/**
 * Base64-encoded inline skill source, mirroring {@code ShellToolInlineSkillSource}
 * in src/tool.ts. {@code mediaType} must be {@code application/zip}.
 */
public record ShellToolInlineSkillSource(String data, String mediaType) {
    public ShellToolInlineSkillSource {
        data = Objects.requireNonNull(data, "data");
        mediaType = mediaType == null ? "application/zip" : mediaType;
        if (!"application/zip".equals(mediaType)) {
            throw new IllegalArgumentException(
                    "Shell tool inline skill source.mediaType must be application/zip.");
        }
    }

    public ShellToolInlineSkillSource(String data) {
        this(data, "application/zip");
    }
}
