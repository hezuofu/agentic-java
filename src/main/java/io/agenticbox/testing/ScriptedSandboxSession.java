package io.agenticbox.testing;

import io.agenticbox.sandbox.session.ExecCommandArgs;
import io.agenticbox.sandbox.session.SandboxDirectoryEntry;
import io.agenticbox.sandbox.session.SandboxExecResult;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.ViewImageArgs;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A deterministic sandbox test double mirroring {@code scriptedSandboxSession} in
 * {@code src/testing/scriptedSandboxSession.ts}: every call consumes exactly one scripted step,
 * calls are recorded in invocation order, and leftovers are reported by {@link #assertComplete()}.
 */
public final class ScriptedSandboxSession implements SandboxSession {

    /** A recorded sandbox call. Arguments are detached copies in parameter order. */
    public record Call(int index, String method, List<Object> args) {
        public Call {
            args = List.copyOf(args);
        }
    }

    /** A scripted step. Create one with {@link #result}, {@link #respond}, or {@link #error}. */
    public static final class Step {
        private final String method;
        private final Predicate<Call> matcher;
        private final Object result;
        private final Function<Call, Object> responder;
        private final RuntimeException error;
        private final boolean hasResult;

        private Step(String method, Predicate<Call> matcher, Object result,
                     Function<Call, Object> responder, RuntimeException error, boolean hasResult) {
            this.method = method;
            this.matcher = matcher;
            this.result = result;
            this.responder = responder;
            this.error = error;
            this.hasResult = hasResult;
        }

        public String method() {
            return method;
        }

        public static Step result(String method, Object value) {
            return new Step(requireMethod(method), null, value, null, null, true);
        }

        public static Step result(String method, Object value, Predicate<Call> matcher) {
            return new Step(requireMethod(method), matcher, value, null, null, true);
        }

        public static Step respond(String method, Function<Call, Object> responder) {
            return new Step(requireMethod(method), null, null, Objects.requireNonNull(responder), null, false);
        }

        public static Step respond(String method, Function<Call, Object> responder, Predicate<Call> matcher) {
            return new Step(requireMethod(method), matcher, null, Objects.requireNonNull(responder), null, false);
        }

        public static Step error(String method, RuntimeException failure) {
            return new Step(requireMethod(method), null, null, null, Objects.requireNonNull(failure), false);
        }

        public static Step error(String method, RuntimeException failure, Predicate<Call> matcher) {
            return new Step(requireMethod(method), matcher, null, null, Objects.requireNonNull(failure), false);
        }

        private static String requireMethod(String method) {
            if (method == null || method.isBlank()) {
                throw new InvalidScriptedSandboxStepException(
                        InvalidScriptedSandboxStepException.Reason.INVALID_INPUT,
                        -1, null, "Scripted sandbox step requires a method name.");
            }
            return method;
        }
    }

    private final Deque<Step> steps;
    private final List<Call> calls = new ArrayList<>();
    private final String backendId;

    public ScriptedSandboxSession(List<Step> steps) {
        this("scripted", steps);
    }

    public ScriptedSandboxSession(String backendId, List<Step> steps) {
        this.backendId = backendId == null ? "scripted" : backendId;
        this.steps = new ArrayDeque<>(steps == null ? List.of() : steps);
    }

    /** Mirrors {@code scriptedSandboxSession(...)}: builds a session from the given steps. */
    public static ScriptedSandboxSession scriptedSandboxSession(List<Step> steps) {
        return new ScriptedSandboxSession(steps);
    }

    public static ScriptedSandboxSession scriptedSandboxSession(Step... steps) {
        return new ScriptedSandboxSession(List.of(steps));
    }

    /** All calls recorded so far, in invocation order. */
    public List<Call> calls() {
        return List.copyOf(calls);
    }

    /** The number of scripted steps that have not been consumed. */
    public int remainingSteps() {
        return steps.size();
    }

    /** Throws when the script still contains unconsumed steps. */
    public void assertComplete() {
        if (!steps.isEmpty()) {
            throw new UnconsumedSandboxStepsException(steps.stream().map(Step::method).toList());
        }
    }

    @Override
    public String backendId() {
        return backendId;
    }

    @Override
    public boolean supportsPty() {
        return as(invoke("supportsPty", List.of()), Boolean.class);
    }

    @Override
    public SandboxExecResult execCommand(ExecCommandArgs args) {
        return as(invoke("execCommand", List.of(args)), SandboxExecResult.class);
    }

    @Override
    public byte[] readFile(String path, long maxBytes) {
        return as(invoke("readFile", List.of(path, maxBytes)), byte[].class);
    }

    @Override
    public void writeFile(String path, byte[] content) {
        invoke("writeFile", List.of(path, content == null ? new byte[0] : content));
    }

    @Override
    public List<SandboxDirectoryEntry> listDirectory(String path) {
        return castList(invoke("listDirectory", List.of(path)));
    }

    @Override
    public boolean exists(String path) {
        return as(invoke("exists", List.of(path)), Boolean.class);
    }

    @Override
    public byte[] createSnapshot() {
        return as(invoke("createSnapshot", List.of()), byte[].class);
    }

    @Override
    public void restoreSnapshot(byte[] data) {
        invoke("restoreSnapshot", List.of(data == null ? new byte[0] : data));
    }

    @Override
    public io.agenticbox.tools.hosted.Editor createEditor(String runAs) {
        return asNullable(invoke("createEditor", List.of(runAs == null ? "" : runAs)),
                io.agenticbox.tools.hosted.Editor.class);
    }

    @Override
    public io.agenticbox.types.protocol.ToolOutputImage viewImage(ViewImageArgs args) {
        return asNullable(invoke("viewImage", List.of(args)),
                io.agenticbox.types.protocol.ToolOutputImage.class);
    }

    @Override
    public void close() {
        invoke("close", List.of());
    }

    private Object invoke(String method, List<Object> args) {
        var call = new Call(calls.size(), method, args);
        calls.add(call);
        Step step = steps.peekFirst();
        if (step == null || !step.method.equals(method)) {
            throw new UnexpectedSandboxCallException(call.index(), method,
                    step == null ? null : step.method(), steps.size());
        }
        steps.removeFirst();
        if (step.matcher != null && !step.matcher.test(call)) {
            throw new SandboxCallMatcherException(call.index(), method);
        }
        if (step.error != null) {
            throw step.error;
        }
        if (step.responder != null) {
            return step.responder.apply(call);
        }
        if (!step.hasResult) {
            throw new InvalidScriptedSandboxStepException(
                    InvalidScriptedSandboxStepException.Reason.INVALID_OUTCOME,
                    -1, method,
                    "Scripted sandbox step for " + method + " must define exactly one of result, respond, or error.");
        }
        return step.result;
    }

    /** Like {@link #as} but allows a scripted {@code null} (a backend that cannot do the call). */
    private static <T> T asNullable(Object value, Class<T> type) {
        return value == null ? null : as(value, type);
    }

    private static <T> T as(Object value, Class<T> type) {
        if (!type.isInstance(value)) {
            throw new IllegalStateException("Scripted step returned " + describe(value)
                    + " but " + type.getSimpleName() + " was expected.");
        }
        return type.cast(value);
    }

    private static String describe(Object value) {
        return value == null ? "null" : value.getClass().getSimpleName();
    }

    @SuppressWarnings("unchecked")
    private static List<SandboxDirectoryEntry> castList(Object value) {
        if (!(value instanceof List<?> list)) {
            throw new IllegalStateException("Scripted step returned " + describe(value)
                    + " but a List was expected.");
        }
        for (Object entry : list) {
            if (!(entry instanceof SandboxDirectoryEntry)) {
                throw new IllegalStateException("Scripted listDirectory step contains "
                        + describe(entry) + " instead of SandboxDirectoryEntry.");
            }
        }
        return (List<SandboxDirectoryEntry>) list;
    }
}
