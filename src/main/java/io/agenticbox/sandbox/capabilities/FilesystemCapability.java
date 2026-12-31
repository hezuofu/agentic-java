package io.agenticbox.sandbox.capabilities;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.agenticbox.Agent;
import io.agenticbox.error.UserError;
import io.agenticbox.Model;
import io.agenticbox.sandbox.runtime.SandboxSpans;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.ViewImageArgs;
import io.agenticbox.tools.hosted.ApplyPatchOperation;
import io.agenticbox.tools.hosted.ApplyPatchResult;
import io.agenticbox.tools.hosted.ApplyPatchTool;
import io.agenticbox.tools.hosted.ApplyPatchToolOptions;
import io.agenticbox.tools.hosted.Editor;
import io.agenticbox.tools.hosted.EditorInvocationContext;
import io.agenticbox.tools.hosted.RunContext;
import io.agenticbox.tracing.Span;
import io.agenticbox.tracing.Trace;
import io.agenticbox.types.protocol.ToolOutputImage;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Filesystem capability, mirroring {@code FilesystemCapability} in
 * {@code src/sandbox/capabilities/filesystem.ts}.
 *
 * <p>Contributes {@code view_image} plus {@code apply_patch}. The transport each tool uses follows
 * the bound model: structured-output models get the hosted {@code apply_patch} and an
 * image-typed {@code view_image}; Chat Completions models get the JSON-parsing function tool and a
 * data-URL string, exactly like the reference.</p>
 *
 * <p><b>Port note:</b> the session SPI reports "no image support" by returning {@code null} from
 * {@code viewImage(...)} (the reference tests for the method itself), so an unimplemented backend
 * throws {@link #MISSING_VIEW_IMAGE_MESSAGE} rather than reporting an empty image.</p>
 */
public class FilesystemCapability extends Capability {

    /** The capability type string. */
    public static final String TYPE = "filesystem";

    /** Message used when the bound session cannot supply an editor. */
    public static final String MISSING_EDITOR_MESSAGE =
            "Filesystem sandbox sessions must provide createEditor().";

    /** Message used when the bound session cannot render images. */
    public static final String MISSING_VIEW_IMAGE_MESSAGE =
            "Filesystem sandbox sessions must provide viewImage().";

    /** Description of the structured-output {@code view_image}. */
    public static final String VIEW_IMAGE_STRUCTURED_DESCRIPTION =
            "Returns an image output from a path in the sandbox workspace or an explicitly "
                    + "granted sandbox path.";

    /** Description of the text-transport {@code view_image}. */
    public static final String VIEW_IMAGE_TEXT_DESCRIPTION =
            "Returns an image from a path in the sandbox workspace or an explicitly granted "
                    + "sandbox path as a data URL or reference string.";

    /** Shared path-parameter description for {@code view_image}. */
    public static final String VIEW_IMAGE_PATH_DESCRIPTION =
            "Path to an image file in the sandbox workspace or an explicitly granted sandbox path";

    /** Description of the function-tool fallback for {@code apply_patch}. */
    public static final String APPLY_PATCH_DESCRIPTION =
            "Applies a create, update, move, or delete file patch in the sandbox workspace. "
                    + "Accepts a freeform patch string or structured apply_patch operations.";

    private static final Pattern NOT_FOUND = Pattern.compile("not found", Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_A_FILE =
            Pattern.compile("not a file", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOO_LARGE = Pattern.compile(
            "exceeds the 10 MB limit|exceeded the allowed size", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNSUPPORTED = Pattern.compile(
            "unsupported image format|not a supported image", Pattern.CASE_INSENSITIVE);

    private final FilesystemArgs args;

    public FilesystemCapability() {
        this(FilesystemArgs.DEFAULT);
    }

    public FilesystemCapability(FilesystemArgs args) {
        this.args = args == null ? FilesystemArgs.DEFAULT : args;
    }

    /** Factory mirroring {@code filesystem(args)}. */
    public static FilesystemCapability filesystem() {
        return new FilesystemCapability();
    }

    /** Factory mirroring {@code filesystem(args)}. */
    public static FilesystemCapability filesystem(FilesystemArgs args) {
        return new FilesystemCapability(args);
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** The configuration this capability was built with. */
    public FilesystemArgs args() {
        return args;
    }

    @Override
    public Capability copy() {
        return new FilesystemCapability(args);
    }

    /**
     * Returns the {@code view_image} and {@code apply_patch} tools for the bound session, then runs
     * them through {@code configureTools} when configured.
     */
    @Override
    public List<Object> tools() {
        SandboxSession session = requireBoundSession();
        Editor sessionEditor = session.createEditor(runAs());
        if (sessionEditor == null) {
            throw new UserError(MISSING_EDITOR_MESSAGE);
        }
        Editor editor = ScopedEditor.of(sessionEditor, workspaceScope());

        List<Object> tools = new ArrayList<>();
        tools.add(viewImageTool(session));
        tools.add(supportsApplyPatchTransport()
                ? ApplyPatchTool.applyPatchTool(ApplyPatchToolOptions.builder().editor(editor).build())
                : applyPatchFunctionTool(editor));
        return args.configure(tools);
    }

    /**
     * Wraps {@code editor} in the workspace scope when one is bound, mirroring the reference's
     * {@code scopedEditor(...)} branch.
     */
    public Editor scopedEditor(Editor editor) {
        return ScopedEditor.of(editor, workspaceScope());
    }

    /** True when the bound model can carry structured tool output (image payloads). */
    public boolean supportsStructuredToolOutputTransport() {
        return Transport.supportsStructuredToolOutputTransport(modelInstance());
    }

    /** True when the bound model can carry the hosted {@code apply_patch}. */
    public boolean supportsApplyPatchTransport() {
        return Transport.supportsApplyPatchTransport(modelInstance());
    }

    // ------------------------------------------------------------------
    // view_image
    // ------------------------------------------------------------------

    private Agent.Tool viewImageTool(SandboxSession session) {
        boolean structured = supportsStructuredToolOutputTransport();
        Model.ToolSpec spec = new Model.ToolSpec(
                "view_image",
                structured ? VIEW_IMAGE_STRUCTURED_DESCRIPTION : VIEW_IMAGE_TEXT_DESCRIPTION,
                Agent.json(viewImageParameters()));
        return new Agent.Tool(spec, (context, arguments) -> {
            String path = arguments.path("path").asText("");
            Object output = viewImage(session, path);
            if (structured) {
                return output instanceof ToolOutputImage image ? image.toJson() : new TextNode(
                        renderImageForTextTransport(output));
            }
            return new TextNode(renderImageForTextTransport(output));
        }, null, null, null, null, null);
    }

    /**
     * Reads one image, returning either a {@link ToolOutputImage} or the model-facing error string.
     * The span carries the anchored path and the run-as identity under {@code sandbox.view_image}.
     */
    public Object viewImage(SandboxSession session, String path) {
        String effectivePath = workspaceScope() == null ? path : workspaceScope().anchor(path);
        try {
            return withSandboxSpan("sandbox.view_image", spanData(effectivePath), () -> {
                ToolOutputImage image = session.viewImage(new ViewImageArgs(effectivePath, runAs()));
                if (image == null) {
                    throw new UserError(MISSING_VIEW_IMAGE_MESSAGE);
                }
                return (Object) image;
            });
        } catch (RuntimeException ex) {
            return renderViewImageError(path, ex);
        }
    }

    private Map<String, Object> spanData(String effectivePath) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("path", effectivePath);
        // Absent identity is omitted rather than sent as null: SandboxEvent copies with Map.copyOf,
        // which rejects null values, and the reference simply leaves run_as undefined.
        if (runAs() != null) {
            data.put("run_as", runAs());
        }
        return data;
    }

    /** Mirrors {@code renderImageForTextTransport}. */
    public static String renderImageForTextTransport(Object output) {
        if (output instanceof String text) {
            return text;
        }
        if (output instanceof ToolOutputImage image) {
            String mediaType = image.mediaType() == null || image.mediaType().isBlank()
                    ? "application/octet-stream"
                    : image.mediaType();
            return "data:" + mediaType + ";base64,"
                    + Base64.getEncoder().encodeToString(image.data());
        }
        return "No image data was returned by the sandbox session.";
    }

    /** Mirrors {@code renderViewImageError}: messages the model can act on. */
    public static String renderViewImageError(String path, Throwable error) {
        String message = error.getMessage() == null ? error.toString() : error.getMessage();
        if (NOT_FOUND.matcher(message).find()) {
            return "image path `" + path + "` was not found";
        }
        if (NOT_A_FILE.matcher(message).find()) {
            return "image path `" + path + "` is not a file";
        }
        if (TOO_LARGE.matcher(message).find()) {
            return "image path `" + path + "` exceeded the allowed size of 10MB; resize or "
                    + "compress the image and try again";
        }
        if (UNSUPPORTED.matcher(message).find()) {
            return "image path `" + path + "` is not a supported image file";
        }
        return "unable to read image at `" + path + "`: " + error.getClass().getSimpleName();
    }

    private static Map<String, Object> viewImageParameters() {
        Map<String, Object> pathProperty = new LinkedHashMap<>();
        pathProperty.put("type", "string");
        pathProperty.put("description", VIEW_IMAGE_PATH_DESCRIPTION);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", Map.of("path", pathProperty));
        schema.put("required", List.of("path"));
        schema.put("additionalProperties", false);
        return schema;
    }

    // ------------------------------------------------------------------
    // apply_patch
    // ------------------------------------------------------------------

    private Agent.Tool applyPatchFunctionTool(Editor editor) {
        Model.ToolSpec spec = new Model.ToolSpec(
                "apply_patch",
                APPLY_PATCH_DESCRIPTION,
                Agent.json(applyPatchFunctionParameters()),
                false,
                false,
                null,
                null,
                null);
        return new Agent.Tool(spec, (context, arguments) -> {
            FilesystemPatchParser.Result parsed = FilesystemPatchParser.parseInput(
                    arguments.isTextual() ? arguments.asText() : arguments.toString());
            if (parsed instanceof FilesystemPatchParser.Failure failure) {
                return new TextNode(failure.error());
            }
            List<ApplyPatchOperation> operations =
                    ((FilesystemPatchParser.Ok) parsed).operations();
            return new TextNode(applyPatchOperations(editor, operations, context));
        }, null, null, null, null, null);
    }

    /** Applies parsed operations in order, joining each output with newlines. */
    public static String applyPatchOperations(Editor editor, List<ApplyPatchOperation> operations,
                                              Agent.Context context) {
        EditorInvocationContext invocation = new EditorInvocationContext(
                new RunContext(context == null ? null : context.runId(),
                        context == null ? null : context.agent(),
                        context == null ? null : context.callId(),
                        context == null ? null : context.context(),
                        context == null ? null : context.usage(),
                        null));
        List<String> outputs = new ArrayList<>();
        for (ApplyPatchOperation operation : operations) {
            String output = applyPatchOperation(editor, operation, invocation);
            if (output != null && !output.isEmpty()) {
                outputs.add(output);
            }
        }
        return outputs.isEmpty() ? "Patch applied." : String.join("\n", outputs);
    }

    /** Mirrors {@code applyPatchOperation}: failures become text, never exceptions. */
    public static String applyPatchOperation(Editor editor, ApplyPatchOperation operation,
                                             EditorInvocationContext context) {
        ApplyPatchResult result;
        try {
            switch (operation.type()) {
                case "create_file" -> result = editor.createFile(
                        (ApplyPatchOperation.CreateFile) operation, context);
                case "update_file" -> result = editor.updateFile(
                        (ApplyPatchOperation.UpdateFile) operation, context);
                case "delete_file" -> result = editor.deleteFile(
                        (ApplyPatchOperation.DeleteFile) operation, context);
                default -> {
                    return "Unsupported apply_patch operation.";
                }
            }
        } catch (RuntimeException ex) {
            String message = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            return "Failed to apply patch: " + message;
        }

        if (result != null && result.status() == ApplyPatchResult.Status.FAILED) {
            return result.output() == null || result.output().isEmpty()
                    ? "Patch failed."
                    : "Patch failed: " + result.output();
        }
        return result == null || result.output() == null ? "Patch applied." : result.output();
    }

    /**
     * The function-tool parameter schema, mirroring {@code applyPatchFunctionParameters}: freeform
     * patch, structured operation(s), the command tuple form, and the flattened single-operation
     * fields.
     */
    public static Map<String, Object> applyPatchFunctionParameters() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("patch", Map.of(
                "type", "string",
                "description", "A freeform apply_patch payload wrapped in *** Begin Patch and "
                        + "*** End Patch."));
        properties.put("operation", Map.of(
                "type", "object",
                "description", "A single structured apply_patch operation."));
        properties.put("operations", Map.of(
                "type", "array",
                "items", Map.of("type", "object"),
                "description", "Structured apply_patch operations to apply in order."));
        properties.put("command", Map.of(
                "type", "array",
                "description", "Optional [\"apply_patch\", patch] command tuple form."));
        properties.put("type", Map.of(
                "type", "string",
                "enum", List.of("create_file", "update_file", "delete_file"),
                "description", "The patch operation to apply."));
        properties.put("path", Map.of(
                "type", "string",
                "description", "The sandbox file path to patch."));
        properties.put("diff", Map.of(
                "type", "string",
                "description", "The V4A patch diff for create_file and update_file operations."));
        properties.put("moveTo", Map.of(
                "type", "string",
                "description", "Optional destination path for update_file move operations."));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of());
        schema.put("additionalProperties", true);
        return schema;
    }

    /** Applies a parsed JSON payload; used by callers that already hold a {@link JsonNode}. */
    public static String applyPatchFromJson(Editor editor, JsonNode payload,
                                            Agent.Context context) {
        FilesystemPatchParser.Result parsed = FilesystemPatchParser.parsePayload(payload);
        if (parsed instanceof FilesystemPatchParser.Failure failure) {
            return failure.error();
        }
        return applyPatchOperations(editor, ((FilesystemPatchParser.Ok) parsed).operations(),
                context);
    }

    private <T> T withSandboxSpan(String name, Map<String, Object> data, Supplier<T> fn) {
        Object parent = tracingParent();
        if (parent instanceof Span<?> span) {
            return SandboxSpans.withSandboxSpan(name, data, ignored -> fn.get(), span);
        }
        if (parent instanceof Trace trace) {
            return SandboxSpans.withSandboxSpan(name, data, ignored -> fn.get(), trace);
        }
        return SandboxSpans.withSandboxSpan(name, data, ignored -> fn.get());
    }
}


