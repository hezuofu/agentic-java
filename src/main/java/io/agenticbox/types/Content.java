package io.agenticbox.types;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Objects;

/**
 * Protocol content blocks. Mirrors the TypeScript content schemas from
 * {@code types/protocol.ts} (output text, refusals, inputs, audio/image content and tool
 * outputs).
 *
 * <p>Every member carries the {@code type} discriminator returned by {@link #type()}. Union
 * fields that are a string-or-object in TypeScript (image, file, audio references) are stored
 * losslessly as {@link JsonNode} and exposed through convenience factories.
 */
public sealed interface Content extends SharedBase {

    /** The discriminated-union type discriminator. */
    String type();

    /** Serializes this content block to its JSON representation. */
    ObjectNode toJson();

    // ------------------------------------------------------------------
    // Shared sub-shapes
    // ------------------------------------------------------------------

    /** Marks the exact end of a reusable prompt prefix. Mode is always {@code explicit}. */
    record PromptCacheBreakpoint(String mode) {
        public PromptCacheBreakpoint {
            if (mode == null) {
                mode = "explicit";
            }
        }

        public static final String MODE_EXPLICIT = "explicit";

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("mode", mode);
            return node;
        }

        public static PromptCacheBreakpoint fromJson(JsonNode node) {
            String mode = TypesJson.optText(node, "mode");
            return new PromptCacheBreakpoint(mode == null ? MODE_EXPLICIT : mode);
        }
    }

    /** Inline image data (base64 or raw bytes encoded by the caller). */
    record ImageData(String data, String mediaType) {
        public ImageData {
            data = Objects.requireNonNull(data, "data");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("data", data);
            TypesJson.putText(node, "mediaType", mediaType);
            return node;
        }
    }

    /** Publicly accessible URL pointing to image content. */
    record ImageUrl(String url) {
        public ImageUrl {
            url = Objects.requireNonNull(url, "url");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("url", url);
            return node;
        }
    }

    /** OpenAI file ID referencing uploaded image content. */
    record ImageFileId(String fileId) {
        public ImageFileId {
            fileId = Objects.requireNonNull(fileId, "fileId");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("fileId", fileId);
            return node;
        }
    }

    /** Inline file data with metadata. */
    record FileData(String data, String mediaType, String filename) {
        public FileData {
            data = Objects.requireNonNull(data, "data");
            mediaType = Objects.requireNonNull(mediaType, "mediaType");
            filename = Objects.requireNonNull(filename, "filename");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("data", data);
            node.put("mediaType", mediaType);
            node.put("filename", filename);
            return node;
        }
    }

    /** Publicly accessible URL for file content. */
    record FileUrl(String url, String filename) {
        public FileUrl {
            url = Objects.requireNonNull(url, "url");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("url", url);
            TypesJson.putText(node, "filename", filename);
            return node;
        }
    }

    /** OpenAI file ID referencing uploaded content. */
    record FileId(String id, String filename) {
        public FileId {
            id = Objects.requireNonNull(id, "id");
        }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("id", id);
            TypesJson.putText(node, "filename", filename);
            return node;
        }
    }

    // ------------------------------------------------------------------
    // Content unions (mirror the TypeScript discriminated unions)
    // ------------------------------------------------------------------

    /** Content that may appear in an assistant message. */
    sealed interface AssistantContent extends Content
            permits OutputText, Refusal, AudioContent, ImageContent {
        static AssistantContent fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "output_text": return Content.OutputText.fromJson(node);
                case "refusal": return Content.Refusal.fromJson(node);
                case "audio": return Content.AudioContent.fromJson(node);
                case "image": return Content.ImageContent.fromJson(node);
                default:
                    throw new IllegalArgumentException("Unknown assistant content type: " + type);
            }
        }
    }

    /** Content that may appear in a user message. */
    sealed interface UserContent extends Content
            permits InputText, InputImage, InputFile, AudioContent {
        static UserContent fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "input_text": return Content.InputText.fromJson(node);
                case "input_image": return Content.InputImage.fromJson(node);
                case "input_file": return Content.InputFile.fromJson(node);
                case "audio": return Content.AudioContent.fromJson(node);
                default:
                    throw new IllegalArgumentException("Unknown user content type: " + type);
            }
        }
    }

    /** Content that may appear as a tool call output. */
    sealed interface ToolCallOutputContent extends Content
            permits ToolOutputText, ToolOutputImage, ToolOutputFileContent {
        static ToolCallOutputContent fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "text": return Content.ToolOutputText.fromJson(node);
                case "image": return Content.ToolOutputImage.fromJson(node);
                case "file": return Content.ToolOutputFileContent.fromJson(node);
                default:
                    throw new IllegalArgumentException("Unknown tool output content type: " + type);
            }
        }
    }

    /** Structured input_* content that may appear in a tool call output. */
    sealed interface ToolCallStructuredOutput extends Content
            permits InputText, InputImage, InputFile {
        static ToolCallStructuredOutput fromJson(JsonNode node) {
            String type = TypesJson.requireText(node, "type");
            switch (type) {
                case "input_text": return Content.InputText.fromJson(node);
                case "input_image": return Content.InputImage.fromJson(node);
                case "input_file": return Content.InputFile.fromJson(node);
                default:
                    throw new IllegalArgumentException("Unknown structured output type: " + type);
            }
        }
    }

    // ------------------------------------------------------------------
    // Content records
    // ------------------------------------------------------------------

    /** The text output from the model ({@code output_text}). */
    record OutputText(String text, JsonNode providerData) implements AssistantContent {
        public OutputText {
            text = Objects.requireNonNull(text, "text");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "output_text"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("text", text);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static OutputText fromJson(JsonNode node) {
            return new OutputText(TypesJson.requireText(node, "text"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** The refusal explanation from the model ({@code refusal}). */
    record Refusal(String refusal, JsonNode providerData) implements AssistantContent {
        public Refusal {
            refusal = Objects.requireNonNull(refusal, "refusal");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "refusal"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("refusal", refusal);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static Refusal fromJson(JsonNode node) {
            return new Refusal(TypesJson.requireText(node, "refusal"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** The raw reasoning text from the model ({@code reasoning_text}). */
    record ReasoningText(String text, JsonNode providerData) implements Content {
        public ReasoningText {
            text = Objects.requireNonNull(text, "text");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "reasoning_text"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("text", text);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ReasoningText fromJson(JsonNode node) {
            return new ReasoningText(TypesJson.requireText(node, "text"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A text input, for example a message from a user ({@code input_text}). */
    record InputText(String text, PromptCacheBreakpoint promptCacheBreakpoint, JsonNode providerData)
            implements UserContent, ToolCallStructuredOutput {
        public InputText {
            text = Objects.requireNonNull(text, "text");
            providerData = TypesJson.copy(providerData);
        }

        public InputText(String text) {
            this(text, null, null);
        }

        @Override public String type() { return "input_text"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("text", text);
            if (promptCacheBreakpoint != null) {
                node.set("promptCacheBreakpoint", promptCacheBreakpoint.toJson());
            }
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static InputText fromJson(JsonNode node) {
            return new InputText(TypesJson.requireText(node, "text"),
                    parsePromptCacheBreakpoint(node), TypesJson.optNode(node, "providerData"));
        }
    }

    /** An image input to the model ({@code input_image}). The image may be a string or a file-ID object. */
    record InputImage(JsonNode image, String detail, PromptCacheBreakpoint promptCacheBreakpoint, JsonNode providerData)
            implements UserContent, ToolCallStructuredOutput {
        public InputImage {
            image = TypesJson.copy(image);
            providerData = TypesJson.copy(providerData);
        }

        /** Builds an image from base64/data-URL text. */
        public static InputImage ofData(String data) {
            return new InputImage(TypesJson.mapper().getNodeFactory().textNode(data), null, null, null);
        }

        /** Builds an image from an OpenAI file ID. */
        public static InputImage ofFileId(String fileId) {
            ObjectNode id = TypesJson.object();
            id.put("id", fileId);
            return new InputImage(id, null, null, null);
        }

        @Override public String type() { return "input_image"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putNode(node, "image", image);
            TypesJson.putText(node, "detail", detail);
            if (promptCacheBreakpoint != null) {
                node.set("promptCacheBreakpoint", promptCacheBreakpoint.toJson());
            }
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static InputImage fromJson(JsonNode node) {
            return new InputImage(TypesJson.optNode(node, "image"), TypesJson.optText(node, "detail"),
                    parsePromptCacheBreakpoint(node), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A file input to the model ({@code input_file}). The file may be a string, file-ID or URL object. */
    record InputFile(JsonNode file, String filename, PromptCacheBreakpoint promptCacheBreakpoint, JsonNode providerData)
            implements UserContent, ToolCallStructuredOutput {
        public InputFile {
            file = TypesJson.copy(file);
            providerData = TypesJson.copy(providerData);
        }

        public static InputFile ofData(String data) {
            return new InputFile(TypesJson.mapper().getNodeFactory().textNode(data), null, null, null);
        }

        public static InputFile ofId(String id) {
            ObjectNode value = TypesJson.object();
            value.put("id", id);
            return new InputFile(value, null, null, null);
        }

        public static InputFile ofUrl(String url) {
            ObjectNode value = TypesJson.object();
            value.put("url", url);
            return new InputFile(value, null, null, null);
        }

        @Override public String type() { return "input_file"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putNode(node, "file", file);
            TypesJson.putText(node, "filename", filename);
            if (promptCacheBreakpoint != null) {
                node.set("promptCacheBreakpoint", promptCacheBreakpoint.toJson());
            }
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static InputFile fromJson(JsonNode node) {
            return new InputFile(TypesJson.optNode(node, "file"), TypesJson.optText(node, "filename"),
                    parsePromptCacheBreakpoint(node), TypesJson.optNode(node, "providerData"));
        }
    }

    /** Audio input to the model ({@code audio}). The audio may be a string or a file-ID object. */
    record AudioContent(JsonNode audio, String format, String transcript,
                        PromptCacheBreakpoint promptCacheBreakpoint, JsonNode providerData)
            implements AssistantContent, UserContent {
        public AudioContent {
            audio = TypesJson.copy(audio);
            providerData = TypesJson.copy(providerData);
        }

        public static AudioContent ofData(String data) {
            return new AudioContent(TypesJson.mapper().getNodeFactory().textNode(data), null, null, null, null);
        }

        public static AudioContent ofId(String id) {
            ObjectNode value = TypesJson.object();
            value.put("id", id);
            return new AudioContent(value, null, null, null, null);
        }

        @Override public String type() { return "audio"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putNode(node, "audio", audio);
            TypesJson.putText(node, "format", format);
            TypesJson.putText(node, "transcript", transcript);
            if (promptCacheBreakpoint != null) {
                node.set("promptCacheBreakpoint", promptCacheBreakpoint.toJson());
            }
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static AudioContent fromJson(JsonNode node) {
            return new AudioContent(TypesJson.optNode(node, "audio"), TypesJson.optText(node, "format"),
                    TypesJson.optText(node, "transcript"), parsePromptCacheBreakpoint(node),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** An image returned inside assistant content ({@code image}). The image is base64 data. */
    record ImageContent(String image, JsonNode providerData) implements AssistantContent {
        public ImageContent {
            image = Objects.requireNonNull(image, "image");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "image"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("image", image);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ImageContent fromJson(JsonNode node) {
            return new ImageContent(TypesJson.requireText(node, "image"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** The text output of a tool ({@code text}). */
    record ToolOutputText(String text, JsonNode providerData) implements ToolCallOutputContent {
        public ToolOutputText {
            text = Objects.requireNonNull(text, "text");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "text"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("text", text);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ToolOutputText fromJson(JsonNode node) {
            return new ToolOutputText(TypesJson.requireText(node, "text"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** An image output of a tool ({@code image}). Accepts a URL/data-URL string or a reference object. */
    record ToolOutputImage(JsonNode image, String detail, JsonNode providerData) implements ToolCallOutputContent {
        public ToolOutputImage {
            image = TypesJson.copy(image);
            providerData = TypesJson.copy(providerData);
        }

        public static ToolOutputImage of(String dataOrUrl) {
            return new ToolOutputImage(TypesJson.mapper().getNodeFactory().textNode(dataOrUrl), null, null);
        }

        public static ToolOutputImage of(ImageData data) {
            return new ToolOutputImage(data.toJson(), null, null);
        }

        public static ToolOutputImage of(ImageUrl url) {
            return new ToolOutputImage(url.toJson(), null, null);
        }

        public static ToolOutputImage of(ImageFileId fileId) {
            return new ToolOutputImage(fileId.toJson(), null, null);
        }

        @Override public String type() { return "image"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putNode(node, "image", image);
            TypesJson.putText(node, "detail", detail);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ToolOutputImage fromJson(JsonNode node) {
            return new ToolOutputImage(TypesJson.optNode(node, "image"), TypesJson.optText(node, "detail"),
                    TypesJson.optNode(node, "providerData"));
        }
    }

    /** A file output of a tool ({@code file}). The file reference may be a string, data, URL or ID object. */
    record ToolOutputFileContent(JsonNode file, JsonNode providerData) implements ToolCallOutputContent {
        public ToolOutputFileContent {
            file = TypesJson.copy(file);
            providerData = TypesJson.copy(providerData);
        }

        public static ToolOutputFileContent ofString(String dataOrUrl) {
            return new ToolOutputFileContent(TypesJson.mapper().getNodeFactory().textNode(dataOrUrl), null);
        }

        public static ToolOutputFileContent of(FileData data) {
            return new ToolOutputFileContent(data.toJson(), null);
        }

        public static ToolOutputFileContent of(FileUrl url) {
            return new ToolOutputFileContent(url.toJson(), null);
        }

        public static ToolOutputFileContent of(FileId id) {
            return new ToolOutputFileContent(id.toJson(), null);
        }

        @Override public String type() { return "file"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            TypesJson.putNode(node, "file", file);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ToolOutputFileContent fromJson(JsonNode node) {
            return new ToolOutputFileContent(TypesJson.optNode(node, "file"), TypesJson.optNode(node, "providerData"));
        }
    }

    /** A computer screenshot output ({@code computer_screenshot}). */
    record ComputerToolOutput(String data, JsonNode providerData) implements Content {
        public ComputerToolOutput {
            data = Objects.requireNonNull(data, "data");
            providerData = TypesJson.copy(providerData);
        }

        @Override public String type() { return "computer_screenshot"; }
        @Override public JsonNode providerData() { return TypesJson.copy(providerData); }

        public ObjectNode toJson() {
            ObjectNode node = TypesJson.object();
            node.put("type", type());
            node.put("data", data);
            TypesJson.putNode(node, "providerData", providerData);
            return node;
        }

        public static ComputerToolOutput fromJson(JsonNode node) {
            return new ComputerToolOutput(TypesJson.requireText(node, "data"), TypesJson.optNode(node, "providerData"));
        }
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    /**
     * Parses a generic content block by its {@code type} discriminator. Because both
     * {@code ImageContent} and {@code ToolOutputImage} use {@code type: "image"}, this general
     * dispatcher resolves {@code image} to {@link ImageContent} (the assistant-content
     * variant); use {@link ToolCallOutputContent#fromJson(JsonNode)} for tool outputs.
     */
    static Content fromJson(JsonNode node) {
        String type = TypesJson.requireText(node, "type");
        switch (type) {
            case "output_text": return OutputText.fromJson(node);
            case "refusal": return Refusal.fromJson(node);
            case "reasoning_text": return ReasoningText.fromJson(node);
            case "input_text": return InputText.fromJson(node);
            case "input_image": return InputImage.fromJson(node);
            case "input_file": return InputFile.fromJson(node);
            case "audio": return AudioContent.fromJson(node);
            case "image": return ImageContent.fromJson(node);
            case "text": return ToolOutputText.fromJson(node);
            case "file": return ToolOutputFileContent.fromJson(node);
            case "computer_screenshot": return ComputerToolOutput.fromJson(node);
            default:
                throw new IllegalArgumentException("Unknown content type: " + type);
        }
    }

    /** Parses an array of assistant content blocks. */
    static List<AssistantContent> assistantContentList(JsonNode node) {
        JsonNode value = node.get("content");
        if (value == null || value.isNull()) {
            throw new IllegalArgumentException("Missing required field: content");
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException("content must be an array");
        }
        ArrayNode array = (ArrayNode) value;
        java.util.ArrayList<AssistantContent> result = new java.util.ArrayList<>(array.size());
        for (JsonNode item : array) {
            result.add(AssistantContent.fromJson(item));
        }
        return List.copyOf(result);
    }

    private static PromptCacheBreakpoint parsePromptCacheBreakpoint(JsonNode node) {
        JsonNode value = node.get("promptCacheBreakpoint");
        if (value == null || value.isNull()) {
            return null;
        }
        return PromptCacheBreakpoint.fromJson(value);
    }
}
