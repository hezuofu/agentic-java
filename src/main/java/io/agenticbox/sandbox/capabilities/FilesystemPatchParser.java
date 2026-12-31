package io.agenticbox.sandbox.capabilities;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import java.util.ArrayList;
import java.util.List;

/**
 * Parser for the {@code apply_patch} function-tool input, mirroring
 * {@code parseApplyPatchInput} and its helpers in
 * {@code src/sandbox/capabilities/filesystem.ts}.
 *
 * <p>Two shapes are accepted: the freeform {@code *** Begin Patch} format the hosted tool speaks,
 * and structured JSON ({@code {patch}}, {@code {command:["apply_patch", patch]}},
 * {@code {operations:[...]}}, {@code {operation}}, a bare operation object, or an array of
 * operations). Error strings are carried verbatim from the reference so the model sees the same
 * guidance.</p>
 */
public final class FilesystemPatchParser {

    static final String BEGIN_PATCH = "*** Begin Patch";
    static final String END_PATCH = "*** End Patch";
    static final String ADD_FILE = "*** Add File: ";
    static final String DELETE_FILE = "*** Delete File: ";
    static final String UPDATE_FILE = "*** Update File: ";
    static final String MOVE_TO = "*** Move to: ";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FilesystemPatchParser() {
    }

    /** Parse outcome: either operations or one verbatim error message. */
    public sealed interface Result permits Ok, Failure {
    }

    /** Successful parse. */
    public record Ok(List<ApplyPatchOperation> operations) implements Result {
        public Ok {
            operations = List.copyOf(operations);
        }
    }

    /** Failed parse carrying the message the model should see. */
    public record Failure(String error) implements Result {
    }

    /** Parses raw tool input: freeform when it starts with the begin marker, JSON otherwise. */
    public static Result parseInput(String rawInput) {
        String raw = rawInput == null ? "" : rawInput;
        String trimmedStart = stripLeadingWhitespace(raw);
        if (trimmedStart.startsWith(BEGIN_PATCH)) {
            return parseFreeform(trimmedStart);
        }
        JsonNode payload;
        try {
            payload = MAPPER.readTree(raw);
        } catch (Exception ex) {
            return new Failure("Invalid apply_patch JSON: " + messageOf(ex));
        }
        return parsePayload(payload);
    }

    /** Parses an already-decoded JSON payload. */
    public static Result parsePayload(JsonNode payload) {
        if (payload == null) {
            return new Failure("apply_patch input must be an object or array.");
        }
        if (payload.isTextual()) {
            return parseFreeform(payload.asText());
        }
        if (payload.isArray()) {
            return parseStructured(payload);
        }
        if (!payload.isObject()) {
            return new Failure("apply_patch input must be an object or array.");
        }
        JsonNode patch = payload.get("patch");
        if (patch != null && patch.isTextual()) {
            return parseFreeform(patch.asText());
        }
        JsonNode command = payload.get("command");
        if (command != null && command.isArray()) {
            JsonNode commandName = command.size() > 0 ? command.get(0) : null;
            JsonNode commandPatch = command.size() > 1 ? command.get(1) : null;
            if (commandName != null && "apply_patch".equals(commandName.asText())
                    && commandPatch != null && commandPatch.isTextual()) {
                return parseFreeform(commandPatch.asText());
            }
        }
        JsonNode operations = payload.get("operations");
        if (operations != null && operations.isArray()) {
            return parseStructured(operations);
        }
        JsonNode operation = payload.get("operation");
        if (operation != null && !operation.isNull()) {
            return parseStructured(MAPPER.createArrayNode().add(operation));
        }
        return parseStructured(MAPPER.createArrayNode().add(payload));
    }

    private static Result parseStructured(JsonNode payloads) {
        List<ApplyPatchOperation> operations = new ArrayList<>();
        for (JsonNode payload : payloads) {
            try {
                operations.add(ApplyPatchOperation.fromJson(payload));
            } catch (RuntimeException ex) {
                return new Failure("Invalid apply_patch operation: " + messageOf(ex));
            }
        }
        if (operations.isEmpty()) {
            return new Failure("apply_patch input must include an operation.");
        }
        return new Ok(operations);
    }

    // ------------------------------------------------------------------
    // freeform format
    // ------------------------------------------------------------------

    /** Parsed operation plus where the parser resumes. */
    private record Step(ApplyPatchOperation operation, int nextIndex) {
    }

    /** Either a parsed step or an error message. */
    private record StepResult(Step step, String error) {
        static StepResult ok(Step step) {
            return new StepResult(step, null);
        }

        static StepResult failure(String error) {
            return new StepResult(null, error);
        }
    }

    /** Parses the {@code *** Begin Patch} / {@code *** End Patch} format. */
    public static Result parseFreeform(String rawPatch) {
        List<String> lines = new ArrayList<>(List.of(rawPatch.split("\r?\n", -1)));
        // String.split keeps a trailing empty field, which matches the `lines.at(-1) === ''` pop.
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        if (lines.isEmpty() || !lines.get(0).equals(BEGIN_PATCH)) {
            return new Failure("apply_patch input must start with \"" + BEGIN_PATCH + "\".");
        }
        if (lines.size() < 2 || !lines.get(lines.size() - 1).equals(END_PATCH)) {
            return new Failure("apply_patch input must end with \"" + END_PATCH + "\".");
        }

        List<ApplyPatchOperation> operations = new ArrayList<>();
        int index = 1;
        while (index < lines.size() - 1) {
            String line = lines.get(index);
            StepResult parsed;
            if (line.startsWith(ADD_FILE)) {
                parsed = parseAddFile(lines, index);
            } else if (line.startsWith(DELETE_FILE)) {
                parsed = parseDeleteFile(lines, index);
            } else if (line.startsWith(UPDATE_FILE)) {
                parsed = parseUpdateFile(lines, index);
            } else {
                return new Failure("Invalid apply_patch file operation header: " + line);
            }
            if (parsed.error() != null) {
                return new Failure(parsed.error());
            }
            operations.add(parsed.step().operation());
            index = parsed.step().nextIndex();
        }

        if (operations.isEmpty()) {
            return new Failure("apply_patch input must include at least one file operation.");
        }
        return new Ok(operations);
    }

    private static StepResult parseAddFile(List<String> lines, int startIndex) {
        String header = lines.get(startIndex);
        String path = parsePatchHeader(header, ADD_FILE);
        if (path == null) {
            return StepResult.failure("Missing path in apply_patch header: " + header);
        }
        int index = startIndex + 1;
        List<String> diffLines = new ArrayList<>();
        while (index < lines.size() - 1 && !isFileOperationHeader(lines.get(index))) {
            String line = lines.get(index);
            if (!line.startsWith("+")) {
                return StepResult.failure("Invalid Add File line: " + line);
            }
            diffLines.add(line);
            index++;
        }
        if (diffLines.isEmpty()) {
            return StepResult.failure(
                    "Add File patch for " + path + " must include at least one + line.");
        }
        return StepResult.ok(new Step(
                new ApplyPatchOperation.CreateFile(path, joinDiff(diffLines)), index));
    }

    private static StepResult parseDeleteFile(List<String> lines, int startIndex) {
        String header = lines.get(startIndex);
        String path = parsePatchHeader(header, DELETE_FILE);
        if (path == null) {
            return StepResult.failure("Missing path in apply_patch header: " + header);
        }
        int index = startIndex + 1;
        if (index < lines.size() - 1 && !isFileOperationHeader(lines.get(index))) {
            return StepResult.failure(
                    "Delete File patch for " + path + " must not include a diff.");
        }
        return StepResult.ok(new Step(new ApplyPatchOperation.DeleteFile(path), index));
    }

    private static StepResult parseUpdateFile(List<String> lines, int startIndex) {
        String header = lines.get(startIndex);
        String path = parsePatchHeader(header, UPDATE_FILE);
        if (path == null) {
            return StepResult.failure("Missing path in apply_patch header: " + header);
        }

        int index = startIndex + 1;
        String moveTo = null;
        if (index < lines.size() - 1 && lines.get(index).startsWith(MOVE_TO)) {
            String parsedMoveTo = parsePatchHeader(lines.get(index), MOVE_TO);
            if (parsedMoveTo == null) {
                return StepResult.failure(
                        "Missing path in apply_patch header: " + lines.get(index));
            }
            moveTo = parsedMoveTo;
            index++;
        }

        List<String> diffLines = new ArrayList<>();
        while (index < lines.size() - 1 && !isFileOperationHeader(lines.get(index))) {
            diffLines.add(lines.get(index));
            index++;
        }
        if (diffLines.isEmpty() && moveTo == null) {
            return StepResult.failure("Update File patch for " + path + " must include a hunk.");
        }

        return StepResult.ok(new Step(new ApplyPatchOperation.UpdateFile(
                path, diffLines.isEmpty() ? "" : joinDiff(diffLines), moveTo), index));
    }

    private static String parsePatchHeader(String line, String prefix) {
        String path = line.substring(prefix.length()).trim();
        return path.isEmpty() ? null : path;
    }

    private static boolean isFileOperationHeader(String line) {
        return line.startsWith(ADD_FILE)
                || line.startsWith(DELETE_FILE)
                || line.startsWith(UPDATE_FILE);
    }

    private static String joinDiff(List<String> lines) {
        return String.join("\n", lines) + "\n";
    }

    private static String stripLeadingWhitespace(String value) {
        int index = 0;
        while (index < value.length() && Character.isWhitespace(value.charAt(index))) {
            index++;
        }
        return value.substring(index);
    }

    private static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isEmpty() ? error.toString() : message;
    }
}
