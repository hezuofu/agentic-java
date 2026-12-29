package io.agenticbox.tools.hosted;

/**
 * Optional handler invoked before execution when the model reports pending
 * computer safety checks, mirroring {@code ComputerOnSafetyCheckFunction} in
 * src/tool.ts.
 */
@FunctionalInterface
public interface ComputerOnSafetyCheckFunction {
    ComputerSafetyCheckResult handle(ComputerSafetyCheckArgs args);
}
