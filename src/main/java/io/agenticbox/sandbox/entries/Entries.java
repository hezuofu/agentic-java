package io.agenticbox.sandbox.entries;

import java.util.Map;

/**
 * Entry factory helpers, mirroring the functions in {@code sandbox/entries/factories.ts}.
 *
 * <p>TypeScript factories exist to stamp the {@code type} discriminator onto a plain object. JVM
 * records already answer {@code type()} from their class, so these helpers only fill in the common
 * defaults and give the positional record constructors readable call shapes. Typed mounts are not
 * wrapped: their components are strongly typed records, and the factory would add nothing over the
 * constructor.</p>
 */
public final class Entries {

    private Entries() {
    }

    /** Empty directory, the {@code dir()} default. */
    public static DirEntry dir() {
        return DirEntry.of(Map.of());
    }

    /** Directory with children. */
    public static DirEntry dir(Map<String, Entry> children) {
        return DirEntry.of(children);
    }

    /** Directory with explicit common fields. */
    public static DirEntry dir(EntryCommon common, Map<String, Entry> children) {
        return new DirEntry(common, children);
    }

    /** File with string content. */
    public static FileEntry file(String content) {
        return FileEntry.of(content);
    }

    /** File with explicit common fields. */
    public static FileEntry file(EntryCommon common, String content) {
        return new FileEntry(common, content);
    }

    /** Host file copied into the sandbox. */
    public static LocalFileEntry localFile(String src) {
        return LocalFileEntry.of(src);
    }

    /** Host directory mirrored into the sandbox. */
    public static LocalDirEntry localDir(String src) {
        return LocalDirEntry.of(src);
    }

    /** Git repository cloned from the default host. */
    public static GitRepoEntry gitRepo(String repo) {
        return gitRepo(null, repo, null, null);
    }

    /** Git repository with host, ref and subpath. */
    public static GitRepoEntry gitRepo(String host, String repo, String ref, String subpath) {
        return gitRepo(EntryCommon.empty(), host, repo, ref, subpath);
    }

    /** Git repository with explicit common fields. */
    public static GitRepoEntry gitRepo(EntryCommon common, String host, String repo, String ref,
        String subpath) {
        return new GitRepoEntry(common, host, repo, ref, subpath);
    }

    /** Empty generic mount, the {@code mount()} default. */
    public static MountEntry mount() {
        return mount(EntryCommon.empty(), null, null, null, null, null, null, null);
    }

    /** Generic mount with the fields the manifest usually carries. */
    public static MountEntry mount(String source, String mountPath, String provider) {
        return mount(EntryCommon.empty(), source, mountPath, null, null, provider, null, null);
    }

    /** Generic mount with every field spelled out. */
    public static MountEntry mount(EntryCommon common, String source, String mountPath,
        Boolean readOnly, MountStrategy mountStrategy, String provider,
        Map<String, Object> config, Map<String, Object> fields) {
        return new MountEntry(common, source, mountPath, readOnly, mountStrategy, provider, config,
            fields);
    }

    /** In-container strategy with no pattern. */
    public static InContainerMountStrategy inContainerMountStrategy() {
        return InContainerMountStrategy.of();
    }

    /** In-container strategy carrying a pattern type and its configuration. */
    public static InContainerMountStrategy inContainerMountStrategy(String patternType,
        Map<String, Object> patternConfig) {
        return new InContainerMountStrategy(patternType, patternConfig);
    }

    /** Docker-volume strategy with no driver. */
    public static DockerVolumeMountStrategy dockerVolumeMountStrategy() {
        return DockerVolumeMountStrategy.of();
    }

    /** Docker-volume strategy with a driver and its options. */
    public static DockerVolumeMountStrategy dockerVolumeMountStrategy(String driver,
        Map<String, String> driverOptions) {
        return new DockerVolumeMountStrategy(driver, driverOptions);
    }

    /** Local bind strategy, which carries no options. */
    public static LocalBindMountStrategy localBindMountStrategy() {
        return LocalBindMountStrategy.of();
    }
}
