package io.agenticbox.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.UnaryOperator;

public final class ApplyDiff {
    public enum Mode { DEFAULT, CREATE }
    private static final String LF = Character.toString(10);
    private static final String CR = Character.toString(13);
    private static final String END_FILE = "*** End of File";
    private static final List<String> TERMINATORS = List.of("*** End Patch", "*** Update File:", "*** Delete File:", "*** Add File:");

    private ApplyDiff() {}

    public static String apply(String input, String diff) { return apply(input, diff, Mode.DEFAULT); }

    public static String apply(String input, String diff, Mode mode) {
        var lines = new ArrayList<>(Arrays.asList(diff.split(LF, -1)));
        lines.replaceAll(line -> line.endsWith(CR) ? line.substring(0, line.length() - 1) : line);
        if (lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
        if (mode == Mode.CREATE) {
            var added = new ArrayList<String>();
            for (var line : lines) {
                if (terminator(line)) break;
                if (!line.startsWith("+")) throw error("Invalid add file line");
                added.add(line.substring(1));
            }
            return String.join(LF, added);
        }

        String normalized = input.replace(CR + LF, LF);
        String ending = input.contains(CR + LF) && !input.replace(CR + LF, "").contains(LF) ? CR + LF : LF;
        var original = Arrays.asList((ending.equals(LF) ? input : normalized).split(LF, -1));
        var output = new ArrayList<String>();
        int patchIndex = 0, cursor = 0, copied = 0;
        while (patchIndex < lines.size() && !terminator(lines.get(patchIndex)) && !lines.get(patchIndex).startsWith(END_FILE)) {
            int anchorCount = 0;
            var anchors = new ArrayList<String>();
            while (patchIndex < lines.size()) {
                var line = lines.get(patchIndex);
                if (!line.equals("@@") && !line.startsWith("@@ ")) break;
                patchIndex++;
                anchorCount++;
                if (line.length() > 3 && !line.substring(3).isBlank()) anchors.add(line.substring(3));
            }
            if (anchorCount == 0 && cursor != 0) throw error("Invalid section header");
            for (int i = 0; i < anchors.size(); i++) {
                var anchor = anchors.get(i);
                int match = findAnchor(original, anchor, cursor, i > 0);
                if (match >= 0) cursor = Math.max(cursor, match + 1);
                else if (anchorCount > 1) throw error("Invalid anchor");
            }

            var context = new ArrayList<String>();
            var edits = new ArrayList<Edit>();
            int section = patchIndex;
            while (patchIndex < lines.size()) {
                var line = lines.get(patchIndex);
                if (line.startsWith("@@") || terminator(line) || line.startsWith(END_FILE) || line.equals("***")) break;
                patchIndex++;
                char type = line.isEmpty() ? ' ' : line.charAt(0);
                if (type != ' ' && type != '-' && type != '+') throw error("Invalid patch line");
                String value = line.isEmpty() ? "" : line.substring(1);
                edits.add(new Edit(type, value));
                if (type != '+') context.add(value);
            }
            boolean eof = patchIndex < lines.size() && lines.get(patchIndex).equals(END_FILE);
            if (eof) patchIndex++;
            else if (section == patchIndex) throw error("Empty patch section");

            int match = findContext(original, context, cursor, eof);
            if (match < 0) throw error(eof ? "Invalid EOF context" : "Invalid patch context");
            // Track edits in original coordinates so the offsets do not depend on prior insertions.
            int position = match;
            for (int i = 0; i < edits.size();) {
                if (edits.get(i).type() == ' ') { position++; i++; continue; }
                if (position < copied) throw error("Overlapping patch chunks");
                output.addAll(original.subList(copied, position));
                while (i < edits.size() && edits.get(i).type() != ' ') {
                    var edit = edits.get(i++);
                    if (edit.type() == '+') output.add(edit.value());
                    else position++;
                }
                copied = position;
            }
            cursor = match + context.size();
        }
        output.addAll(original.subList(copied, original.size()));
        return String.join(ending, output);
    }

    private record Edit(char type, String value) {}

    private static int findAnchor(List<String> original, String anchor, int start, boolean forwardOnly) {
        for (UnaryOperator<String> key : List.<UnaryOperator<String>>of(UnaryOperator.identity(), String::strip)) {
            var expected = key.apply(anchor);
            for (int i = forwardOnly ? start : 0; i < original.size(); i++) {
                if (key.apply(original.get(i)).equals(expected)) return i;
            }
        }
        return -1;
    }

    private static int findContext(List<String> original, List<String> context, int start, boolean eof) {
        if (!eof) return find(original, context, start);
        int size = original.size();
        var lines = size > 1 && original.get(size - 1).isEmpty() ? original.subList(0, size - 1) : original;
        int match = find(lines, context, Math.max(0, lines.size() - context.size()));
        return match < 0 ? find(lines, context, Math.min(start, lines.size())) : match;
    }

    private static int find(List<String> lines, List<String> context, int start) {
        if (context.isEmpty()) return start;
        for (UnaryOperator<String> key : List.<UnaryOperator<String>>of(UnaryOperator.identity(), String::stripTrailing, String::strip)) {
            for (int i = start; i <= lines.size() - context.size(); i++) {
                int j = 0;
                while (j < context.size() && key.apply(lines.get(i + j)).equals(key.apply(context.get(j)))) j++;
                if (j == context.size()) return i;
            }
        }
        return -1;
    }

    private static boolean terminator(String line) { return TERMINATORS.stream().anyMatch(line::startsWith); }
    private static IllegalArgumentException error(String message) { return new IllegalArgumentException(message); }
}
