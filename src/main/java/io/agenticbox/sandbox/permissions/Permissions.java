package io.agenticbox.sandbox.permissions;

import static io.agenticbox.sandbox.permissions.FileMode.ALL;
import static io.agenticbox.sandbox.permissions.FileMode.EXEC;
import static io.agenticbox.sandbox.permissions.FileMode.NONE;
import static io.agenticbox.sandbox.permissions.FileMode.READ;
import static io.agenticbox.sandbox.permissions.FileMode.WRITE;

import java.util.Map;
import java.util.Objects;

/**
 * Unix entry permissions with owner/group/other triplets plus directory and
 * sticky flags. Mirrors {@code Permissions} in permissions.ts.
 */
public final class Permissions {
    /** TS {@code DEFAULT_SANDBOX_ENTRY_PERMISSIONS}: 0755 files, dirs share owner bits. */
    public static final Permissions DEFAULT_SANDBOX_ENTRY_PERMISSIONS =
            new Permissions(ALL.bits(), READ.bits() | EXEC.bits(), READ.bits() | EXEC.bits(), false, false);

    private final int owner;
    private final int group;
    private final int other;
    private final boolean directory;
    private final boolean sticky;

    public Permissions(int owner, int group, int other, boolean directory, boolean sticky) {
        this.owner = normalizeBits(owner, "owner");
        this.group = normalizeBits(group, "group");
        this.other = normalizeBits(other, "other");
        this.directory = directory;
        this.sticky = sticky;
    }

    public Permissions(int owner, int group, int other) {
        this(owner, group, other, false, false);
    }

    /** From a record-like init with nullable fields (mirrors {@code PermissionsInit}). */
    public Permissions(Integer owner, Integer group, Integer other, Boolean directory, Boolean sticky) {
        this.owner = normalizeBits(owner == null ? ALL.bits() : owner, "owner");
        this.group = normalizeBits(group == null ? NONE.bits() : group, "group");
        this.other = normalizeBits(other == null ? NONE.bits() : other, "other");
        this.directory = directory != null && directory;
        this.sticky = sticky != null && sticky;
    }

    public Permissions() {
        this(ALL.bits(), NONE.bits(), NONE.bits(), false, false);
    }

    public static Permissions fromMode(int mode) {
        return new Permissions(
                (mode >> 6) & 0b111,
                (mode >> 3) & 0b111,
                mode & 0b111,
                (mode & 040000) != 0,
                (mode & 01000) != 0);
    }

    /**
     * Parses an {@code ls}-style 10- or 11-character permission string (e.g.
     * {@code -rwxr-xr-x} or {@code drwxrwxrwt}).
     */
    public static Permissions fromString(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Invalid permissions string: null");
        }
        String permissions = value;
        if (permissions.length() == 11) {
            char last = permissions.charAt(10);
            if (last == '.' || last == '@' || last == '+') {
                permissions = permissions.substring(0, 10);
            }
        }
        if (permissions.length() != 10) {
            throw new IllegalArgumentException("Invalid permissions string length: " + value);
        }
        char type = permissions.charAt(0);
        if (type != 'd' && type != '-') {
            throw new IllegalArgumentException("Invalid permissions type: " + value);
        }
        char otherExec = permissions.charAt(9);
        boolean sticky = otherExec == 't' || otherExec == 'T';
        return new Permissions(
                parseTriplet(permissions.substring(1, 4)),
                parseTriplet(permissions.substring(4, 7)),
                parseTriplet(permissions.substring(7, 10)),
                type == 'd',
                sticky);
    }

    public int owner() {
        return owner;
    }

    public int group() {
        return group;
    }

    public int other() {
        return other;
    }

    public boolean directory() {
        return directory;
    }

    public boolean sticky() {
        return sticky;
    }

    public int toMode() {
        return (directory ? 040000 : 0)
                | (sticky ? 01000 : 0)
                | (owner << 6)
                | (group << 3)
                | other;
    }

    /** The normalized record form, omitting a disabled sticky bit. */
    public PermissionsValue normalized() {
        return PermissionsValue.of(this);
    }

    /**
     * Parses any {@code PermissionsInit} shape: {@code null}, an existing {@link Permissions},
     * a mode integer, an {@code ls}-style string, or a record-like {@link Map} whose absent
     * fields fall back to TS defaults (owner 7, group 0, other 0, not a directory, no sticky).
     *
     * @throws IllegalArgumentException for an unsupported shape or invalid bits
     */
    public static Permissions fromInit(Object init) {
        if (init == null) return new Permissions();
        if (init instanceof Permissions permissions) return permissions;
        if (init instanceof Number mode) return fromMode(mode.intValue());
        if (init instanceof String text) return fromString(text);
        if (init instanceof Map<?, ?> map) {
            Object owner = map.get("owner");
            Object group = map.get("group");
            Object other = map.get("other");
            Object directory = map.get("directory");
            Object sticky = map.get("sticky");
            if (sticky != null && !(sticky instanceof Boolean)) {
                throw new IllegalArgumentException("Permission sticky must be a boolean.");
            }
            return new Permissions(
                    owner == null ? ALL.bits() : asInteger(owner, "owner"),
                    group == null ? NONE.bits() : asInteger(group, "group"),
                    other == null ? NONE.bits() : asInteger(other, "other"),
                    Boolean.TRUE.equals(directory),
                    Boolean.TRUE.equals(sticky));
        }
        throw new IllegalArgumentException(
                "Permissions must be a mode, a string, a permissions record or Permissions, got "
                        + init.getClass().getName());
    }

    /** The {@code normalizePermissions} helper from permissions.ts. */
    public static PermissionsValue normalize(Object init) {
        return fromInit(init).normalized();
    }

    /** The {@code permissionsForSandboxEntry} helper: absent permissions mean the default 0755. */
    public static Permissions forSandboxEntry(Object init) {
        return init == null ? DEFAULT_SANDBOX_ENTRY_PERMISSIONS : fromInit(init);
    }

    private static int asInteger(Object value, String label) {
        if (value instanceof Number number && number.doubleValue() == number.intValue()) {
            return number.intValue();
        }
        throw new IllegalArgumentException(
                "Permission " + label + " bits must be an integer from 0 to 7.");
    }

    /** Shared bit validation, also used by {@link PermissionsValue}. */
    static int checkBits(int value, String label) {
        if (value < 0 || value > 0b111) {
            throw new IllegalArgumentException(
                    "Permission " + label + " bits must be an integer from 0 to 7.");
        }
        return value;
    }

    @Override
    public String toString() {
        return (directory ? "d" : "-")
                + formatTriplet(owner, false)
                + formatTriplet(group, false)
                + formatTriplet(other, sticky);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Permissions that)) {
            return false;
        }
        return owner == that.owner
                && group == that.group
                && other == that.other
                && directory == that.directory
                && sticky == that.sticky;
    }

    @Override
    public int hashCode() {
        return Objects.hash(owner, group, other, directory, sticky);
    }

    private static int parseTriplet(String value) {
        if (value.length() != 3) {
            throw new IllegalArgumentException("Invalid permissions triplet: " + value);
        }
        int mode = 0;
        if (value.charAt(0) == 'r') {
            mode |= READ.bits();
        } else if (value.charAt(0) != '-') {
            throw new IllegalArgumentException("Invalid read flag: " + value);
        }
        if (value.charAt(1) == 'w') {
            mode |= WRITE.bits();
        } else if (value.charAt(1) != '-') {
            throw new IllegalArgumentException("Invalid write flag: " + value);
        }
        char exec = value.charAt(2);
        if (exec == 'x' || exec == 's' || exec == 't') {
            mode |= EXEC.bits();
        } else if (exec != '-' && exec != 'S' && exec != 'T') {
            throw new IllegalArgumentException("Invalid exec flag: " + value);
        }
        return mode;
    }

    private static String formatTriplet(int value, boolean sticky) {
        StringBuilder sb = new StringBuilder(3);
        sb.append((value & READ.bits()) != 0 ? 'r' : '-');
        sb.append((value & WRITE.bits()) != 0 ? 'w' : '-');
        sb.append(sticky
                ? (value & EXEC.bits()) != 0 ? 't' : 'T'
                : (value & EXEC.bits()) != 0 ? 'x' : '-');
        return sb.toString();
    }

    private static int normalizeBits(int value, String label) {
        if (value < 0 || value > 0b111) {
            throw new IllegalArgumentException("Permission " + label + " bits must be an integer from 0 to 7.");
        }
        return value;
    }
}
