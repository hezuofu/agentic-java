package io.agenticbox.guardrail;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Agent input/output guardrail definitions, mirroring {@code guardrail.ts}. */
public final class Guardrails {
    private Guardrails() {}

    /**
     * TS runs guardrails as one batch: every guardrail starts, tripwires are raised only after
     * the whole batch settles, and a failing guardrail still lets its siblings finish.
     */
    private static final ExecutorService BATCH = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "agentic-guardrail-batch");
        thread.setDaemon(true);
        return thread;
    });

    @FunctionalInterface
    private interface CheckedBody<D, T> {
        T apply(D definition) throws Exception;
    }

    private static final class Attempt<T> {
        private final T value;
        private final Exception failure;
        private Attempt(T value, Exception failure) { this.value = value; this.failure = failure; }
    }

    private static <D, T> List<Attempt<T>> settleBatch(List<D> definitions, CheckedBody<D, T> body)
            throws InterruptedException {
        List<Callable<Attempt<T>>> tasks = new ArrayList<>(definitions.size());
        for (D definition : definitions) {
            tasks.add(() -> {
                try { return new Attempt<>(body.apply(definition), null); }
                catch (Exception failure) { return new Attempt<>(null, failure); }
            });
        }
        List<Future<Attempt<T>>> futures = BATCH.invokeAll(tasks);
        List<Attempt<T>> attempts = new ArrayList<>(futures.size());
        for (Future<Attempt<T>> future : futures) attempts.add(await(future));
        return attempts;
    }

    private static <T> Attempt<T> await(Future<Attempt<T>> future) throws InterruptedException {
        try {
            return future.get();
        } catch (CancellationException failure) {
            throw failure;
        } catch (ExecutionException failure) {
            throw new IllegalStateException(failure.getCause());
        }
    }

    public record FunctionOutput(boolean tripwireTriggered, JsonNode outputInfo) {
        public FunctionOutput { outputInfo = outputInfo == null ? null : outputInfo.deepCopy(); }
        @Override public JsonNode outputInfo() { return outputInfo == null ? null : outputInfo.deepCopy(); }
        public static FunctionOutput allow() { return new FunctionOutput(false, null); }
        public static FunctionOutput allow(JsonNode outputInfo) {
            return new FunctionOutput(false, outputInfo);
        }
        public static FunctionOutput tripwire() { return new FunctionOutput(true, null); }
        public static FunctionOutput tripwire(JsonNode outputInfo) {
            return new FunctionOutput(true, outputInfo);
        }
    }

    public record InputData(Agent.Context context, Agent agent, JsonNode input) {
        public InputData { input = input == null ? null : input.deepCopy(); }
        @Override public JsonNode input() { return input == null ? null : input.deepCopy(); }
    }

    public record OutputDetails(Model.Response modelResponse, List<Model.Item> output) {
        public OutputDetails { output = output == null ? List.of() : List.copyOf(output); }
    }

    public record OutputData(Agent.Context context, Agent agent, JsonNode agentOutput,
                             OutputDetails details) {
        public OutputData {
            agentOutput = agentOutput == null ? null : agentOutput.deepCopy();
            details = details == null ? new OutputDetails(null, List.of()) : details;
        }
        @Override public JsonNode agentOutput() {
            return agentOutput == null ? null : agentOutput.deepCopy();
        }
    }

    @FunctionalInterface
    public interface InputFunction { FunctionOutput execute(InputData data) throws Exception; }
    @FunctionalInterface
    public interface OutputFunction { FunctionOutput execute(OutputData data) throws Exception; }

    public record InputMetadata(String name) {
        public String type() { return "input"; }
    }
    public record OutputMetadata(String name) {
        public String type() { return "output"; }
    }

    public record InputDefinition(String name, InputFunction guardrailFunction,
                                  boolean runInParallel, InputFunction execute) {
        public InputDefinition {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Guardrail name required");
            Objects.requireNonNull(guardrailFunction);
            if (execute == null) execute = guardrailFunction;
        }
        public InputDefinition(String name, InputFunction execute, boolean runInParallel) {
            this(name, execute, runInParallel, execute);
        }
    }

    public record OutputDefinition(String name, OutputFunction guardrailFunction,
                                   OutputFunction execute) {
        public OutputDefinition {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Guardrail name required");
            Objects.requireNonNull(guardrailFunction);
            if (execute == null) execute = guardrailFunction;
        }
        public OutputDefinition(String name, OutputFunction execute) {
            this(name, execute, execute);
        }
    }

    public record InputResult(InputMetadata guardrail, FunctionOutput output) {}
    public record OutputResult(OutputMetadata guardrail, String agent, JsonNode agentOutput,
                               FunctionOutput output) {
        public OutputResult {
            agentOutput = agentOutput == null ? null : agentOutput.deepCopy();
        }
        @Override public JsonNode agentOutput() {
            return agentOutput == null ? null : agentOutput.deepCopy();
        }
    }

    public static InputDefinition defineInput(String name, InputFunction execute) {
        return defineInput(name, execute, true);
    }

    public static InputDefinition defineInput(String name, InputFunction execute,
                                              boolean runInParallel) {
        return new InputDefinition(name, execute, runInParallel);
    }

    public static OutputDefinition defineOutput(String name, OutputFunction execute) {
        return new OutputDefinition(name, execute);
    }

    public static void runInput(List<InputDefinition> guardrails, InputData data,
                                Consumer<InputResult> onResult) throws Exception {
        if (guardrails == null || guardrails.isEmpty()) return;
        var attempts = settleBatch(guardrails,
                definition -> Objects.requireNonNull(definition.execute().execute(data), "Guardrail output"));
        Exception failure = null;
        InputResult tripped = null;
        for (int i = 0; i < attempts.size(); i++) {
            var attempt = attempts.get(i);
            if (attempt.failure != null) {
                if (failure == null) failure = attempt.failure;
                continue;
            }
            var result = new InputResult(new InputMetadata(guardrails.get(i).name()), attempt.value);
            if (onResult != null) onResult.accept(result);
            if (attempt.value.tripwireTriggered() && tripped == null) tripped = result;
        }
        if (failure != null) throw failure;
        if (tripped != null) {
            throw new io.agenticbox.error.InputGuardrailTripwireTriggered(
                    "Input guardrail triggered: " + tripped.guardrail().name(), tripped);
        }
    }

    public static void runOutput(List<OutputDefinition> guardrails, OutputData data,
                                 Consumer<OutputResult> onResult) throws Exception {
        if (guardrails == null || guardrails.isEmpty()) return;
        var attempts = settleBatch(guardrails,
                definition -> Objects.requireNonNull(definition.execute().execute(data), "Guardrail output"));
        Exception failure = null;
        OutputResult tripped = null;
        for (int i = 0; i < attempts.size(); i++) {
            var attempt = attempts.get(i);
            if (attempt.failure != null) {
                if (failure == null) failure = attempt.failure;
                continue;
            }
            var result = new OutputResult(new OutputMetadata(guardrails.get(i).name()),
                    data.agent().name(), data.agentOutput(), attempt.value);
            if (onResult != null) onResult.accept(result);
            if (attempt.value.tripwireTriggered() && tripped == null) tripped = result;
        }
        if (failure != null) throw failure;
        if (tripped != null) {
            throw new io.agenticbox.error.OutputGuardrailTripwireTriggered(
                    "Output guardrail triggered: " + tripped.guardrail().name(), tripped);
        }
    }

    /** A started input-guardrail batch, joined by the runner after the model turn it overlaps. */
    public static final class InputBatch {
        private final List<InputDefinition> definitions;
        private final List<Future<Attempt<FunctionOutput>>> futures;

        private InputBatch(List<InputDefinition> definitions, List<Future<Attempt<FunctionOutput>>> futures) {
            this.definitions = definitions;
            this.futures = futures;
        }

        public List<InputResult> await() throws Exception {
            var attempts = new ArrayList<Attempt<FunctionOutput>>(futures.size());
            for (Future<Attempt<FunctionOutput>> future : futures) attempts.add(Guardrails.await(future));
            var delivered = new ArrayList<InputResult>(attempts.size());
            Exception failure = null;
            InputResult tripped = null;
            for (int i = 0; i < attempts.size(); i++) {
                var attempt = attempts.get(i);
                if (attempt.failure != null) {
                    if (failure == null) failure = attempt.failure;
                    continue;
                }
                var result = new InputResult(new InputMetadata(definitions.get(i).name()), attempt.value);
                delivered.add(result);
                if (attempt.value.tripwireTriggered() && tripped == null) tripped = result;
            }
            if (failure != null) throw failure;
            if (tripped != null) {
                throw new io.agenticbox.error.InputGuardrailTripwireTriggered(
                        "Input guardrail triggered: " + tripped.guardrail().name(), tripped);
            }
            return List.copyOf(delivered);
        }
    }

    /** Starts every parallel input guardrail now so it overlaps the model call. */
    public static InputBatch startInput(List<InputDefinition> guardrails, InputData data) {
        var definitions = List.copyOf(guardrails);
        var futures = new ArrayList<Future<Attempt<FunctionOutput>>>(definitions.size());
        for (var definition : definitions) {
            futures.add(BATCH.submit(() -> {
                try {
                    return new Attempt<>(Objects.requireNonNull(
                            definition.execute().execute(data), "Guardrail output"), null);
                } catch (Exception failure) {
                    return new Attempt<>(null, failure);
                }
            }));
        }
        return new InputBatch(definitions, futures);
    }
}
