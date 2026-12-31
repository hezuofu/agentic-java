package io.agenticbox.sandbox.manifest;

import java.util.ArrayList;
import java.util.List;

/**
 * User/group normalization, mirrored from {@code normalizeUser} / {@code normalizeGroup} /
 * {@code normalizeEntryGroup} in {@code sandbox/users.ts}.
 *
 * <p>Names are trimmed and must stay non-empty — the error texts are the TS ones. A group's member
 * list is preserved only when it was declared: {@code null} stays {@code null} rather than becoming
 * an empty list, because "no members declared" and "declared empty" serialize differently.
 */
public final class SandboxMembership {

    private SandboxMembership() {
    }

    /** Normalizes a user declared as a bare name. */
    public static SandboxUser normalizeUser(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Sandbox user name must be non-empty.");
        }
        return new SandboxUser(trimmed, null, null, null);
    }

    /**
     * Normalizes a user record, keeping its uid/gid/description but trimming the name.
     *
     * <p>The TS user has no uid/gid; those fields exist only in this port's manifest records, so they
     * are carried through untouched.
     */
    public static SandboxUser normalizeUser(SandboxUser user) {
        if (user == null) {
            throw new IllegalArgumentException("Sandbox user name must be non-empty.");
        }
        String trimmed = user.name() == null ? "" : user.name().trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Sandbox user name must be non-empty.");
        }
        return new SandboxUser(trimmed, user.uid(), user.gid(), user.description());
    }

    /** Normalizes a group: trimmed name plus normalized members when any were declared. */
    public static SandboxGroup normalizeGroup(SandboxGroup group) {
        if (group == null) {
            throw new IllegalArgumentException("Sandbox group name must be non-empty.");
        }
        String trimmed = group.name() == null ? "" : group.name().trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Sandbox group name must be non-empty.");
        }
        List<SandboxUser> users = null;
        if (group.users() != null) {
            List<SandboxUser> normalized = new ArrayList<>(group.users().size());
            for (SandboxUser user : group.users()) {
                normalized.add(normalizeUser(user));
            }
            users = normalized;
        }
        return new SandboxGroup(trimmed, group.gid(), group.description(), users);
    }

    /** True when the group declares a member list (even an empty one). */
    public static boolean declaresMembers(SandboxGroup group) {
        return group != null && group.users() != null;
    }

    /**
     * Normalizes whichever entry-group form the caller supplied. Mirrors
     * {@code normalizeEntryGroup}, which dispatches on {@code 'users' in group}.
     *
     * <p>Java has no structural {@code in} check, so the runtime type decides: a {@link SandboxGroup}
     * is a group, a {@link SandboxUser} or a bare name is a user.</p>
     */
    public static Object normalizeEntryGroup(Object group) {
        if (group instanceof SandboxGroup sandboxGroup) {
            return normalizeGroup(sandboxGroup);
        }
        if (group instanceof SandboxUser user) {
            return normalizeUser(user);
        }
        if (group instanceof String name) {
            return normalizeUser(name);
        }
        throw new IllegalArgumentException(
                "Sandbox entry group must be a user name, a user, or a group.");
    }
}
