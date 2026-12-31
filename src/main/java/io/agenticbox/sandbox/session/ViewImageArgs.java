package io.agenticbox.sandbox.session;

/**
 * Arguments for rendering an image from the sandbox. Mirrors {@code ViewImageArgs} in
 * {@code sandbox/session.ts}.
 *
 * @param path path inside the sandbox
 * @param runAs optional user to read the file as
 */
public record ViewImageArgs(String path, String runAs) {

    public ViewImageArgs {
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("view_image path must not be blank");
        }
    }

    public static ViewImageArgs of(String path) {
        return new ViewImageArgs(path, null);
    }

    public static ViewImageArgs of(String path, String runAs) {
        return new ViewImageArgs(path, runAs);
    }
}
