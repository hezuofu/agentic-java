package io.agenticbox.sandbox.capabilities;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses the YAML frontmatter of a SKILL.md file. Mirrors {@code parseSkillFrontmatter} in
 * {@code sandbox/capabilities/skills.ts}, including its subset-of-YAML rules: block scalars
 * ({@code |} and {@code >}) with optional indentation indicators, quoted scalars, folded plain
 * scalars, and metadata comments.
 *
 * <p>Only the top-level keys are read. Nested mappings are ignored rather than flattened, because a
 * skill's {@code name}/{@code description} are the only values the sandbox consumes.
 */
public final class SandboxSkillFrontmatter {
    private static final Pattern BLOCK_HEADER = Pattern.compile(
        "^([>|])(?:([1-9])[+-]?|[+-]([1-9])?)?(?:[ \\t]+#.*)?$");
    private static final String PLAIN_SCALAR_INDICATORS = "[]{},#&*!|>'\"%@`";
    private static final Pattern INDICATOR = Pattern.compile("^[-?](?:[ \\t]|$).*");
    private static final Pattern MAPPING_KEY = Pattern.compile(".*:(?:[ \\t]|$).*");

    private SandboxSkillFrontmatter() {
    }

    /** Returns the frontmatter keys, or an empty map when the document has no frontmatter. */
    public static Map<String, String> parse(String markdown) {
        Map<String, String> metadata = new LinkedHashMap<>();
        if (markdown == null) {
            return metadata;
        }
        List<String> lines = List.of(markdown.split("\\r?\\n", -1));
        if (lines.isEmpty() || !"---".equals(lines.get(0).trim())) {
            return metadata;
        }
        int delimiterIndent = indent(lines.get(0));
        int endIndex = -1;
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index);
            if ("---".equals(line.trim()) && indent(line) <= delimiterIndent) {
                endIndex = index;
                break;
            }
        }
        if (endIndex == -1) {
            return metadata;
        }

        Integer rootIndent = null;
        int index = 1;
        while (index < endIndex) {
            String line = lines.get(index++);
            String stripped = line.trim();
            int delimiterIndex = stripped.indexOf(':');
            if (stripped.isEmpty() || stripped.startsWith("#") || delimiterIndex == -1) {
                continue;
            }
            String key = stripped.substring(0, delimiterIndex).trim();
            String rawValue = stripped.substring(delimiterIndex + 1).trim();
            if (key.isEmpty()) {
                continue;
            }
            int keyIndent = indent(line);
            if (rootIndent == null) {
                rootIndent = keyIndent;
            }
            if (keyIndent != rootIndent) {
                continue;
            }

            Matcher blockHeader = BLOCK_HEADER.matcher(rawValue);
            boolean isBlock = blockHeader.matches();
            String explicitIndent = null;
            String style = "|";
            if (isBlock) {
                style = blockHeader.group(1);
                explicitIndent = blockHeader.group(2) != null
                    ? blockHeader.group(2)
                    : blockHeader.group(3);
            }
            Integer contentIndent = explicitIndent != null
                ? keyIndent + Integer.parseInt(explicitIndent)
                : null;
            List<String> body = new ArrayList<>();
            while (index < endIndex) {
                String next = lines.get(index);
                if (!isBlock && next.stripLeading().startsWith("#")) {
                    index++;
                    continue;
                }
                if (!next.trim().isEmpty()) {
                    int nextIndent = indent(next);
                    if (nextIndent < (contentIndent != null ? contentIndent : keyIndent + 1)) {
                        break;
                    }
                    if (isBlock && contentIndent == null) {
                        contentIndent = nextIndent;
                    }
                }
                body.add(next);
                index++;
            }

            if (isBlock) {
                List<String> content = new ArrayList<>();
                int sliceFrom = contentIndent != null ? contentIndent : 0;
                for (String bodyLine : body) {
                    content.add(bodyLine.length() > sliceFrom ? bodyLine.substring(sliceFrom) : "");
                }
                String value = "|".equals(style) ? String.join("\n", content) : fold(content);
                metadata.put(key, value.trim());
            } else if (rawValue.startsWith("\"") || rawValue.startsWith("'")) {
                metadata.put(key, unquote(rawValue));
            } else if (!rawValue.isEmpty() || ("description".equals(key) && startsWithPlainScalar(body))) {
                List<String> folded = new ArrayList<>();
                folded.add(rawValue);
                for (String bodyLine : body) {
                    folded.add(bodyLine.trim());
                }
                metadata.put(key, fold(folded));
            } else {
                metadata.put(key, "");
            }
        }
        return metadata;
    }

    private static boolean startsWithPlainScalar(List<String> body) {
        String first = null;
        for (String line : body) {
            if (!line.trim().isEmpty()) {
                first = line.trim();
                break;
            }
        }
        if (first == null) {
            return false;
        }
        // An inline comment marks the end of the scalar, so it is not part of the indicator check.
        int comment = first.indexOf(" #");
        int tabComment = first.indexOf("\t#");
        int cut = comment == -1 ? tabComment : (tabComment == -1 ? comment
            : Math.min(comment, tabComment));
        String value = cut == -1 ? first : first.substring(0, cut);
        return (value.isEmpty() || PLAIN_SCALAR_INDICATORS.indexOf(value.charAt(0)) == -1)
            && !INDICATOR.matcher(value).matches()
            && !MAPPING_KEY.matcher(value).matches();
    }

    private static int indent(String line) {
        int index = 0;
        while (index < line.length() && line.charAt(index) == ' ') {
            index++;
        }
        return index;
    }

    private static String fold(List<String> lines) {
        StringBuilder folded = new StringBuilder();
        String previous = "";
        int blankLines = 0;
        boolean started = false;
        for (String line : lines) {
            if (line == null || line.isEmpty()) {
                blankLines++;
                continue;
            }
            if (started) {
                boolean moreIndented = startsWithSpaceOrTab(previous) || startsWithSpaceOrTab(line);
                if (moreIndented) {
                    folded.append("\n".repeat(blankLines + 1));
                } else if (blankLines > 0) {
                    folded.append("\n".repeat(blankLines));
                } else {
                    folded.append(' ');
                }
            }
            folded.append(line);
            previous = line;
            blankLines = 0;
            started = true;
        }
        return folded.toString();
    }

    private static boolean startsWithSpaceOrTab(String value) {
        return !value.isEmpty() && (value.charAt(0) == ' ' || value.charAt(0) == '\t');
    }

    private static String unquote(String value) {
        if (value.length() >= 2
            && value.charAt(0) == value.charAt(value.length() - 1)
            && (value.charAt(0) == '"' || value.charAt(0) == '\'')) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }
}
