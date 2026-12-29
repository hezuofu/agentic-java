package io.agenticbox.tool;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/** Function-tool guardrail definitions and runners, mirroring {@code toolGuardrail.ts}. */
public final class ToolGuardrails {
    private ToolGuardrails() {}

    public enum BehaviorType {
        @JsonProperty("allow") ALLOW,
        @JsonProperty("rejectContent") REJECT_CONTENT,
        @JsonProperty("throwException") THROW_EXCEPTION
    }

    public record Behavior(BehaviorType type, String message) {
        public Behavior {
            Objects.requireNonNull(type, "behavior type");
            if (type == BehaviorType.REJECT_CONTENT) {
                Objects.requireNonNull(message, "rejection message");
            }
        }
        public static Behavior allow() { return new Behavior(BehaviorType.ALLOW, null); }
        public static Behavior rejectContent(String message) {
            return new Behavior(BehaviorType.REJECT_CONTENT, message);
        }
        public static Behavior throwException() {
            return new Behavior(BehaviorType.THROW_EXCEPTION, null);
        }
    }

    public record Output(JsonNode outputInfo, Behavior behavior) {
        public Output {
            behavior = behavior == null ? Behavior.allow() : behavior;
            outputInfo = outputInfo == null ? null : outputInfo.deepCopy();
        }
        @Override public JsonNode outputInfo() {
            return outputInfo == null ? null : outputInfo.deepCopy();
        }
    }

    public record InputData(Agent.Context context, Agent agent, Model.Item toolCall) {}

    public record OutputData(Agent.Context context, Agent agent, Model.Item toolCall, JsonNode output) {
        public OutputData { output = output == null ? null : output.deepCopy(); }
        @Override public JsonNode output() { return output == null ? null : output.deepCopy(); }
    }

    @FunctionalInterface
    public interface InputFunction {
        Output run(InputData data) throws Exception;
    }

    @FunctionalInterface
    public interface OutputFunction {
        Output run(OutputData data) throws Exception;
    }

    public record InputDefinition(String name, InputFunction run) {
        public InputDefinition {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Guardrail name required");
            Objects.requireNonNull(run);
        }
    }

    public record OutputDefinition(String name, OutputFunction run) {
        public OutputDefinition {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("Guardrail name required");
            Objects.requireNonNull(run);
        }
    }

    public record GuardrailMetadata(String type, String name) {
        public static Input input(String name) { return new Input(name); }

        public record Input(String name) {
            public String type() { return "tool_input"; }
        }
        public record Output(String name) {
            public String type() { return "tool_output"; }
        }
    }

    public record InputResult(GuardrailMetadata.Input guardrail, Output output) {}
    public record OutputResult(GuardrailMetadata.Output guardrail, Output output) {}

    public record InputDecision(boolean rejected, String message) {
        public static InputDecision allow() { return new InputDecision(false, null); }
        public static InputDecision reject(String message) { return new InputDecision(true, message); }
    }

    public static InputDefinition defineInput(String name, InputFunction run) {
        return new InputDefinition(name, run);
    }

    public static OutputDefinition defineOutput(String name, OutputFunction run) {
        return new OutputDefinition(name, run);
    }

    public static Output allow() { return allow(null); }
    public static Output allow(JsonNode outputInfo) {
        return new Output(outputInfo, Behavior.allow());
    }
    public static Output rejectContent(String message) { return rejectContent(message, null); }
    public static Output rejectContent(String message, JsonNode outputInfo) {
        return new Output(outputInfo, Behavior.rejectContent(message));
    }
    public static Output throwException() { return throwException(null); }
    public static Output throwException(JsonNode outputInfo) {
        return new Output(outputInfo, Behavior.throwException());
    }

    public static InputDecision runInput(
            List<InputDefinition> guardrails, InputData data, Consumer<InputResult> onResult)
            throws Exception {
        if (guardrails == null) return InputDecision.allow();
        for (var guardrail : guardrails) {
            var output = Objects.requireNonNull(guardrail.run().run(data), "Guardrail output");
            var result = new InputResult(new GuardrailMetadata.Input(guardrail.name()), output);
            if (onResult != null) onResult.accept(result);
            if (output.behavior().type() == BehaviorType.REJECT_CONTENT) {
                return InputDecision.reject(output.behavior().message());
            }
            if (output.behavior().type() == BehaviorType.THROW_EXCEPTION) {
                throw new io.agenticbox.error.ToolInputGuardrailTripwireTriggered(
                        "Tool input guardrail triggered: " + guardrail.name(), result);
            }
        }
        return InputDecision.allow();
    }

    /** Runs sequentially and returns the replacement content after rejection, otherwise the original. */
    public static JsonNode runOutput(
            List<OutputDefinition> guardrails, OutputData data, Consumer<OutputResult> onResult)
            throws Exception {
        if (guardrails == null) return data.output();
        JsonNode finalOutput = data.output();
        for (var guardrail : guardrails) {
            var output = Objects.requireNonNull(guardrail.run().run(data), "Guardrail output");
            var result = new OutputResult(new GuardrailMetadata.Output(guardrail.name()), output);
            if (onResult != null) onResult.accept(result);
            if (output.behavior().type() == BehaviorType.REJECT_CONTENT) {
                finalOutput = Agent.json(output.behavior().message());
                break;
            }
            if (output.behavior().type() == BehaviorType.THROW_EXCEPTION) {
                throw new io.agenticbox.error.ToolOutputGuardrailTripwireTriggered(
                        "Tool output guardrail triggered: " + guardrail.name(), result);
            }
        }
        return finalOutput;
    }
}
