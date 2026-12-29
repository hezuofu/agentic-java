package io.agenticbox.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Function-tool input preparation, mirrored from {@code tool.ts}
 * ({@code prepareFunctionToolInput} / {@code setFunctionToolPreparedInput} and the two predicates).
 *
 * <p>The TypeScript implementation keeps two {@code WeakMap}s keyed by the tool {@code invoke}
 * function and by the run "details" object. The JVM version keys the same way by identity: an
 * {@link IdentityHashMap} keyed by {@link Agent.Handler} for the parser registration, and one keyed
 * by the details object for the prepared input.
 *
 * <p>Validation failures are returned as a result with an invalid-input disposition instead of
 * being thrown, so a caller can turn them into a tool error message. The one exception in the TS
 * code — rethrowing <em>async</em> standard-schema validation errors — has no JVM analogue: schema
 * validation here is synchronous, so there is no async rejection to surface.
 */
public final class FunctionToolInputs {

    /** How the input is validated; {@code STANDARD} means the tool schema owns the error message. */
    public enum ValidationMode {
        STANDARD,
        OTHER
    }

    /** Parses raw tool input into the argument value. */
    @FunctionalInterface
    public interface Parser {
        Object parse(String input) throws Exception;
    }

    /** Either a parsed value or the failure that stopped parsing. */
    public record ParseResult(boolean success, Object value, Exception error) {
        public static ParseResult ok(Object value) {
            return new ParseResult(true, value, null);
        }

        public static ParseResult failed(Exception error) {
            return new ParseResult(false, null, error);
        }
    }

    /** Marks an invalid-input failure; {@code redacted} mirrors {@code logger.dontLogToolData}. */
    public record InvalidToolInputDisposition(boolean redacted) {
    }

    /** Input prepared for a run, carrying the token that identifies the parser generation. */
    public record PreparedInput(boolean consumed, String input, Object token,
                                ValidationMode validationMode,
                                InvalidToolInputDisposition disposition,
                                ParseResult result) {
        public PreparedInput consumed(boolean value) {
            return new PreparedInput(value, input, token, validationMode, disposition, result);
        }
    }

    private record Registration(Parser parser, Object token, ValidationMode validationMode) {
    }

    private static final Map<Agent.Handler, Registration> PARSERS = new IdentityHashMap<>();
    private static final Map<Object, PreparedInput> PREPARED = new IdentityHashMap<>();

    private FunctionToolInputs() {
    }

    /** Registers a parser for a handler; the returned action unregisters it. */
    public static Runnable register(Agent.Handler handler, Parser parser, Object token,
                                    ValidationMode validationMode) {
        if (handler == null || parser == null) {
            throw new IllegalArgumentException("handler and parser must not be null");
        }
        Registration registration = new Registration(parser, token,
            validationMode == null ? ValidationMode.OTHER : validationMode);
        PARSERS.put(handler, registration);
        return () -> PARSERS.remove(handler, registration);
    }

    public static void clear() {
        PARSERS.clear();
        PREPARED.clear();
    }

    /**
     * Prepares input for a handler, or returns {@code null} when no parser is registered.
     *
     * <p>When the tool has a dynamic approval policy the parsed value is snapshotted through the
     * model JSON copy, so a later mutation by the approval policy cannot change what the handler
     * sees — the same reason the TS code calls {@code getFunctionToolApprovalInput} here.
     */
    public static PreparedInput prepare(Agent.Handler handler, Agent.ApprovalPolicy approval,
                                        String input) {
        Registration registration = PARSERS.get(handler);
        if (registration == null) {
            return null;
        }
        ParseResult parsed = parse(registration.parser(), input);
        boolean dynamicApproval = hasDynamicApprovalPolicy(approval);
        ParseResult result = parsed;
        if (parsed.success() && dynamicApproval && parsed.value() instanceof JsonNode node) {
            result = ParseResult.ok(Model.copy(node));
        }
        InvalidToolInputDisposition disposition =
            parsed.success() ? null : new InvalidToolInputDisposition(false);
        return new PreparedInput(false, input, registration.token(), registration.validationMode(),
            disposition, result);
    }

    /** Attaches prepared input to a run details object. */
    public static void setPrepared(Object details, PreparedInput preparedInput) {
        if (details == null) {
            throw new IllegalArgumentException("details must not be null");
        }
        if (preparedInput == null) {
            PREPARED.remove(details);
            return;
        }
        PREPARED.put(details, preparedInput);
    }

    public static PreparedInput getPrepared(Object details) {
        return details == null ? null : PREPARED.get(details);
    }

    /** Carries prepared input across a details copy, as the TS code does. */
    public static void copyPrepared(Object source, Object target) {
        if (source == null || target == null || source == target) {
            return;
        }
        PreparedInput prepared = PREPARED.get(source);
        if (prepared != null) {
            PREPARED.put(target, prepared);
        }
    }

    /** True when the parsed value is an inspectable argument object (not null, not an array). */
    public static boolean hasInspectableArguments(JsonNode value) {
        return value != null && value.isObject();
    }

    /** True for any approval policy that is not one of the built-in singletons. */
    public static boolean hasDynamicApprovalPolicy(Agent.ApprovalPolicy policy) {
        return !ApprovalPolicies.isStatic(policy);
    }

    private static ParseResult parse(Parser parser, String input) {
        try {
            return ParseResult.ok(parser.parse(input));
        } catch (Exception error) {
            return ParseResult.failed(error);
        }
    }

    /** Empty JSON object, handy for tools whose input shape is unknown at registration time. */
    static JsonNode emptyObject() {
        return JsonNodeFactory.instance.objectNode();
    }
}
