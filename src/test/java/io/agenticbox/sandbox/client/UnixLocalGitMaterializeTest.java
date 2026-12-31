package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.entries.Entries;
import io.agenticbox.sandbox.entries.GitRepoEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/**
 * Verifies git_repo manifest entries against the reference suite
 * {@code test/sandboxes/unixLocal.git.test.ts}: option injection is rejected at
 * manifest-construction time, named refs survive with a subpath, nested
 * destinations get their parents, an empty subpath means the repository root,
 * and commit-SHA refs are checked out.
 */
class UnixLocalGitMaterializeTest {

    @TempDir
    Path base;

    private static void createGitRepository(Path repository, String readmeContent) throws IOException {
        Files.createDirectories(repository);
        git(repository, "init");
        git(repository, "config", "user.email", "test@example.com");
        git(repository, "config", "user.name", "Test User");
        Files.writeString(repository.resolve("README.md"), readmeContent, StandardCharsets.UTF_8);
        git(repository, "add", "README.md");
        git(repository, "commit", "-m", "init");
    }

    private static void git(Path cwd, String... args) {
        gitOut(cwd, args);
    }

    private static String gitOut(Path cwd, String... args) {
        List<String> command = new java.util.ArrayList<>();
        command.add("git");
        command.addAll(List.of(args));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(cwd.toFile());
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            String output;
            try (java.io.InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)
                    || process.exitValue() != 0) {
                throw new IllegalStateException("git " + List.of(args) + " failed: " + output);
            }
            return output;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("git " + List.of(args) + " interrupted", error);
        } catch (IOException error) {
            throw new IllegalStateException("git " + List.of(args) + " failed", error);
        }
    }

    private UnixLocalSandboxClient.CreatedSession create(Manifest manifest) {
        UnixLocalSandboxClient client = new UnixLocalSandboxClient(
                UnixLocalSandboxClientOptions.builder().workspaceBaseDir(base).build());
        return client.createWithState(SandboxClientCreateArgs.of(manifest));
    }

    /** Session text with CRLF normalized: host git may convert LF on checkout. */
    private String readSessionText(UnixLocalSandboxClient.CreatedSession created, String path) {
        return new String(created.session().readFile(path, 0), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
    }

    @Test
    void rejectsRepositoryOptionInjectionBeforeChangingAnExistingWorkspace() throws IOException {
        Path repository = base.resolve("source");
        createGitRepository(repository, "original\n");
        Manifest manifest = Manifest.builder().root("/workspace")
                .putEntry("app", Entries.gitRepo(repository.toUri().toString()))
                .build();
        UnixLocalSandboxClient.CreatedSession created = create(manifest);
        String gitConfig = Files.readString(
                created.state().workspaceRootPath().resolve("app/.git/config"), StandardCharsets.UTF_8);

        IllegalArgumentException updateError = assertThrows(IllegalArgumentException.class,
                () -> Entries.gitRepo("--upload-pack=/bin/sh marker.sh #://"));
        assertEquals("git_repo repository URL must not start with \"-\".", updateError.getMessage());

        // The rejected entry never reached the workspace: nothing new was materialized
        // and the original clone is untouched.
        assertEquals("original\n", readSessionText(created, "/workspace/app/README.md"));
        assertEquals(gitConfig, Files.readString(
                created.state().workspaceRootPath().resolve("app/.git/config"), StandardCharsets.UTF_8));
        created.session().close();
    }

    @Test
    void rejectsRepositoryOptionsOnFreshCreationBeforeCreatingAWorkspace() throws IOException {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> Manifest.builder().root("/workspace")
                        .putEntry("app", Entries.gitRepo("--upload-pack=unused #://"))
                        .build());
        assertEquals("git_repo repository URL must not start with \"-\".", error.getMessage());
        try (Stream<Path> created = Files.list(base)) {
            assertEquals(0, created.count());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"branch", "tag"})
    void preservesNamedRefsWithASubpath(String kind) throws IOException {
        Path repository = base.resolve("named-source");
        createGitRepository(repository, "named ref\n");
        git(repository, kind, "selected-ref");

        Manifest manifest = Manifest.builder().root("/workspace")
                .putEntry("selected.txt", Entries.gitRepo(null, repository.toUri().toString(),
                        "selected-ref", "README.md"))
                .build();
        UnixLocalSandboxClient.CreatedSession created = create(manifest);

        assertEquals("named ref\n", readSessionText(created, "/workspace/selected.txt"));
        created.session().close();
    }

    @Test
    void createsParentDirectoriesBeforeCloningNestedGitRepositories() throws IOException {
        Path repository = base.resolve("source-repo");
        createGitRepository(repository, "nested repo\n");

        Manifest manifest = Manifest.builder().root("/workspace")
                .putEntry("deps/app", Entries.gitRepo(repository.toUri().toString()))
                .build();
        UnixLocalSandboxClient.CreatedSession created = create(manifest);

        assertNotNull(created.session());
        assertTrue(Files.exists(created.state().workspaceRootPath().resolve("deps/app/README.md")));
        created.session().close();
    }

    @Test
    void treatsEmptyGitRepositorySubpathsAsTheRepositoryRoot() throws IOException {
        Path repository = base.resolve("empty-subpath-repo");
        createGitRepository(repository, "repo root\n");

        Manifest manifest = Manifest.builder().root("/workspace")
                .putEntry("app", Entries.gitRepo(null, repository.toUri().toString(), null, ""))
                .build();
        UnixLocalSandboxClient.CreatedSession created = create(manifest);

        assertEquals("repo root\n", readSessionText(created, "/workspace/app/README.md"));
        created.session().close();
    }

    @Test
    void checksOutCommitShaRefsWhenCloningGitRepositories() throws IOException {
        Path repository = base.resolve("commit-repo");
        createGitRepository(repository, "commit ref\n");
        String commitSha = gitOut(repository, "rev-parse", "HEAD").trim();

        Manifest manifest = Manifest.builder().root("/workspace")
                .putEntry("app", Entries.gitRepo(null, repository.toUri().toString(), commitSha, null))
                .build();
        UnixLocalSandboxClient.CreatedSession created = create(manifest);

        assertEquals("commit ref\n", readSessionText(created, "/workspace/app/README.md"));
        created.session().close();
    }
}
