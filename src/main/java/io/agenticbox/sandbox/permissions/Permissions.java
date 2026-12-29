package io.agenticbox.sandbox.permissions;

import static io.agenticbox.sandbox.permissions.FileMode.ALL;
import static io.agenticbox.sandbox.permissions.FileMode.EXEC;
import static io.agenticbox.sandbox.permissions.FileMode.NONE;
import static io.agenticbox.sandbox.permissions.FileMode.READ;
import static io.agenticbox.sandbox.permissions.FileMode.WRITE;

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
