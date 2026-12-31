package io.agenticbox.sandbox.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.DirEntry;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.entries.EntryCommon;
import io.agenticbox.sandbox.entries.FileEntry;
import io.agenticbox.sandbox.entries.MountEntry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.SandboxUser;
import io.agenticbox.sandbox.shared.RemoteMountCommandAllowlist;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mirrors {@code sandbox/runtime/providedSessionManifest.ts}. */
class ProvidedSessionManifestTest {

    @BeforeEach
    void reset() {
        ProvidedSessionManifest.resetForTests();
    }

    private static FileEntry file(String content) {
        return FileEntry.of(content);
    }

    private static DirEntry dir(Map<String, Entry> children) {
        return new DirEntry(EntryCommon.empty(), children);
    }

    private static MountEntry mount(String source) {
        return new MountEntry(EntryCommon.empty(), source, "/mnt/data", false, null, null, Map.of(), Map.of());
    }

    private static Manifest manifest(Map<String, Entry> entries) {
        return Manifest.builder().root("/workspace").entries(entries).build();
    }

    /** A provided session whose manifest the test can inspect and sabotage. */
    private static final class FakeHost implements ProvidedSessionManifest.Host {
        Manifest manifest;
        boolean supportsApply = true;
        boolean supportsMaterialize;
        final List<String> materializedPaths = new ArrayList<>();
        final List<Manifest> applied = new ArrayList<>();
        Manifest destructOnApply;

        FakeHost(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override
        public Manifest currentManifest() {
            return manifest;
        }

        @Override
        public void commitManifest(Manifest manifest) {
            this.manifest = manifest;
        }

        @Override
        public boolean supportsApplyManifest() {
            return supportsApply;
        }

        @Override
        public void applyManifest(Manifest delta, String runAs) {
            applied.add(delta);
            if (destructOnApply != null) {
                manifest = destructOnApply;
            }
        }

        @Override
        public boolean supportsMaterializeEntry() {
            return supportsMaterialize;
        }

        @Override
        public void materializeEntry(String path, Entry entry, String runAs) {
            materializedPaths.add(path);
        }
    }

    @Test
    void aNewFileIsTheOnlyThingSentToTheProvider() {
        FakeHost host = new FakeHost(manifest(Map.of("existing", file("a"))));
        Manifest target = manifest(Map.of("existing", file("a"), "added", file("b")));

        Manifest committed = ProvidedSessionManifest.await(
                ProvidedSessionManifest.applyManifestToProvidedSession(host, host, target, null));

        assertEquals(1, host.applied.size());
        assertEquals(List.of("added"), List.copyOf(host.applied.get(0).entries().keySet()),
                "an unchanged entry must not be re-sent");
        assertEquals(2, committed.entries().size());
        assertEquals(2, host.manifest.entries().size(), "the committed manifest is written back");
    }

    @Test
    void rootEnvironmentUsersAndGroupsAreFrozen() {
        Manifest base = manifest(Map.of("a", file("x")));

        UserError rootChange = assertThrows(UserError.class, () -> ProvidedSessionManifest.validateUpdate(
                base, Manifest.builder().root("/elsewhere").entries(Map.of("a", file("x"))).build()));
        assertTrue(rootChange.getMessage().contains("manifest.root"));

        Manifest withEnvironment = Manifest.builder().root("/workspace")
                .entries(Map.of("a", file("x"))).putEnvironment("TOKEN", "t").build();
        UserError environmentChange = assertThrows(UserError.class,
                () -> ProvidedSessionManifest.validateUpdate(base, withEnvironment));
        assertTrue(environmentChange.getMessage().contains("environment variables"));

        Manifest withUser = Manifest.builder().root("/workspace").entries(Map.of("a", file("x")))
                .users(List.of(SandboxUser.builder("alice").build())).build();
        UserError userChange = assertThrows(UserError.class,
                () -> ProvidedSessionManifest.validateUpdate(base, withUser));
        assertTrue(userChange.getMessage().contains("manifest users"));
    }

    @Test
    void newMountsAndTypeReplacementsAreRefused() {
        Manifest base = manifest(Map.of("a", file("x")));

        UserError addedMount = assertThrows(UserError.class, () -> ProvidedSessionManifest.validateUpdate(
                base, manifest(Map.of("a", file("x"), "data", mount("/host")))));
        assertTrue(addedMount.getMessage().contains("cannot add mount entries: data"));

        UserError typeChange = assertThrows(UserError.class, () -> ProvidedSessionManifest.validateUpdate(
                base, manifest(Map.of("a", dir(Map.of())))));
        assertTrue(typeChange.getMessage().contains("cannot replace manifest entry types: a"));

        UserError contentChange = assertThrows(UserError.class, () -> ProvidedSessionManifest.validateUpdate(
                base, manifest(Map.of("a", file("changed")))));
        assertTrue(contentChange.getMessage().contains("cannot change manifest entries: a"));
    }

    @Test
    void existingDirectoriesAcceptAdditiveChildrenOnly() {
        Manifest base = manifest(Map.of("docs", dir(Map.of("readme", file("old")))));

        Manifest addedChild = manifest(Map.of("docs", dir(Map.of("readme", file("old"), "new", file("x")))));
        ProvidedSessionManifest.validateUpdate(base, addedChild);
        Manifest delta = ProvidedSessionManifest.delta(base, addedChild);

        assertEquals(List.of("docs/new"), List.copyOf(delta.entries().keySet()),
                "only the additive child is materialized, never the existing directory");
        assertTrue(delta.entries().get("docs/new") instanceof FileEntry);

        Manifest changedMetadata = manifest(Map.of("docs", new DirEntry(
                new EntryCommon("a different description", false, null,
                        io.agenticbox.sandbox.permissions.Permissions.DEFAULT_SANDBOX_ENTRY_PERMISSIONS), Map.of("readme", file("old")))));
        UserError rejected = assertThrows(UserError.class,
                () -> ProvidedSessionManifest.validateUpdate(base, changedMetadata));
        assertTrue(rejected.getMessage().contains("cannot change manifest entries: docs"));
    }

    @Test
    void theDefaultAllowlistIsNeverSentAsADelta() {
        FakeHost host = new FakeHost(manifest(Map.of("a", file("x"))));
        Manifest target = Manifest.builder().root("/workspace")
                .entries(Map.of("a", file("x"), "b", file("y")))
                .remoteMountCommandAllowlist(RemoteMountCommandAllowlist.DEFAULT)
                .build();

        Manifest delta = ProvidedSessionManifest.delta(host.manifest, target);

        assertTrue(RemoteMountCommandAllowlist.hasCustom(delta.remoteMountCommandAllowlist()) == false,
                "sending the default would overwrite a provider's customized allowlist");

        Manifest customized = Manifest.builder().root("/workspace")
                .entries(Map.of("a", file("x")))
                .remoteMountCommandAllowlist(List.of("ls", "cat"))
                .build();
        Manifest customDelta = ProvidedSessionManifest.delta(host.manifest, customized);
        assertEquals(List.of("ls", "cat"), customDelta.remoteMountCommandAllowlist());
    }

    @Test
    void anEmptyDeltaDoesNotTouchTheProvider() {
        FakeHost host = new FakeHost(manifest(Map.of("a", file("x"))));
        Manifest same = manifest(Map.of("a", file("x")));

        Manifest committed = ProvidedSessionManifest.await(
                ProvidedSessionManifest.applyManifestToProvidedSession(host, host, same, null));

        assertTrue(host.applied.isEmpty(), "nothing changed, so no provider effects run");
        assertEquals(host.currentManifest(), committed);
        assertTrue(ProvidedSessionManifest.isEmpty(ProvidedSessionManifest.delta(host.manifest, same)));
    }

    @Test
    void materializationIsTheFallbackAndItIsMandatory() {
        FakeHost fallback = new FakeHost(manifest(Map.of("a", file("x"))));
        fallback.supportsApply = false;
        fallback.supportsMaterialize = true;

        ProvidedSessionManifest.await(ProvidedSessionManifest.applyManifestToProvidedSession(
                fallback, fallback, manifest(Map.of("a", file("x"), "b", file("y"))), "sandbox"));

        assertEquals(List.of("b"), fallback.materializedPaths);

        FakeHost incapable = new FakeHost(manifest(Map.of("a", file("x"))));
        incapable.supportsApply = false;
        UserError refused = assertThrows(UserError.class,
                () -> ProvidedSessionManifest.await(ProvidedSessionManifest.applyManifestToProvidedSession(
                        incapable, incapable, manifest(Map.of("a", file("x"), "b", file("y"))), null)));
        assertTrue(refused.getMessage().contains("applyManifest() or materializeEntry()"));
    }

    @Test
    void aDestructiveProviderCommitCannotDropPreExistingEntries() {
        FakeHost host = new FakeHost(manifest(Map.of("a", file("x"), "kept", file("k"))));
        host.destructOnApply = manifest(Map.of("only", file("survivor")));

        Manifest committed = ProvidedSessionManifest.await(ProvidedSessionManifest.applyManifestToProvidedSession(
                host, host, manifest(Map.of("a", file("x"), "kept", file("k"), "added", file("y"))), null));

        assertTrue(committed.entries().containsKey("a"), "the pre-callback snapshot is re-merged");
        assertTrue(committed.entries().containsKey("kept"));
        assertTrue(committed.entries().containsKey("added"));
        assertTrue(committed.entries().containsKey("only"),
                "additive provider updates made during the call are preserved too");
    }

    @Test
    void concurrentMutationsForOneSessionRunInOrder() {
        FakeHost host = new FakeHost(manifest(Map.of("a", file("x"))));
        List<String> order = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        ProvidedSessionManifest.Host ordering = new ProvidedSessionManifest.Host() {
            @Override
            public Manifest currentManifest() {
                return host.currentManifest();
            }

            @Override
            public void commitManifest(Manifest manifest) {
                host.commitManifest(manifest);
            }

            @Override
            public boolean supportsApplyManifest() {
                return true;
            }

            @Override
            public void applyManifest(Manifest delta, String runAs) {
                int call = calls.incrementAndGet();
                order.add("start-" + call);
                try {
                    Thread.sleep(40);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                order.add("end-" + call);
            }
        };

        CompletableFuture<Manifest> first = ProvidedSessionManifest.applyManifestToProvidedSession(
                ordering, ordering, manifest(Map.of("a", file("x"), "b", file("y"))), null);
        CompletableFuture<Manifest> second = ProvidedSessionManifest.applyManifestToProvidedSession(
                ordering, ordering, manifest(Map.of("a", file("x"), "b", file("y"), "c", file("z"))), null);

        ProvidedSessionManifest.await(first);
        ProvidedSessionManifest.await(second);

        assertEquals(List.of("start-1", "end-1", "start-2", "end-2"), order,
                "the second mutation must not interleave with the first");
        assertTrue(host.manifest.entries().containsKey("b"));
        assertTrue(host.manifest.entries().containsKey("c"),
                "the second delta is applied on top of the first commit");
    }

    @Test
    void theMutationQueueIsReleasedAfterUseAndCanBeForgotten() {
        FakeHost host = new FakeHost(manifest(Map.of("a", file("x"))));

        ProvidedSessionManifest.await(ProvidedSessionManifest.applyManifestToProvidedSession(
                host, host, manifest(Map.of("a", file("x"), "b", file("y"))), null));
        ProvidedSessionManifest.forget(host);

        // A released queue entry is rebuilt on demand, so the next mutation still runs.
        Manifest committed = ProvidedSessionManifest.await(
                ProvidedSessionManifest.applyManifestToProvidedSession(
                        host, host, manifest(Map.of("a", file("x"), "b", file("y"), "c", file("z"))), null));

        assertTrue(committed.entries().containsKey("c"));
        assertTrue(committed.entries().containsKey("b"), "the earlier commit is still in the state");
    }
}
