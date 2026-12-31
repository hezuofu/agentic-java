package io.agenticbox.sandbox.shared;

/**
 * POSIX single-quote quoting for shell command fragments. Mirrors {@code shellQuote} from
 * {@code sandbox/shared/shell.ts}: the value is wrapped in single quotes and every embedded single
 * quote is closed, escaped and reopened ({@code '} becomes {@code '\''}).
 *
 * <p>Only POSIX shells are targeted, matching the reference. Windows {@code cmd.exe} quoting is a
 * different escape model and is deliberately not attempted here.</p>
 */
public final class ShellQuote {

    private ShellQuote() {}

    public static String shellQuote(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2);
        out.append('\'');
        int previous = 0;
        int index = value.indexOf('\'');
        while (index >= 0) {
            out.append(value, previous, index).append("'\\''");
            previous = index + 1;
            index = value.indexOf('\'', previous);
        }
        out.append(value, previous, value.length());
        out.append('\'');
        return out.toString();
    }
}
